// Loads the push notification secrets into the linked Supabase project (docs/push-notifications.md):
// the send-push function's secrets (APNs key, Firebase service account, PUSH_SECRET) and the two vault secrets
// pg_cron uses to call it. Generates a new random PUSH_SECRET each run and sets it in both places, so running
// it again is safe. Nothing secret is printed or left on disk.
//   node supabase/scripts/push-secrets.mjs <AuthKey_KEYID.p8> <firebase-service-account.json> [team id]
// Run from the repository root, with the Supabase CLI logged in and the project linked.
import { execFileSync } from "node:child_process";
import { randomBytes } from "node:crypto";
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { basename, join } from "node:path";

const [p8Path, fcmPath, teamId = "YTHVV9ZC64"] = process.argv.slice(2);
if (!p8Path || !fcmPath) {
  console.error("Usage: node supabase/scripts/push-secrets.mjs <AuthKey_KEYID.p8> <firebase-service-account.json> [team id]");
  process.exit(1);
}

const keyId = basename(p8Path).match(/^AuthKey_([A-Z0-9]+)\.p8$/)?.[1];
if (!keyId) throw new Error("The APNs key file should be named AuthKey_<KEY ID>.p8, as Apple downloads it.");
const p8 = readFileSync(p8Path, "utf8");
if (!p8.includes("BEGIN PRIVATE KEY")) throw new Error(`${p8Path} isn't an APNs .p8 key.`);
const account = JSON.parse(readFileSync(fcmPath, "utf8"));
if (account.type !== "service_account" || !account.private_key) throw new Error(`${fcmPath} isn't a service account key.`);

const ref = readFileSync("supabase/.temp/project-ref", "utf8").trim();
const secret = randomBytes(32).toString("hex");

// Single-quoted .env values are taken literally. The function strips the PEM's spaces, so the key fits on one line.
const env = [
  `PUSH_SECRET='${secret}'`,
  `APNS_KEY_ID='${keyId}'`,
  `APNS_TEAM_ID='${teamId}'`,
  `APNS_TOPIC='com.asgalb.FunLibs.native'`,
  `APNS_PRIVATE_KEY='${p8.trim().replace(/\r?\n/g, " ")}'`,
  `FCM_SERVICE_ACCOUNT='${JSON.stringify(account)}'`,
].join("\n");

const vault = (name, value) => `
do $$ begin
  if exists (select 1 from vault.secrets where name = '${name}') then
    perform vault.update_secret((select id from vault.secrets where name = '${name}'), '${value}');
  else
    perform vault.create_secret('${value}', '${name}');
  end if;
end $$;`;
const sql = vault("push_project_url", `https://${ref}.supabase.co`) + vault("push_secret", secret);

const dir = mkdtempSync(join(tmpdir(), "push-secrets-"));
const run = (args) => execFileSync("npx", ["supabase", ...args], { stdio: ["ignore", "ignore", "inherit"], shell: process.platform === "win32" });
try {
  writeFileSync(join(dir, "push.env"), env, { mode: 0o600 });
  writeFileSync(join(dir, "vault.sql"), sql, { mode: 0o600 });
  run(["secrets", "set", "--env-file", join(dir, "push.env"), "--yes"]);
  console.log("Set the send-push secrets: PUSH_SECRET, APNS_KEY_ID, APNS_TEAM_ID, APNS_TOPIC, APNS_PRIVATE_KEY, FCM_SERVICE_ACCOUNT.");
  run(["db", "query", "--remote", "--yes", "-f", join(dir, "vault.sql")]);
  console.log("Set the vault secrets push_project_url and push_secret.");
} finally {
  rmSync(dir, { recursive: true, force: true });
}
