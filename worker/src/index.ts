// E-Train Tracking — server Worker (build #24).
//
// Replaces the Cloud Functions backend (functions/src/index.ts), which
// CANNOT deploy on the free Spark plan: Cloud Build / Artifact Registry /
// Cloud Scheduler all need a billing account. This Worker runs on the free
// Cloudflare Workers plan (100k req/day, cron triggers included) and ports
// the functions' semantics 1:1 — same validation, same trust rule, same
// aggregation, same Digitraffic mapping, same admin gates.
//
// AUTH DESIGN (no service-account key exists — org policy disables key
// creation, so there is no service-account JSON anywhere):
// - The Worker signs in as a dedicated Firebase Auth service user
//   (etrain-server@etrain-prod.internal, ID-token claim role=SERVER) via
//   Identity Toolkit signInWithPassword, and calls the Firestore REST API
//   with that ID token. The password lives ONLY as a Worker secret.
// - App users send their own Firebase ID token; the Worker verifies it via
//   Identity Toolkit accounts:lookup (one call per request — volume is
//   tiny) and reads uid + role claim from it.
// - Public reads (train positions) need no token.
// - Firestore rules grant the SERVER role write on globalLivePositions,
//   create on globalGpsReports, read on users (trust lookup) — see
//   firestore.rules. The service user can read/write exactly what the
//   server needs and nothing else.
//
// VERIFIED PLATFORM FACTS (do not "fix" these from memory):
// - Identity Toolkit calls must NOT carry the x-goog-user-project header:
//   with it, signInWithPassword fails 403 serviceusage (the API key cannot
//   hold IAM roles). Without it, sign-in works (flaky ~50% of the time —
//   the token cache retries with backoff, and renewals use the refresh
//   token grant, which is far more reliable than password sign-in).
// - Firestore REST batchWrite/commit need Google OAuth, NOT a Firebase ID
//   token (403 PERMISSION_DENIED with a valid SERVER token). Writes here
//   are therefore per-document PATCH (upsert semantics, same as the Admin
//   SDK set(merge:true)), run with bounded concurrency. GET/PATCH/POST
//   create/runQuery/batchGet/list all accept the ID token.
// - accounts:update with a user ID token CANNOT set custom claims
//   (400 INSUFFICIENT_PERMISSION — verified). POST /api/admin/set-role
//   attempts it and returns an honest 501 explaining that role changes
//   need an admin OAuth credential (parent/ADC or Firebase Console).
//   The dashboard calls it and shows that message instead of a dead
//   callable error.
// - Digitraffic /train-locations/latest/ returns a plain JSON ARRAY
//   (verified live 2026-11-30), NOT GeoJSON. GTFS-RT feeds are NOT
//   supported in the Worker (no protobuf runtime) — none are seeded.

const PROJECT = "etrain-prod";
const FS_BASE = `https://firestore.googleapis.com/v1/projects/${PROJECT}/databases/(default)/documents`;
const ITK = "https://identitytoolkit.googleapis.com/v1";

interface Env {
  WEB_API_KEY: string; // Firebase Web (Browser) API key — public client id
  SERVICE_EMAIL: string; // etrain-server@etrain-prod.internal
  SERVICE_PASSWORD: string; // Worker secret only, never in the repo
}

interface ExecutionContext {
  waitUntil(promise: Promise<unknown>): void;
}

interface AuthedUser {
  uid: string;
  role: string;
}

/* ------------------------------------------------------------------ */
/* Small utilities                                                     */
/* ------------------------------------------------------------------ */

function json(data: unknown, status = 200): Response {
  return new Response(JSON.stringify(data), {
    status,
    headers: {
      "Content-Type": "application/json",
      "Access-Control-Allow-Origin": "*",
    },
  });
}

function errJson(message: string, status: number): Response {
  return json({ error: message }, status);
}

function sleep(ms: number): Promise<void> {
  return new Promise((r) => setTimeout(r, ms));
}

/** Run async tasks with at most `limit` in flight. */
async function pool<T>(items: T[], limit: number, fn: (item: T) => Promise<void>): Promise<void> {
  const queue = [...items];
  const workers = Array.from({ length: Math.min(limit, queue.length) }, async () => {
    while (queue.length > 0) {
      const item = queue.shift()!;
      await fn(item);
    }
  });
  await Promise.all(workers);
}

/* ------------------------------------------------------------------ */
/* Firestore REST value encoding                                       */
/* ------------------------------------------------------------------ */

type FsValue =
  | { stringValue: string }
  | { integerValue: string }
  | { doubleValue: number }
  | { booleanValue: boolean }
  | { timestampValue: string }
  | { nullValue: null };

type FsFields = Record<string, FsValue>;

function enc(v: unknown): FsValue {
  if (v === null || v === undefined) return { nullValue: null };
  if (typeof v === "string") return { stringValue: v };
  if (typeof v === "boolean") return { booleanValue: v };
  if (typeof v === "number") {
    return Number.isInteger(v) ? { integerValue: String(v) } : { doubleValue: v };
  }
  if (v instanceof Date) return { timestampValue: v.toISOString() };
  throw new Error("unsupported Firestore value: " + typeof v);
}

function encFields(obj: Record<string, unknown>): FsFields {
  const out: FsFields = {};
  for (const [k, v] of Object.entries(obj)) out[k] = enc(v);
  return out;
}

function dec(v: FsValue | undefined): unknown {
  if (!v) return undefined;
  if ("stringValue" in v) return v.stringValue;
  if ("integerValue" in v) return Number(v.integerValue);
  if ("doubleValue" in v) return v.doubleValue;
  if ("booleanValue" in v) return v.booleanValue;
  if ("timestampValue" in v) return v.timestampValue;
  return null;
}

function decFields(fields: FsFields | undefined): Record<string, unknown> {
  const out: Record<string, unknown> = {};
  if (!fields) return out;
  for (const [k, v] of Object.entries(fields)) out[k] = dec(v);
  return out;
}

function docIdFromName(name: string): string {
  return name.split("/").pop() || name;
}

/* ------------------------------------------------------------------ */
/* Service-user token (cached, refresh-token first)                    */
/* ------------------------------------------------------------------ */

interface TokenCache {
  idToken: string;
  refreshToken: string;
  expiresAtMs: number;
}

let tokenCache: TokenCache | null = null;

async function signInWithPassword(env: Env): Promise<TokenCache> {
  // Password sign-in is flaky from this network (intermittent 403s that
  // succeed on retry) — retry with backoff before giving up.
  let lastErr = "";
  for (let attempt = 0; attempt < 5; attempt++) {
    const res = await fetch(`${ITK}/accounts:signInWithPassword?key=${env.WEB_API_KEY}`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        email: env.SERVICE_EMAIL,
        password: env.SERVICE_PASSWORD,
        returnSecureToken: true,
      }),
    });
    if (res.ok) {
      const b = (await res.json()) as {
        idToken: string;
        refreshToken: string;
        expiresIn: string;
      };
      return {
        idToken: b.idToken,
        refreshToken: b.refreshToken,
        expiresAtMs: Date.now() + Number(b.expiresIn || "3600") * 1000,
      };
    }
    lastErr = `${res.status} ${(await res.text()).slice(0, 150)}`;
    await sleep(1000 * (attempt + 1));
  }
  throw new Error("service sign-in failed after retries: " + lastErr);
}

async function refreshTokenGrant(env: Env, refreshToken: string): Promise<TokenCache> {
  const res = await fetch(`https://securetoken.googleapis.com/v1/token?key=${env.WEB_API_KEY}`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ grant_type: "refresh_token", refresh_token: refreshToken }),
  });
  if (!res.ok) throw new Error(`token refresh failed: ${res.status}`);
  const b = (await res.json()) as {
    id_token: string;
    refresh_token: string;
    expires_in: string;
  };
  return {
    idToken: b.id_token,
    refreshToken: b.refresh_token,
    expiresAtMs: Date.now() + Number(b.expires_in || "3600") * 1000,
  };
}

async function getServiceToken(env: Env): Promise<string> {
  if (tokenCache && tokenCache.expiresAtMs - Date.now() > 60_000) {
    return tokenCache.idToken;
  }
  if (tokenCache?.refreshToken) {
    try {
      tokenCache = await refreshTokenGrant(env, tokenCache.refreshToken);
      return tokenCache.idToken;
    } catch {
      tokenCache = null; // fall through to password sign-in
    }
  }
  tokenCache = await signInWithPassword(env);
  return tokenCache.idToken;
}

/* ------------------------------------------------------------------ */
/* Firestore REST client (service-user ID token)                       */
/* ------------------------------------------------------------------ */

async function fsFetch(
  env: Env,
  method: string,
  path: string,
  body?: unknown,
): Promise<{ status: number; data: Record<string, any> }> {
  const token = await getServiceToken(env);
  const res = await fetch(`${FS_BASE}${path}`, {
    method,
    headers: {
      "Content-Type": "application/json",
      Authorization: `Bearer ${token}`,
      // NOTE: no x-goog-user-project header — it breaks Identity Toolkit
      // calls, and Firestore does not need it (project is in the URL).
    },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  const text = await res.text();
  let data: Record<string, any> = {};
  try {
    data = text ? (JSON.parse(text) as Record<string, any>) : {};
  } catch {
    data = { raw: text.slice(0, 200) };
  }
  return { status: res.status, data };
}

function fsError(status: number, data: Record<string, any>, what: string): Error {
  const msg =
    (data.error && (data.error.message as string)) || `Firestore ${what} failed: HTTP ${status}`;
  return new Error(msg);
}

async function getDoc(
  env: Env,
  collection: string,
  id: string,
): Promise<Record<string, unknown> | null> {
  const { status, data } = await fsFetch(
    env,
    "GET",
    `/${collection}/${encodeURIComponent(id)}`,
  );
  if (status === 404) return null;
  if (status !== 200) throw fsError(status, data, `get ${collection}/${id}`);
  return decFields(data.fields as FsFields);
}

/** Upsert a document (PATCH creates it if missing — same as set(merge:true)). */
async function setDoc(
  env: Env,
  collection: string,
  id: string,
  obj: Record<string, unknown>,
): Promise<void> {
  const { status, data } = await fsFetch(
    env,
    "PATCH",
    `/${collection}/${encodeURIComponent(id)}`,
    { fields: encFields(obj) },
  );
  if (status !== 200) throw fsError(status, data, `set ${collection}/${id}`);
}

/** Create a document with an auto ID; returns the new doc id. */
async function addDoc(
  env: Env,
  collection: string,
  obj: Record<string, unknown>,
): Promise<string> {
  const { status, data } = await fsFetch(env, "POST", `/${collection}`, {
    fields: encFields(obj),
  });
  if (status !== 200) throw fsError(status, data, `add ${collection}`);
  return docIdFromName(data.name as string);
}

interface QueryFilter {
  fieldPath: string;
  op: "EQUAL" | "GREATER_THAN";
  value: unknown;
}

async function runQuery(
  env: Env,
  collectionId: string,
  filters: QueryFilter[],
  limit = 500,
): Promise<Array<{ name: string; data: Record<string, unknown> }>> {
  const structuredQuery: Record<string, unknown> = {
    from: [{ collectionId }],
    limit,
  };
  if (filters.length === 1) {
    const f = filters[0];
    structuredQuery.where = {
      fieldFilter: {
        field: { fieldPath: f.fieldPath },
        op: f.op,
        value: enc(f.value),
      },
    };
  } else if (filters.length > 1) {
    structuredQuery.where = {
      compositeFilter: {
        op: "AND",
        filters: filters.map((f) => ({
          fieldFilter: {
            field: { fieldPath: f.fieldPath },
            op: f.op,
            value: enc(f.value),
          },
        })),
      },
    };
  }
  const { status, data } = await fsFetch(env, "POST", ":runQuery", { structuredQuery });
  if (status !== 200) throw fsError(status, data, `query ${collectionId}`);
  const out: Array<{ name: string; data: Record<string, unknown> }> = [];
  for (const row of data as Array<Record<string, any>>) {
    if (row.document) {
      out.push({
        name: row.document.name as string,
        data: decFields(row.document.fields as FsFields),
      });
    }
  }
  return out;
}

async function batchGetDocs(
  env: Env,
  names: string[],
): Promise<Map<string, Record<string, unknown>>> {
  const out = new Map<string, Record<string, unknown>>();
  for (let i = 0; i < names.length; i += 100) {
    const { status, data } = await fsFetch(env, "POST", ":batchGet", {
      documents: names.slice(i, i + 100),
    });
    if (status !== 200) throw fsError(status, data, "batchGet");
    for (const row of data as Array<Record<string, any>>) {
      if (row.found) {
        out.set(row.found.name as string, decFields(row.found.fields as FsFields));
      }
    }
  }
  return out;
}

/** PATCH many docs with bounded concurrency (no batchWrite on ID tokens). */
async function setDocs(
  env: Env,
  collection: string,
  docs: Array<{ id: string; data: Record<string, unknown> }>,
): Promise<void> {
  await pool(docs, 10, async (d) => {
    await setDoc(env, collection, d.id, d.data);
  });
}

/* ------------------------------------------------------------------ */
/* App-user token verification (Identity Toolkit accounts:lookup)      */
/* ------------------------------------------------------------------ */

async function verifyUserToken(env: Env, req: Request): Promise<AuthedUser> {
  const auth = req.headers.get("Authorization") || "";
  const m = /^Bearer\s+(.+)$/.exec(auth);
  if (!m) throw Object.assign(new Error("Sign in required"), { status: 401 });
  const res = await fetch(`${ITK}/accounts:lookup?key=${env.WEB_API_KEY}`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ idToken: m[1] }),
  });
  if (!res.ok) throw Object.assign(new Error("Invalid or expired sign-in"), { status: 401 });
  const b = (await res.json()) as { users?: Array<{ localId: string; customAttributes?: string }> };
  const u = b.users?.[0];
  if (!u) throw Object.assign(new Error("Invalid or expired sign-in"), { status: 401 });
  let role = "USER";
  try {
    role = (JSON.parse(u.customAttributes || "{}") as { role?: string }).role || "USER";
  } catch {
    role = "USER";
  }
  return { uid: u.localId, role };
}

function requireRole(user: AuthedUser, roles: string[]): void {
  if (!roles.includes(user.role)) {
    throw Object.assign(new Error("Permission denied"), { status: 403 });
  }
}

/* ------------------------------------------------------------------ */
/* Community GPS aggregation (ported from aggregateCommunityGps)       */
/* ------------------------------------------------------------------ */

async function runAggregate(env: Env): Promise<number> {
  const now = Date.now();
  const since = now - 5 * 60 * 1000; // only fresh reports become live dots
  const reports = await runQuery(
    env,
    "globalGpsReports",
    [
      { fieldPath: "status", op: "EQUAL", value: "accepted" },
      { fieldPath: "createdMs", op: "GREATER_THAN", value: since },
    ],
    500,
  );

  const latest = new Map<string, Record<string, unknown>>();
  for (const r of reports) {
    const d = r.data;
    if (!d.trainId || typeof d.lat !== "number" || typeof d.lon !== "number") continue;
    const cur = latest.get(d.trainId as string);
    const createdMs = (d.createdMs as number) || 0;
    const curMs = (cur?.createdMs as number) || 0;
    if (
      !cur ||
      createdMs > curMs ||
      (createdMs === curMs && ((d.trust as number) || 0) > ((cur.trust as number) || 0))
    ) {
      latest.set(d.trainId as string, d);
    }
  }
  if (latest.size === 0) return 0;

  // Read existing docs so merge keeps real names/operators when present.
  const names = [...latest.keys()].map(
    (id) => `projects/${PROJECT}/databases/(default)/documents/globalLivePositions/${id}`,
  );
  const prevByName = await batchGetDocs(env, names);

  const docs: Array<{ id: string; data: Record<string, unknown> }> = [];
  for (const [trainId, r] of latest) {
    const prev =
      prevByName.get(
        `projects/${PROJECT}/databases/(default)/documents/globalLivePositions/${trainId}`,
      ) || {};
    const prefix = String(trainId).split(":")[0] || "";
    const pos: Record<string, unknown> = {
      trainId,
      level: "COMMUNITY_LIVE",
      lat: r.lat,
      lon: r.lon,
      speedKph:
        r.speedMps != null ? Math.round((r.speedMps as number) * 3.6) : null,
      bearing: null,
      confidence: (r.trust as number) ?? 0.5,
      observedAtUtc: r.createdMs,
      sourceId: "community",
      trainName: prev.trainName ?? trainId, // fallback: the id itself, never invented
      serverAt: new Date(),
    };
    if (prev.countryIso) pos.countryIso = prev.countryIso;
    else if (/^[A-Z]{2}$/.test(prefix)) pos.countryIso = prefix;
    if (prev.operatorId) pos.operatorId = prev.operatorId;
    if (prev.trainNumber) pos.trainNumber = prev.trainNumber;
    docs.push({ id: trainId, data: pos });
  }
  await setDocs(env, "globalLivePositions", docs);
  return latest.size;
}

/* ------------------------------------------------------------------ */
/* Feed sync (ported from syncFeeds)                                   */
/* ------------------------------------------------------------------ */

interface FeedConfig {
  sourceId: string;
  countryIso: string;
  operatorId: string;
  kind: "gtfs-rt" | "json" | "xml";
  url: string;
}

async function loadFeeds(env: Env): Promise<FeedConfig[]> {
  const rows = await runQuery(
    env,
    "dataSources",
    [{ fieldPath: "enabled", op: "EQUAL", value: true }],
    100,
  );
  return rows.map((r) => r.data as unknown as FeedConfig);
}

async function runSyncFeeds(env: Env): Promise<{ ok: number; failed: number }> {
  const feeds = await loadFeeds(env);
  const now = Date.now();
  const docs: Array<{ id: string; data: Record<string, unknown> }> = [];
  const health: Array<{ id: string; data: Record<string, unknown> }> = [];
  let ok = 0;
  let failed = 0;

  await Promise.all(
    feeds.map(async (f) => {
      const started = Date.now();
      try {
        const headers: Record<string, string> = { "User-Agent": "E-TrainTracking/0.1" };
        if (f.sourceId === "digitraffic") headers["Digitraffic-User"] = "E-TrainTracking/0.1";
        const res = await fetch(f.url, { headers, signal: AbortSignal.timeout(20000) });
        if (!res.ok) throw new Error(`HTTP ${res.status}`);
        const normalized = await normalizeFeed(f, res);
        for (const t of normalized) {
          docs.push({
            id: t.trainId as string,
            data: { ...t, serverAt: new Date() },
          });
        }
        health.push({
          id: f.sourceId,
          data: {
            ok: true,
            latencyMs: Date.now() - started,
            itemCount: normalized.length,
            lastSuccess: new Date(),
          },
        });
        ok++;
      } catch (e) {
        health.push({
          id: f.sourceId,
          data: {
            ok: false,
            error: String((e as Error).message || e),
            latencyMs: Date.now() - started,
          },
        });
        failed++;
      }
    }),
  );

  await setDocs(env, "globalLivePositions", docs);
  await setDocs(env, "sourceHealth", health);
  return { ok, failed };
}

async function normalizeFeed(
  f: FeedConfig,
  res: Response,
): Promise<Array<Record<string, unknown>>> {
  if (f.kind === "gtfs-rt") {
    // No protobuf runtime in a Worker — and no gtfs-rt feed is seeded.
    throw new Error("gtfs-rt feeds are not supported by the Worker (no protobuf runtime)");
  }
  if (f.kind === "json") {
    const data: unknown = await res.json();
    // Digitraffic /train-locations/latest returns a plain JSON ARRAY
    // (verified live 2026-11-30 — NOT a GeoJSON FeatureCollection):
    // [{trainNumber, departureDate, location:{coordinates:[lon,lat]},
    //   speed (km/h), timestamp (ISO)}]. Same trainId shape as the Android
    // adapter: "FI:{trainNumber}:{departureDate}".
    if (f.sourceId === "digitraffic" && Array.isArray(data)) {
      return data
        .filter(
          (o: any) =>
            o?.location?.coordinates?.length === 2 && o?.trainNumber != null && o?.departureDate,
        )
        .map((o: any) => {
          const coords = o.location.coordinates as [number, number];
          return {
            trainId: `FI:${o.trainNumber}:${o.departureDate}`,
            operatorId: f.operatorId,
            countryIso: f.countryIso,
            trainName: `Train ${o.trainNumber}`,
            trainNumber: String(o.trainNumber),
            lat: coords[1],
            lon: coords[0],
            speedKph: typeof o.speed === "number" ? Math.round(o.speed) : null,
            bearing: null,
            delaySeconds: null,
            level: "OFFICIAL_LIVE",
            sourceId: f.sourceId,
            confidence: 0.98,
            observedAtUtc: o.timestamp ? Date.parse(o.timestamp) : Date.now(),
          } as Record<string, unknown>;
        });
    }
    return Array.isArray(data) ? (data as Array<Record<string, unknown>>) : [];
  }
  throw new Error(`feed kind ${f.kind} is not supported by the Worker`);
}

/* ------------------------------------------------------------------ */
/* HTTP handlers                                                       */
/* ------------------------------------------------------------------ */

async function handleGpsReport(env: Env, req: Request): Promise<Response> {
  let user: AuthedUser;
  try {
    user = await verifyUserToken(env, req);
  } catch (e) {
    const st = (e as { status?: number }).status || 401;
    return errJson((e as Error).message, st);
  }
  let body: Record<string, unknown>;
  try {
    body = (await req.json()) as Record<string, unknown>;
  } catch {
    return errJson("Invalid JSON body", 400);
  }
  const { trainId, lat, lon, speedMps, accuracyM } = body;
  if (typeof lat !== "number" || typeof lon !== "number") {
    return errJson("lat/lon required", 400);
  }
  if (lat < -90 || lat > 90 || lon < -180 || lon > 180) {
    return errJson("Impossible coordinates", 400);
  }
  if (((accuracyM as number) ?? 9999) > 100) {
    return errJson("GPS accuracy too low", 400);
  }
  if (((speedMps as number) ?? 0) * 3.6 > 400) {
    return errJson("Impossible speed", 400);
  }

  // Rate limit: max 20 reports / 5 min per user
  const since = Date.now() - 5 * 60 * 1000;
  const recent = await runQuery(
    env,
    "globalGpsReports",
    [
      { fieldPath: "uid", op: "EQUAL", value: user.uid },
      { fieldPath: "createdMs", op: "GREATER_THAN", value: since },
    ],
    21,
  );
  if (recent.length >= 20) return errJson("Slow down — wait a moment", 429);

  // Trust weight grows with account age + verified history
  const userDoc = await getDoc(env, "users", user.uid);
  const verifiedReports = Number(userDoc?.verifiedReports ?? 0);
  const trust = Math.min(1, 0.3 + verifiedReports * 0.05);
  const status = trust >= 0.6 ? "accepted" : "pending";

  const reportId = await addDoc(env, "globalGpsReports", {
    uid: user.uid,
    trainId: trainId ?? null,
    lat,
    lon,
    speedMps: speedMps ?? null,
    accuracyM: accuracyM ?? null,
    trust,
    status,
    createdMs: Date.now(),
    createdAt: new Date(),
  });
  return json({ accepted: trust >= 0.6, trust, status, reportId });
}

async function handleTrains(env: Env): Promise<Response> {
  // Public read: same semantics as the old proxyTrains function.
  const { status, data } = await fsFetch(
    env,
    "GET",
    `/globalLivePositions?pageSize=2000&orderBy=${encodeURIComponent("observedAtUtc desc")}`,
  );
  if (status !== 200) throw fsError(status, data, "list globalLivePositions");
  const now = Date.now();
  const cutoff = now - 15 * 60 * 1000;
  const trains: Array<Record<string, unknown>> = [];
  for (const doc of (data.documents as Array<Record<string, any>>) || []) {
    const t = decFields(doc.fields as FsFields);
    const observed = (t.observedAtUtc as number) || 0;
    if (observed <= cutoff) continue;
    if (observed < now - 3 * 60 * 1000) t.level = "STALE_DATA";
    trains.push(t);
  }
  return json({ trains, serverTime: now });
}

async function handleAdmin(
  env: Env,
  req: Request,
  action: "run-aggregate" | "run-sync" | "set-role",
): Promise<Response> {
  let user: AuthedUser;
  try {
    user = await verifyUserToken(env, req);
  } catch (e) {
    const st = (e as { status?: number }).status || 401;
    return errJson((e as Error).message, st);
  }
  if (action === "set-role") {
    requireRole(user, ["SUPER_ADMIN"]);
    let body: Record<string, unknown>;
    try {
      body = (await req.json()) as Record<string, unknown>;
    } catch {
      return errJson("Invalid JSON body", 400);
    }
    const { uid, role } = body as { uid?: string; role?: string };
    const allowed = [
      "SUPER_ADMIN",
      "COUNTRY_ADMIN",
      "DATA_MANAGER",
      "MODERATOR",
      "SUPPORT",
      "USER",
    ];
    if (!uid || !role || !allowed.includes(role)) {
      return errJson("Unknown role or missing uid", 400);
    }
    // Identity Toolkit custom claims can only be set with an admin OAuth
    // credential. A user ID token gets 400 INSUFFICIENT_PERMISSION
    // (verified 2026-11-30) — the free Worker has no such credential, so
    // this endpoint attempts the call and reports the platform limit
    // honestly instead of pretending it worked.
    const token = await getServiceToken(env);
    const res = await fetch(`${ITK}/accounts:update?key=${env.WEB_API_KEY}`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        idToken: token,
        localId: uid,
        customAttributes: JSON.stringify({ role }),
      }),
    });
    if (!res.ok) {
      const detail = (await res.text()).slice(0, 200);
      if (res.status === 400 && detail.includes("INSUFFICIENT_PERMISSION")) {
        return errJson(
          "Role changes need an admin OAuth credential — the free Worker cannot set Auth custom claims. Ask Muse (it sets roles with its admin access) or use the Firebase Console.",
          501,
        );
      }
      return errJson(`Role change failed: HTTP ${res.status}`, 502);
    }
    await addDoc(env, "adminAuditLogs", {
      action: "setRole",
      uid,
      role,
      by: user.uid,
      at: new Date(),
    });
    return json({ ok: true });
  }

  // run-aggregate / run-sync: data admins only (same gate as the old callables).
  requireRole(user, ["SUPER_ADMIN", "COUNTRY_ADMIN", "DATA_MANAGER"]);
  if (action === "run-aggregate") {
    const trains = await runAggregate(env);
    return json({ ok: true, trains });
  }
  const result = await runSyncFeeds(env);
  return json({ ok: true, feedsOk: result.ok, feedsFailed: result.failed });
}

/* ------------------------------------------------------------------ */
/* Worker entry points                                                 */
/* ------------------------------------------------------------------ */

export default {
  async fetch(request: Request, env: Env): Promise<Response> {
    const url = new URL(request.url);
    try {
      if (request.method === "OPTIONS") {
        return new Response(null, {
          status: 204,
          headers: {
            "Access-Control-Allow-Origin": "*",
            "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
            "Access-Control-Allow-Headers": "Content-Type, Authorization",
          },
        });
      }
      if (url.pathname === "/" && request.method === "GET") {
        return json({ ok: true, service: "etrain-tracking", version: "1.16.0" });
      }
      if (url.pathname === "/api/trains" && request.method === "GET") {
        return await handleTrains(env);
      }
      if (url.pathname === "/api/gps-report" && request.method === "POST") {
        return await handleGpsReport(env, request);
      }
      if (url.pathname === "/api/admin/run-aggregate" && request.method === "POST") {
        return await handleAdmin(env, request, "run-aggregate");
      }
      if (url.pathname === "/api/admin/run-sync" && request.method === "POST") {
        return await handleAdmin(env, request, "run-sync");
      }
      if (url.pathname === "/api/admin/set-role" && request.method === "POST") {
        return await handleAdmin(env, request, "set-role");
      }
      return errJson("Not found", 404);
    } catch (e) {
      const st = (e as { status?: number }).status;
      if (st === 401 || st === 403) return errJson((e as Error).message, st);
      return errJson((e as Error).message || "Internal error", 500);
    }
  },

  async scheduled(event: { cron: string }, env: Env, ctx: ExecutionContext): Promise<void> {
    ctx.waitUntil(
      (async () => {
        const trains = await runAggregate(env);
        const sync = await runSyncFeeds(env);
        console.log(
          `cron ${event.cron}: aggregated ${trains} trains, sync ok=${sync.ok} failed=${sync.failed}`,
        );
      })(),
    );
  },
};
