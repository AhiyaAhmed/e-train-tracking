import * as admin from "firebase-admin";
import { runSeed } from "./seedCountries";

const projectId = process.env.GCLOUD_PROJECT || process.env.FIREBASE_PROJECT_ID;
if (!projectId) {
  console.error("Set GCLOUD_PROJECT or FIREBASE_PROJECT_ID.");
  process.exit(2);
}

admin.initializeApp({
  credential: admin.credential.applicationDefault(),
  projectId,
});

const dryRun = process.argv.includes("--dry-run");
const force = process.argv.includes("--force");

runSeed({ dryRun, force })
  .then((r) => {
    console.log(JSON.stringify({ dryRun, force, ...r }, null, 2));
    if (r.errors.length > 0) process.exitCode = 1;
  })
  .catch((e) => {
    console.error(e);
    process.exit(1);
  });
