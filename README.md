# E-Train Tracking

Live train positions, schedules and GPS sharing for Android.

- **App:** Kotlin + Jetpack Compose, MapLibre map, Room cache, WorkManager GPS sync
- **Feeds:** Digitraffic (Finland, key-free) + generic GTFS-Realtime adapter
- **Backend:** Firebase (Firestore countries/routes, Cloud Functions seeders) + static web client in `web/`
- **Countries:** 61 countries, 81 operators in `functions/src/data/countries.json`

## Build

```sh
cd android
./gradlew assembleDebug
```

Requires Android SDK 34, JDK 17. `google-services.json` is **not** in this repo —
add your own Firebase project's file at `android/app/google-services.json`
before building with Firebase features.

> **Note:** `android/gradle/wrapper/gradle-wrapper.jar` is not in this repo
> (binary files can't be pushed through the API). The full project zip,
> including the wrapper jar, is on Google Drive. Or copy the jar from any
> Gradle 8.6 wrapper into `android/gradle/wrapper/`.

## Data notes

- Bangladesh Railway has no public live API: BD trains show as
  `SCHEDULE_ESTIMATED` from the seeded timetable plus community GPS.
- BD station times/coordinates in `functions/src/data/routes.json` are
  estimates, not the official Bangladesh Railway timetable — replace
  before production use.
- GTFS-Realtime bindings are pinned to `0.0.4` (the last version on Maven
  Central). The adapter reads only fields present in 0.0.4 and reports
  delay/train-number as null (confidence 0.88).
