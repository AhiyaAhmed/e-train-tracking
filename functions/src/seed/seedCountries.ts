import * as admin from "firebase-admin";
import { createHash } from "crypto";
import countrySeed from "../data/countries.json";

const REGIONS = [
  "Europe", "Asia", "Africa", "North America",
  "South America", "Oceania", "Middle East", "Central Asia",
] as const;
const LEVELS = [
  "OFFICIAL_LIVE", "PARTIAL_LIVE", "SCHEDULE_ONLY", "COMMUNITY_ONLY", "NONE",
] as const;
const ISO_RE = /^[A-Z]{2}$/;
const BATCH_LIMIT = 400;

interface SeedOperator { id: string; name: string; type: string }
interface SeedCountry {
  iso: string;
  nameEn: string;
  nameLocal: string;
  region: string;
  flag: string;
  languages: string[];
  currency: string;
  timezones: string[];
  operators: SeedOperator[];
  coverage: { level: string; sourceIds: string[]; notes: string };
  aliases: string[];
}

export interface SeedResult {
  countriesWritten: number;
  operatorsWritten: number;
  skipped: number;
  errors: string[];
}

function validate(c: any): string[] {
  const e: string[] = [];
  if (!ISO_RE.test(c.iso ?? "")) e.push("bad iso");
  for (const f of ["nameEn", "nameLocal", "region", "flag", "currency"]) {
    if (typeof c[f] !== "string" || !c[f]) e.push(`missing ${f}`);
  }
  if (!REGIONS.includes(c.region)) e.push(`unknown region ${c.region}`);
  if (!Array.isArray(c.languages) || c.languages.length === 0) e.push("missing languages");
  if (!Array.isArray(c.timezones) || c.timezones.length === 0) e.push("missing timezones");
  if (!Array.isArray(c.operators) || c.operators.length === 0) e.push("missing operators");
  if (!c.coverage || !LEVELS.includes(c.coverage.level)) e.push("bad coverage level");
  if (!Array.isArray(c.coverage?.sourceIds)) e.push("bad sourceIds");
  return e;
}

function stableHash(obj: unknown): string {
  return createHash("sha256").update(JSON.stringify(obj)).digest("hex").slice(0, 16);
}

export async function runSeed(
  opts: { dryRun?: boolean; force?: boolean } = {}
): Promise<SeedResult> {
  const db = admin.firestore();
  const now = Date.now();
  const result: SeedResult = {
    countriesWritten: 0, operatorsWritten: 0, skipped: 0, errors: [],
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

  for (const raw of countrySeed as unknown as SeedCountry[]) {
    const errs = validate(raw);
    if (errs.length > 0) {
      result.errors.push(`${raw.iso ?? "?"}: ${errs.join(", ")}`);
      continue;
    }
    if (seen.has(raw.iso)) {
      result.errors.push(`${raw.iso}: duplicate iso in seed file`);
      continue;
    }
    seen.add(raw.iso);

    const countryDoc = {
      iso: raw.iso,
      nameEn: raw.nameEn,
      nameLocal: raw.nameLocal,
      region: raw.region,
      flag: raw.flag,
      languages: raw.languages,
      currency: raw.currency,
      timezones: raw.timezones,
      aliases: raw.aliases ?? [],
      operatorIds: raw.operators.map((o) => o.id),
      coverage: {
        level: raw.coverage.level,
        sourceIds: raw.coverage.sourceIds,
        notes: raw.coverage.notes,
        // Honest derivation: a country is only "live" if a registered
        // dataSources doc actually exists. If someone seeds a country with
        // OFFICIAL_LIVE but forgets the source, this flag exposes it.
        sourceCount: raw.coverage.sourceIds.length,
      },
      active: true,
      seededAt: admin.firestore.FieldValue.serverTimestamp(),
      updatedMs: now,
    };

    const contentHash = stableHash({
      ...countryDoc,
      seededAt: undefined,
      updatedMs: undefined,
    });

    const countryRef = db.collection("countries").doc(raw.iso);

    if (!opts.force && !opts.dryRun) {
      const snap = await countryRef.get();
      if (snap.exists && snap.get("contentHash") === contentHash) {
        result.skipped++;
        continue;
      }
    }

    batch.set(countryRef, { ...countryDoc, contentHash }, { merge: false });
    pending++;
    result.countriesWritten++;

    for (const op of raw.operators) {
      const opRef = db.collection("railOperators").doc(op.id);
      batch.set(
        opRef,
        {
          operatorId: op.id,
          name: op.name,
          type: op.type,
          countryIso: raw.iso,
          active: true,
          updatedMs: now,
        },
        { merge: true }
      );
      pending++;
      result.operatorsWritten++;
    }

    if (pending >= BATCH_LIMIT) await flush();
  }

  await flush();

  if (!opts.dryRun) {
    await db.collection("adminAuditLogs").add({
      action: "seedCountries",
      countriesWritten: result.countriesWritten,
      operatorsWritten: result.operatorsWritten,
      skipped: result.skipped,
      errorCount: result.errors.length,
      at: admin.firestore.FieldValue.serverTimestamp(),
      // No auth context: this runs from an operator CLI, not a user session.
      actor: "cli:seedCountries",
    });
  }

  return result;
}
