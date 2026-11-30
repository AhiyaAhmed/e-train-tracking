# E-Train Tracking — server Worker

Free Cloudflare Workers plan. This Worker **replaces the Cloud Functions
backend** (`functions/src/index.ts`), which cannot deploy on the free Spark
plan: Cloud Build, Artifact Registry and Cloud Scheduler all refuse to
enable without a billing account, and Gen 1 deploys fail the same way.
The functions code stays in the repo for reference; the Worker ports its
semantics 1:1 — same validation, same trust rule, same aggregation, same
Digitraffic mapping, same admin gates.

## Auth design

No service-account key exists anywhere — org policy disables key creation,
so there is no service-account JSON to give the Worker. Instead:

- The Worker signs in as a dedicated Firebase Auth service user,
  `etrain-server@etrain-prod.internal`, whose ID-token claim is
  `role=SERVER`. Sign-in is Identity Toolkit `signInWithPassword` with the
  Firebase Web (Browser) API key. The password lives **only as a Worker
  secret** (`SERVICE_PASSWORD`); it is never in the repo. (A mode-600 copy
  is kept at `~/workspace/n8n/etrain-server-user.json` next to the other
  service credentials, in case the secret ever needs re-setting.)
- The service user's ID token is cached in memory and renewed with the
  refresh-token grant; password sign-in only happens when there is no
  refresh token. Password sign-in is flaky from this network (intermittent
  403s that succeed on retry), so it retries up to 5 times with backoff.
- App users send their own Firebase ID token (`Authorization: Bearer …`).
  The Worker verifies it with Identity Toolkit `accounts:lookup` (one call
  per request — volume is tiny) and reads `uid` + `role` claim from it.
- Public reads (train positions) need no token.
- Firestore rules grant the `SERVER` role write on `globalLivePositions`,
  create on `globalGpsReports`, read on `users` (trust lookup) — see
  `firestore.rules`. The service user can read/write exactly what the
  server needs and nothing else.

## Endpoints

| Method + path | Auth | What it does |
|---|---|---|
| `GET /` | none | Health check `{ok, service, version}` |
| `GET /api/trains` | none | Live positions, 15-min cutoff, `STALE_DATA` if older than 3 min (same as the old `proxyTrains`) |
| `POST /api/gps-report` | app user's ID token | Validates coords / accuracy ≤100 m / speed ≤400 km/h, rate limit 20/5 min per user, trust from verified history (0.3 new → `pending`, ≥0.6 → `accepted`). Returns `{accepted, trust, status, reportId}` |
| `POST /api/admin/run-aggregate` | SUPER_ADMIN / COUNTRY_ADMIN / DATA_MANAGER | Runs the aggregation now, returns `{ok, trains}` |
| `POST /api/admin/run-sync` | same data-admin roles | Runs the feed sync now, returns `{ok, feedsOk, feedsFailed}` |
| `POST /api/admin/set-role` | SUPER_ADMIN | Attempts the role change; see the honest limit below |

Cron trigger `*/2 * * * *` runs the aggregation + feed sync every 2 min.

## Verified platform facts (do not "fix" these from memory)

- **Never send `x-goog-user-project` on Identity Toolkit calls.** With
  it, `signInWithPassword` fails 403 `serviceusage` (an API key cannot
  hold IAM roles). Without it, sign-in works. Firestore REST does not
  need the header either (the project is in the URL), so the Worker sends
  it nowhere.
- **Firestore REST `batchWrite`/`commit` need Google OAuth, not a Firebase
  ID token** (403 `PERMISSION_DENIED` with a valid SERVER token, verified
  2026-11-30). All writes here are per-document `PATCH` (upsert, same as
  Admin SDK `set(merge:true)`), run with bounded concurrency (10 in
  flight). `GET`/`PATCH`/`POST` create/`runQuery`/`batchGet`/list all
  accept the ID token.
- **`accounts:update` with a user ID token cannot set custom claims**
  (400 `INSUFFICIENT_PERMISSION`, verified). `POST /api/admin/set-role`
  attempts the call and, on that error, returns an honest 501 explaining
  that role changes need an admin OAuth credential — set them with Muse's
  admin access (ADC) or the Firebase Console. The dashboard calls it and
  shows that message instead of a dead-callable error.
- **Digitraffic returns a plain JSON array**, not GeoJSON (verified live
  2026-11-30). GTFS-RT feeds are not supported in the Worker (no protobuf
  runtime) — none are seeded; a `gtfs-rt` feed fails its health check
  with that note instead of crashing the sync.

## Deploy

```sh
cd worker
# compile (uses the repo's TypeScript — no npm install needed)
../functions/node_modules/.bin/tsc -p tsconfig.json
# deploy with wrangler (needs CLOUDFLARE_API_TOKEN with Workers Scripts:Edit)
npx wrangler deploy
# or the REST API (curl works where Node tools hit TLS/proxy trouble):
#   PUT /accounts/{id}/workers/scripts/etrain-tracking  (multipart: metadata + script)
#   PUT /accounts/{id}/workers/scripts/etrain-tracking/schedules  [{"cron":"*/2 * * * *"}]
# secrets (set once, never in the repo):
#   WEB_API_KEY, SERVICE_EMAIL, SERVICE_PASSWORD
```

The live URL is `https://etrain-tracking.<account-subdomain>.workers.dev`
(the subdomain is per-account; read it from the deploy response).
Android points at it via `BuildConfig.API_BASE`
(`app/build.gradle.kts`); the admin dashboard via `WORKER_URL` in
`web/admin.js`.

## What the Worker does not do

- No GTFS-RT feeds (see above).
- No role changes (see above — 501 by design).
- No user listing (same as before — Firestore rules let each user read
  only their own `users/{uid}` doc).
