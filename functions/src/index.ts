import * as functions from "firebase-functions";
import * as admin from "firebase-admin";

admin.initializeApp();
const db = admin.firestore();

/* ---------- Feed registry (data-driven; add a country = add a doc) ---------- */
interface FeedConfig {
  sourceId: string;
  countryIso: string;
  operatorId: string;
  kind: "gtfs-rt" | "json" | "xml";
  url: string;
  apiKeySecret?: string;   // name of Firebase secret, never the value
}

async function loadFeeds(): Promise<FeedConfig[]> {
  const snap = await db.collection("dataSources").where("enabled", "==", true).get();
  return snap.docs.map((d) => d.data() as FeedConfig);
}

/* ---------- Scheduled normalizer: runs every 2 minutes ----------
 * NOTE (2026-11-30, build #23): true server-side scheduling needs Cloud
 * Scheduler, whose API cannot be enabled on this project without a billing
 * account (enable call 400 "Billing must be enabled") — and this project
 * stays on the free Spark plan by the owner's never-pay rule. So the
 * pubsub-scheduled exports below deploy ready but nothing ticks them yet.
 * The same work is also exposed as admin-only callables (runSyncFeedsNow /
 * runAggregateNow) so an admin can trigger a sync on demand until a free
 * trigger exists. The core logic lives in runSyncFeeds()/runAggregate(),
 * shared by both trigger styles. */
export const syncFeeds = functions
  // NOTE (2026-11-30, build #23): NO `secrets: [...]` here on purpose.
  // The FEED_KEYS secret does not exist (Secret Manager API disabled,
  // Spark free tier) and a deploy that references a missing secret fails.
  // Keyed feeds stay supported in code (apiKeySecret -> FEED_KEYS env map);
  // re-add `secrets: ["FEED_KEYS"]` only when a keyed feed actually exists.
  .runWith({ timeoutSeconds: 300, memory: "512MB" })
  .pubsub.schedule("every 2 minutes")
  .onRun(async () => {
    await runSyncFeeds();
  });

/** Admin-only manual trigger for a feed sync (see note above). */
export const runSyncFeedsNow = functions.https.onCall(async (data, ctx) => {
  requireDataAdmin(ctx);
  await runSyncFeeds();
  return { ok: true };
});

function requireDataAdmin(ctx: functions.https.CallableContext): void {
  const caller = ctx.auth?.token as any;
  const role = caller?.role as string | undefined;
  if (!ctx.auth || !["SUPER_ADMIN", "COUNTRY_ADMIN", "DATA_MANAGER"].includes(role ?? "")) {
    throw new functions.https.HttpsError("permission-denied", "Data admin only");
  }
}

async function runSyncFeeds(): Promise<void> {
    const feeds = await loadFeeds();
    const now = Date.now();
    // Collect every write first, then commit in chunks — one Firestore
    // batch holds max 500 operations and a busy feed breaks a single batch.
    const writes: Array<{ ref: FirebaseFirestore.DocumentReference; data: any }> = [];
    const health: Record<string, any> = {};

    await Promise.all(
      feeds.map(async (f) => {
        const started = now;
        try {
          const headers: Record<string, string> = { "User-Agent": "E-TrainTracking/0.1" };
          // Digitraffic asks callers to identify themselves.
          if (f.sourceId === "digitraffic") headers["Digitraffic-User"] = "E-TrainTracking/0.1";
          if (f.apiKeySecret) {
            const keys = JSON.parse(process.env.FEED_KEYS || "{}");
            if (keys[f.apiKeySecret]) headers["x-api-key"] = keys[f.apiKeySecret];
          }
          const res = await fetch(f.url, { headers });
          if (!res.ok) throw new Error(`HTTP ${res.status}`);

          const normalized = await normalize(f, res);
          for (const t of normalized) {
            writes.push({
              ref: db.collection("globalLivePositions").doc(t.trainId),
              data: { ...t, serverAt: admin.firestore.FieldValue.serverTimestamp() },
            });
          }
          health[f.sourceId] = {
            ok: true,
            latencyMs: Date.now() - started,
            itemCount: normalized.length,
            lastSuccess: admin.firestore.FieldValue.serverTimestamp(),
          };
        } catch (e: any) {
          health[f.sourceId] = {
            ok: false,
            error: String(e.message || e),
            latencyMs: Date.now() - started,
          };
        }
      })
    );

    for (const [sourceId, h] of Object.entries(health)) {
      writes.push({ ref: db.collection("sourceHealth").doc(sourceId), data: h });
    }
    await commitInChunks(writes);
}

/** Commit document writes in batches of at most 450 (Firestore limit: 500). */
async function commitInChunks(
  writes: Array<{ ref: FirebaseFirestore.DocumentReference; data: any }>
): Promise<void> {
  for (let i = 0; i < writes.length; i += 450) {
    const batch = db.batch();
    for (const w of writes.slice(i, i + 450)) batch.set(w.ref, w.data, { merge: true });
    await batch.commit();
  }
}

/* ---------- Community GPS aggregator: runs every 2 minutes ----------
 * Turns validated community reports (globalGpsReports, status==accepted)
 * into visible live positions (globalLivePositions, level COMMUNITY_LIVE).
 * Latest report per train wins (max createdMs, tie-break higher trust).
 * Never invents a train name: the doc's existing values survive via merge;
 * a doc with nothing yet falls back to the trainId string itself.
 * NOTE: a report only counts once trust >= 0.6 (submitGpsReport marks it
 * "accepted"); lower-trust reports stay "pending" and never appear here. */
export const aggregateCommunityGps = functions
  .runWith({ timeoutSeconds: 120, memory: "256MB" })
  .pubsub.schedule("every 2 minutes")
  .onRun(async () => {
    await runAggregateCommunityGps();
  });

/** Admin-only manual trigger for the GPS aggregation (see note above). */
export const runAggregateNow = functions.https.onCall(async (data, ctx) => {
  requireDataAdmin(ctx);
  const count = await runAggregateCommunityGps();
  return { ok: true, trains: count };
});

async function runAggregateCommunityGps(): Promise<number> {
    const now = Date.now();
    const since = now - 5 * 60 * 1000; // only fresh reports become live dots
    const snap = await db
      .collection("globalGpsReports")
      .where("status", "==", "accepted")
      .where("createdMs", ">", since)
      .get();

    const latest = new Map<string, any>();
    for (const doc of snap.docs) {
      const r = doc.data();
      if (!r.trainId || typeof r.lat !== "number" || typeof r.lon !== "number") continue;
      const cur = latest.get(r.trainId);
      if (!cur || r.createdMs > cur.createdMs ||
        (r.createdMs === cur.createdMs && (r.trust ?? 0) > (cur.trust ?? 0))) {
        latest.set(r.trainId, r);
      }
    }
    if (latest.size === 0) return 0;

    // Read existing docs so merge keeps real names/operators when present.
    const refs = [...latest.keys()].map((id) => db.collection("globalLivePositions").doc(id));
    const prevDocs = await db.getAll(...refs);
    const prevById = new Map(prevDocs.map((s) => [s.id, (s.data() || {}) as any]));

    const writes: Array<{ ref: FirebaseFirestore.DocumentReference; data: any }> = [];
    for (const [trainId, r] of latest) {
      const prev = prevById.get(trainId) || {};
      const prefix = String(trainId).split(":")[0] || "";
      const pos: Record<string, any> = {
        trainId,
        level: "COMMUNITY_LIVE",
        lat: r.lat,
        lon: r.lon,
        speedKph: r.speedMps != null ? Math.round(r.speedMps * 3.6) : null,
        bearing: null,
        confidence: r.trust ?? 0.5,
        observedAtUtc: r.createdMs,
        sourceId: "community",
        trainName: prev.trainName ?? trainId, // fallback: the id itself, never invented
        serverAt: admin.firestore.FieldValue.serverTimestamp(),
      };
      if (prev.countryIso) pos.countryIso = prev.countryIso;
      else if (/^[A-Z]{2}$/.test(prefix)) pos.countryIso = prefix;
      if (prev.operatorId) pos.operatorId = prev.operatorId;
      if (prev.trainNumber) pos.trainNumber = prev.trainNumber;
      writes.push({ ref: db.collection("globalLivePositions").doc(trainId), data: pos });
    }
    await commitInChunks(writes);
    return latest.size;
}

async function normalize(f: FeedConfig, res: Response): Promise<any[]> {
  if (f.kind === "gtfs-rt") {
    const GtfsRealtime = require("gtfs-realtime-bindings");
    const buf = Buffer.from(await res.arrayBuffer());
    const feed = GtfsRealtime.transit_realtime.FeedMessage.decode(buf);
    return feed.entity
      .filter((e: any) => e.vehicle?.position)
      .map((e: any) => {
        const v = e.vehicle;
        const p = v.position;
        return {
          trainId: `${f.countryIso}:${v.vehicle.id}:${v.trip?.tripId ?? ""}`,
          operatorId: f.operatorId,
          countryIso: f.countryIso,
          trainName: v.trip?.tripId || v.vehicle.label || "Train",
          trainNumber: v.vehicle.label || null,
          lat: p.latitude,
          lon: p.longitude,
          speedKph: p.speed ? Math.round(p.speed * 3.6) : null,
          bearing: p.bearing || null,
          delaySeconds: v.delay ?? null,
          level: "OFFICIAL_LIVE",
          sourceId: f.sourceId,
          confidence: 0.95,
          observedAtUtc: (p.timestamp || v.timestamp || Math.floor(Date.now() / 1000)) * 1000,
        };
      });
  }
  if (f.kind === "json") {
    const data = await res.json();
    // Digitraffic /train-locations/latest returns a plain JSON ARRAY
    // (verified live 2026-11-30 — NOT a GeoJSON FeatureCollection):
    // [{trainNumber, departureDate, location:{coordinates:[lon,lat]},
    //   speed (km/h), timestamp (ISO)}]. Same trainId shape as the Android
    // adapter: "FI:{trainNumber}:{departureDate}".
    if (f.sourceId === "digitraffic" && Array.isArray(data)) {
      return data
        .filter((o: any) => o?.location?.coordinates?.length === 2)
        .map((o: any) => {
          const coords = o.location.coordinates;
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
          };
        });
    }
    return Array.isArray(data) ? data : [];
  }
  return []; // XML adapters registered later
}

/* ---------- CORS proxy for the web app ---------- */
export const proxyTrains = functions.https.onRequest(async (req, res) => {
  res.set("Access-Control-Allow-Origin", "*");
  try {
    const snap = await db
      .collection("globalLivePositions")
      .orderBy("observedAtUtc", "desc")
      .limit(2000)
      .get();
    const cutoff = Date.now() - 15 * 60 * 1000;
    const trains = snap.docs
      .map((d) => d.data())
      .filter((t: any) => t.observedAtUtc > cutoff)
      .map((t: any) => ({
        ...t,
        level: t.observedAtUtc < Date.now() - 3 * 60 * 1000 ? "STALE_DATA" : t.level,
      }));
    res.json({ trains, serverTime: Date.now() });
  } catch (e: any) {
    res.status(500).json({ error: String(e.message) });
  }
});

/* ---------- Community GPS validation (Level 2) ---------- */
export const submitGpsReport = functions.https.onCall(async (data, ctx) => {
  if (!ctx.auth) throw new functions.https.HttpsError("unauthenticated", "Sign in required");

  const { trainId, lat, lon, speedMps, accuracyM } = data || {};
  if (typeof lat !== "number" || typeof lon !== "number") {
    throw new functions.https.HttpsError("invalid-argument", "lat/lon required");
  }
  if (lat < -90 || lat > 90 || lon < -180 || lon > 180) {
    throw new functions.https.HttpsError("invalid-argument", "Impossible coordinates");
  }
  if ((accuracyM ?? 9999) > 100) {
    throw new functions.https.HttpsError("failed-precondition", "GPS accuracy too low");
  }
  if ((speedMps ?? 0) * 3.6 > 400) {
    throw new functions.https.HttpsError("failed-precondition", "Impossible speed");
  }

  // Rate limit: max 20 reports / 5 min per user
  const since = Date.now() - 5 * 60 * 1000;
  const recent = await db
    .collection("globalGpsReports")
    .where("uid", "==", ctx.auth.uid)
    .where("createdMs", ">", since)
    .get();
  if (recent.size >= 20) {
    throw new functions.https.HttpsError("resource-exhausted", "Slow down");
  }

  // Trust weight grows with account age + verified history
  const userSnap = await db.collection("users").doc(ctx.auth.uid).get();
  const user = userSnap.data() || {};
  const trust = Math.min(1, 0.3 + (user.verifiedReports || 0) * 0.05);

  await db.collection("globalGpsReports").add({
    uid: ctx.auth.uid,
    trainId,
    lat, lon,
    speedMps: speedMps ?? null,
    accuracyM: accuracyM ?? null,
    trust,
    status: trust >= 0.6 ? "accepted" : "pending",
    createdMs: Date.now(),
    createdAt: admin.firestore.FieldValue.serverTimestamp(),
  });

  return { accepted: trust >= 0.6, trust };
});

/* ---------- Admin role assignment — server-side only ---------- */
export const setUserRole = functions.https.onCall(async (data, ctx) => {
  const caller = ctx.auth?.token as any;
  if (caller?.role !== "SUPER_ADMIN") {
    throw new functions.https.HttpsError("permission-denied", "Super admin only");
  }
  const { uid, role } = data || {};
  const allowed = [
    "SUPER_ADMIN", "COUNTRY_ADMIN", "DATA_MANAGER",
    "MODERATOR", "SUPPORT", "USER",
  ];
  if (!allowed.includes(role)) {
    throw new functions.https.HttpsError("invalid-argument", "Unknown role");
  }
  await admin.auth().setCustomUserClaims(uid, { role });
  await db.collection("adminAuditLogs").add({
    action: "setRole", uid, role,
    by: ctx.auth!.uid, at: admin.firestore.FieldValue.serverTimestamp(),
  });
  return { ok: true };
});
