// E-Train Tracking — Admin dashboard Firebase config.
//
// ONLY this file holds the Firebase web config. admin.js imports it from here
// and never hardcodes keys itself.
//
// >>> FILL IN BEFORE FIRST DEPLOY (parent task): <<<
//   apiKey : the "Browser key (auto created by Firebase)" from the
//            Google Cloud Console for project etrain-prod. It is a public
//            client identifier (the same class of key already shipped in
//            google-services.json for Android) — safe to embed here once
//            supplied, but NEVER invent a value: a wrong key breaks sign-in.
//   appId  : the Web App ID from Firebase Console > Project settings >
//            "Your apps" (register a Web app for etrain-prod if none exists).
//   Do NOT paste the Android API key's restrictions here and do NOT paste any
//   service-account key, private key, or server secret — those must never
//   appear in client code.
// projectId and authDomain are fixed for this project and already filled in.

export const firebaseConfig = {
  apiKey: "AIzaSyCp6wacmw_8hoRbUjqco4DZRCXPJJsAtHA",
  authDomain: "etrain-prod.firebaseapp.com",
  projectId: "etrain-prod",
  appId: "1:755281540187:web:1985eb1702dddbc1c4bb7e",
};
