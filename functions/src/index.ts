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

/* ---------- Scheduled normalizer: runs every 2 minutes ---------- */
export const syncFeeds = functions
  .runWith({ timeoutSeconds: 300, memory: "512MB", secrets: ["FEED_KEYS"] })
  .pubsub.schedule("every 2 minutes")
  .onRun(async () => {
    const feeds = await loadFeeds();
    const now = Date.now();
    const batch = db.batch();
    const health: Record<string, any> = {};

    await Promise.all(
      feeds.map(async (f) => {
        const started = now;
        try {
          const headers: Record<string, string> = { "User-Agent": "E-TrainTracking/0.1" };
          if (f.apiKeySecret) {
            const keys = JSON.parse(process.env.FEED_KEYS || "{}");
            if (keys[f.apiKeySecret]) headers["x-api-key"] = keys[f.apiKeySecret];
          }
          const res = await fetch(f.url, { headers });
          if (!res.ok) throw new Error(`HTTP ${res.status}`);

          const normalized = await normalize(f, res);
          for (const t of normalized) {
            batch.set(
              db.collection("globalLivePositions").doc(t.trainId),
              { ...t, serverAt: admin.firestore.FieldValue.serverTimestamp() },
              { merge: true }
            );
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
      batch.set(db.collection("sourceHealth").doc(sourceId), h, { merge: true });
    }
    await batch.commit();
  });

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
