import * as admin from "firebase-admin";
import { createHash } from "crypto";
import routeSeed from "../data/routes.json";

const HHMM_RE = /^([01]\d|2[0-3]):([0-5]\d)$/;
const BATCH_LIMIT = 400;
const FALLBACK_KM_PER_MIN = 0.9;

interface SeedStop {
  stationCode: string;
  name: string;
  lat: number;
  lon: number;
  arrTimeOfDay: string | null;
  depTimeOfDay: string | null;
  dwellSeconds: number;
}
interface SeedRoute {
  trainId: string;
  countryIso: string;
  operatorId: string;
  trainName: string;
  trainNumber: string;
  timezone: string;
  stops: SeedStop[];
}

export interface SeedRoutesResult {
  routesWritten: number;
  skipped: number;
  errors: string[];
}

function validate(r: any): string[] {
  const e: string[] = [];
  if (!r.trainId) e.push("missing trainId");
  if (!/^[A-Z]{2}[:]/.test(r.trainId ?? "")) e.push("trainId must start with ISO:");
  if (!/^[A-Z]{2}$/.test(r.countryIso ?? "")) e.push("bad countryIso");
  if (!r.operatorId) e.push("missing operatorId");
  if (!r.trainName) e.push("missing trainName");
  if (!r.timezone) e.push("missing timezone");
  if (!Array.isArray(r.stops) || r.stops.length < 2) e.push("need at least 2 stops");

  (r.stops ?? []).forEach((s: any, i: number) => {
    if (!s.stationCode) e.push(`stop[${i}] missing stationCode`);
    if (!s.name) e.push(`stop[${i}] missing name`);
    if (typeof s.lat !== "number" || s.lat < -90 || s.lat > 90)
      e.push(`stop[${i}] bad lat`);
    if (typeof s.lon !== "number" || s.lon < -180 || s.lon > 180)
      e.push(`stop[${i}] bad lon`);
    if (s.arrTimeOfDay != null && !HHMM_RE.test(s.arrTimeOfDay))
      e.push(`stop[${i}] bad arrTimeOfDay ${s.arrTimeOfDay}`);
    if (s.depTimeOfDay != null && !HHMM_RE.test(s.depTimeOfDay))
      e.push(`stop[${i}] bad depTimeOfDay ${s.depTimeOfDay}`);
  });

  const first = r.stops?.[0];
  const last = r.stops?.[r.stops.length - 1];
  if (first && !first.depTimeOfDay) e.push("first stop must have depTimeOfDay");
  if (last && !last.arrTimeOfDay) e.push("last stop must have arrTimeOfDay");

  return e;
}

function haversineKm(
  a: { lat: number; lon: number },
  b: { lat: number; lon: number }
): number {
  const R = 6371.0088;
  const toRad = (x: number) => (x * Math.PI) / 180;
  const dLat = toRad(b.lat - a.lat);
  const dLon = toRad(b.lon - a.lon);
  const h =
    Math.sin(dLat / 2) ** 2 +
    Math.cos(toRad(a.lat)) * Math.cos(toRad(b.lat)) * Math.sin(dLon / 2) ** 2;
  return 2 * R * Math.asin(Math.min(1, Math.sqrt(h)));
}

function hhmmToMinutes(s: string): number | null {
  const m = HHMM_RE.exec(s);
  if (!m) return null;
  return parseInt(m[1], 10) * 60 + parseInt(m[2], 10);
}

function buildSegments(stops: SeedStop[]): any[] {
  const out: any[] = [];
  for (let i = 1; i < stops.length; i++) {
    const a = stops[i - 1];
    const b = stops[i];
    const dist = haversineKm(a, b);

    const depMin = a.depTimeOfDay ? hhmmToMinutes(a.depTimeOfDay) : null;
    const arrMin = b.arrTimeOfDay ? hhmmToMinutes(b.arrTimeOfDay) : null;

    let mins: number | null = null;
    if (depMin != null && arrMin != null) {
      mins = arrMin - depMin;
      if (mins <= 0) mins += 24 * 60; // overnight leg
    }

    out.push({
      distanceKm: Math.round(dist * 100) / 100,
      scheduledMinutes: Math.round((mins ?? dist / FALLBACK_KM_PER_MIN) * 10) / 10,
    });
  }
  return out;
}

function stableHash(o: unknown): string {
  return createHash("sha256").update(JSON.stringify(o)).digest("hex").slice(0, 16);
}

export async function runSeed(
  opts: { dryRun?: boolean; force?: boolean } = {}
): Promise<SeedRoutesResult> {
  const db = admin.firestore();
  const now = Date.now();
  const result: SeedRoutesResult = {
    routesWritten: 0,
    skipped: 0,
    errors: [],
  };

  let batch = db.batch();
  let pending = 0;
  const flush = async () => {
    if (opts.dryRun || pending === 0) return;
    await batch.commit();
    batch = db.batch();
    pending = 0;
  };

  const seen = new Set<string>();

  for (const raw of routeSeed as unknown as SeedRoute[]) {
    const errs = validate(raw);
    if (errs.length > 0) {
      result.errors.push(`${raw.trainId ?? "?"}: ${errs.join(", ")}`);
      continue;
    }
    if (seen.has(raw.trainId)) {
      result.errors.push(`${raw.trainId}: duplicate trainId in seed file`);
      continue;
    }
    seen.add(raw.trainId);

    const segments = buildSegments(raw.stops);
    if (segments.length !== raw.stops.length - 1) {
      result.errors.push(`${raw.trainId}: segment build failed`);
      continue;
    }

    const doc = {
      trainId: raw.trainId,
      countryIso: raw.countryIso,
      operatorId: raw.operatorId,
      trainName: raw.trainName,
      trainNumber: raw.trainNumber,
      timezone: raw.timezone,
      stops: raw.stops.map((s, i) => ({
        sequence: i,
        stationCode: s.stationCode,
        name: s.name,
        lat: s.lat,
        lon: s.lon,
        arrTimeOfDay: s.arrTimeOfDay,
        depTimeOfDay: s.depTimeOfDay,
        dwellSeconds: s.dwellSeconds ?? 60,
      })),
      segments,
      active: true,
      seededAt: admin.firestore.FieldValue.serverTimestamp(),
      updatedMs: now,
    };

    const contentHash = stableHash({
      ...doc,
      seededAt: undefined,
      updatedMs: undefined,
    });

    const ref = db.collection("globalRoutes").doc(raw.trainId);

    if (!opts.force && !opts.dryRun) {
      const snap = await ref.get();
      if (snap.exists && snap.get("contentHash") === contentHash) {
        result.skipped++;
        continue;
      }
    }

    batch.set(ref, { ...doc, contentHash }, { merge: false });
    pending++;
    result.routesWritten++;

    if (pending >= BATCH_LIMIT) await flush();
  }

  await flush();

  if (!opts.dryRun) {
    await db.collection("adminAuditLogs").add({
      action: "seedRoutes",
      routesWritten: result.routesWritten,
      skipped: result.skipped,
      errorCount: result.errors.length,
      at: admin.firestore.FieldValue.serverTimestamp(),
      actor: "cli:seedRoutes",
    });
  }

  return result;
}
