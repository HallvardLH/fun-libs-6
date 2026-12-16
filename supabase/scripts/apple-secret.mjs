// Makes the secret Supabase needs for Apple sign-in on Android, which goes through Apple's web page
// (docs/sign-in-with-apple-and-google.md, step 3b). Apple accepts it for six months at most, so run this again
// before the date it prints, with the same key, and paste the new one over the old.
//   node supabase/scripts/apple-secret.mjs <AuthKey_KEYID.p8> [services id] [team id]
// The secret goes on the clipboard and is never printed or saved.
import { execFileSync } from "node:child_process";
import { createPrivateKey, sign } from "node:crypto";
import { readFileSync } from "node:fs";
import { basename } from "node:path";

const [p8Path, servicesId = "com.asgalb.FunLibs.web", teamId = "YTHVV9ZC64"] = process.argv.slice(2);
if (!p8Path) {
  console.error("Usage: node supabase/scripts/apple-secret.mjs <AuthKey_KEYID.p8> [services id] [team id]");
  process.exit(1);
}

// "AuthKey_ABC123.p8", also when the browser saved it as "AuthKey_ABC123 (1).p8".
const keyId = basename(p8Path).match(/^AuthKey_([A-Z0-9]+)(?: \(\d+\))?\.p8$/)?.[1];
if (!keyId) throw new Error("The key file should be named AuthKey_<KEY ID>.p8, as Apple downloads it.");
const key = createPrivateKey(readFileSync(p8Path, "utf8"));

const now = Math.floor(Date.now() / 1000);
const expires = now + 180 * 24 * 60 * 60;
const part = (value) => Buffer.from(JSON.stringify(value)).toString("base64url");
const body = [
  part({ alg: "ES256", kid: keyId }),
  part({ iss: teamId, iat: now, exp: expires, aud: "https://appleid.apple.com", sub: servicesId }),
].join(".");
const secret = `${body}.${sign("sha256", Buffer.from(body), { key, dsaEncoding: "ieee-p1363" }).toString("base64url")}`;

const [copy, ...args] = { win32: ["clip"], darwin: ["pbcopy"] }[process.platform] ?? ["xclip", "-selection", "clipboard"];
execFileSync(copy, args, { input: secret });

console.log(`Copied the Apple secret for ${servicesId} (team ${teamId}, key ${keyId}).`);
console.log("Paste it in Supabase: Authentication > Sign In / Providers > Apple > Secret Key (for OAuth).");
console.log(`It stops working on ${new Date(expires * 1000).toISOString().slice(0, 10)}. Make a new one before then.`);
