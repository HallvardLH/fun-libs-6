// Function: send-push
// Purpose: sends the push notifications queued in push_outbox (migrations/20261213170000_push_notifications.sql).
// pg_cron calls it every minute while anything is waiting (push_kick). It takes what's due with push_claim(),
// which applies the settings, daily limit and quiet hours, writes each notification in the device's app
// language from the shared strings (core/src/i18n, bundled into strings.generated.js by core/build.mjs), and
// sends it through APNs (iOS) or FCM (Android). Tokens the services reject are removed.
//
// Secrets (supabase secrets set …), all described in docs/push-notifications.md:
//   PUSH_SECRET            the same value as the vault secret push_secret; pg_cron sends it as the bearer token
//   APNS_KEY_ID, APNS_TEAM_ID, APNS_PRIVATE_KEY (the .p8 file's text), APNS_TOPIC (fallback when a device sent no bundle id)
//   FCM_SERVICE_ACCOUNT    the Firebase service account JSON
// Deploy with --no-verify-jwt (it checks PUSH_SECRET itself).
import { createClient } from "npm:@supabase/supabase-js@2.117.2";
import { PUSH_STRINGS } from "./strings.generated.js";

type Device = { token: string; platform: "ios" | "android"; language: string; sandbox: boolean; topic?: string | null };
type Claimed = { user_id: string; kind: string; total: number; data: Record<string, unknown>; devices: Device[] };
type Message = { title: string; body: string; url: string };

// deno-lint-ignore no-explicit-any
type Strings = any;
const strings = (language: string): Strings => (PUSH_STRINGS as Record<string, Strings>)[language] ?? PUSH_STRINGS.en;

/** The notification's text and where tapping it leads, in one language. */
function compose(n: Claimed, language: string): Message | null {
  const s = strings(language);
  const p = s.push;
  const d = n.data;
  const title = String(d.title ?? "").trim() || s.untitled;
  const count = Number(d.count ?? 0);
  switch (n.kind) {
    case "report":
      return {
        title: p.reportTitle(n.total),
        body: p.reportBody(s.reasons[String(d.reason)] ?? s.reasons.other, n.total),
        url: "funlibs://moderation",
      };
    case "feedback":
      return { title: p.feedbackTitle(n.total), body: p.feedbackBody, url: "funlibs://moderation/feedback" };
    case "plays":
      return { title: p.playsTitle(count), body: p.playsBody(title, count), url: "funlibs://stats" };
    case "likes":
      return { title: p.likesTitle(count), body: p.likesBody(title, count), url: "funlibs://stats" };
    case "play_likes":
      return { title: p.likesTitle(count), body: p.playLikesBody(title, count), url: `funlibs://plays/${d.lib_id}` };
    case "saves":
      return { title: p.savesTitle(count), body: p.savesBody(title, count), url: "funlibs://stats" };
    case "follower": {
      const name = String(d.name ?? "").trim() || "?";
      return {
        title: p.followerTitle,
        body: p.followerBody(name, n.total - 1),
        url: n.total === 1 ? `funlibs://user/${d.user_id}` : "funlibs://profile",
      };
    }
    case "following_story": {
      const name = String(d.name ?? "").trim() || "?";
      return {
        title: p.storyTitle(name, n.total),
        body: p.storyBody(title, n.total),
        url: n.total === 1 ? `funlibs://lib/${d.lib_id}` : "funlibs://play",
      };
    }
    case "pack": {
      const pack = s.packs[String(d.pack)] ?? PUSH_STRINGS.en.packs[String(d.pack)];
      if (!pack) return null;
      return { title: p.packTitle, body: p.packBody(pack.title), url: "funlibs://store" };
    }
    case "test":
      return { title: p.testTitle, body: p.testBody, url: "funlibs://profile" };
  }
  return null;
}

// ---------------------------------------------------------------------------
// Signing

const b64url = (bytes: Uint8Array | string) => {
  const bin = typeof bytes === "string" ? bytes : String.fromCharCode(...bytes);
  return btoa(bin).replaceAll("+", "-").replaceAll("/", "_").replace(/=+$/, "");
};
const utf8 = (s: string) => new TextEncoder().encode(s);

function pemToDer(pem: string): ArrayBuffer {
  const body = pem.replace(/-----[^-]+-----/g, "").replace(/\\n/g, "").replace(/\s+/g, "");
  const bin = atob(body);
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
  return out.buffer;
}

async function signJwt(header: object, claims: object, key: CryptoKey, alg: AlgorithmIdentifier | EcdsaParams): Promise<string> {
  const input = `${b64url(utf8(JSON.stringify(header)))}.${b64url(utf8(JSON.stringify(claims)))}`;
  const sig = new Uint8Array(await crypto.subtle.sign(alg, key, utf8(input)));
  return `${input}.${b64url(sig)}`;
}

// APNs: an ES256 token, reusable for up to an hour.
let apnsToken: { jwt: string; at: number } | null = null;
async function apnsJwt(): Promise<string | null> {
  const keyId = Deno.env.get("APNS_KEY_ID");
  const teamId = Deno.env.get("APNS_TEAM_ID");
  const pem = Deno.env.get("APNS_PRIVATE_KEY");
  if (!keyId || !teamId || !pem) return null;
  const now = Math.floor(Date.now() / 1000);
  if (apnsToken && now - apnsToken.at < 50 * 60) return apnsToken.jwt;
  const key = await crypto.subtle.importKey("pkcs8", pemToDer(pem), { name: "ECDSA", namedCurve: "P-256" }, false, ["sign"]);
  const jwt = await signJwt({ alg: "ES256", kid: keyId }, { iss: teamId, iat: now }, key, { name: "ECDSA", hash: "SHA-256" });
  apnsToken = { jwt, at: now };
  return jwt;
}

// FCM: an OAuth access token from the service account.
let fcmToken: { token: string; until: number; project: string } | null = null;
async function fcmAccess(): Promise<{ token: string; project: string } | null> {
  const raw = Deno.env.get("FCM_SERVICE_ACCOUNT");
  if (!raw) return null;
  const now = Math.floor(Date.now() / 1000);
  if (fcmToken && fcmToken.until - 60 > now) return fcmToken;
  const account = JSON.parse(raw);
  const key = await crypto.subtle.importKey("pkcs8", pemToDer(account.private_key), { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" }, false, ["sign"]);
  const assertion = await signJwt(
    { alg: "RS256", typ: "JWT" },
    { iss: account.client_email, scope: "https://www.googleapis.com/auth/firebase.messaging", aud: "https://oauth2.googleapis.com/token", iat: now, exp: now + 3600 },
    key,
    { name: "RSASSA-PKCS1-v1_5" },
  );
  const res = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({ grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer", assertion }),
  });
  if (!res.ok) {
    console.error("FCM token", res.status, await res.text());
    return null;
  }
  const json = await res.json();
  fcmToken = { token: json.access_token, until: now + Number(json.expires_in ?? 3600), project: account.project_id };
  return fcmToken;
}

// ---------------------------------------------------------------------------
// Sending. Each returns false when the token is dead and should be removed.

async function sendApns(device: Device, m: Message, kind: string): Promise<boolean> {
  const jwt = await apnsJwt();
  const topic = device.topic || Deno.env.get("APNS_TOPIC");
  if (!jwt || !topic) return true;
  const host = device.sandbox ? "api.sandbox.push.apple.com" : "api.push.apple.com";
  const res = await fetch(`https://${host}/3/device/${device.token}`, {
    method: "POST",
    headers: {
      authorization: `bearer ${jwt}`,
      "apns-topic": topic,
      "apns-push-type": "alert",
      "apns-priority": "10",
      // Grouped in Notification Center by kind.
      "apns-collapse-id": kind,
    },
    body: JSON.stringify({ aps: { alert: { title: m.title, body: m.body }, sound: "default", "thread-id": kind }, url: m.url }),
  });
  if (res.ok) return true;
  const reason = (await res.json().catch(() => ({})))?.reason;
  console.error("APNs", res.status, reason);
  return !(res.status === 410 || reason === "BadDeviceToken" || reason === "Unregistered" || reason === "DeviceTokenNotForTopic");
}

async function sendFcm(device: Device, m: Message, kind: string): Promise<boolean> {
  const access = await fcmAccess();
  if (!access) return true;
  const res = await fetch(`https://fcm.googleapis.com/v1/projects/${access.project}/messages:send`, {
    method: "POST",
    headers: { Authorization: `Bearer ${access.token}`, "Content-Type": "application/json" },
    body: JSON.stringify({
      message: {
        token: device.token,
        // Data only, so the app draws the notification itself (channel per kind, tap opens the link) in the
        // foreground and background alike.
        data: { title: m.title, body: m.body, url: m.url, kind },
        android: { priority: "high" },
      },
    }),
  });
  if (res.ok) return true;
  const error = (await res.json().catch(() => ({})))?.error;
  console.error("FCM", res.status, error?.status, error?.message);
  const code = error?.details?.find((x: { errorCode?: string }) => x.errorCode)?.errorCode;
  return !(res.status === 404 || code === "UNREGISTERED" || (res.status === 400 && code === "INVALID_ARGUMENT" && /token/i.test(error?.message ?? "")));
}

Deno.serve(async (req: Request) => {
  const secret = Deno.env.get("PUSH_SECRET");
  if (!secret || req.headers.get("Authorization") !== `Bearer ${secret}`) return new Response("Unauthorized", { status: 401 });

  const admin = createClient(Deno.env.get("SUPABASE_URL") ?? "", Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "", {
    auth: { persistSession: false },
  });
  const { data, error } = await admin.rpc("push_claim", { p_limit: 500 });
  if (error) {
    console.error("push_claim", error.message);
    return new Response("error", { status: 500 });
  }

  const dead: string[] = [];
  let sent = 0;
  await Promise.all(
    ((data ?? []) as Claimed[]).flatMap((n) =>
      n.devices.map(async (device) => {
        const m = compose(n, device.language);
        if (!m) return;
        try {
          const alive = device.platform === "ios" ? await sendApns(device, m, n.kind) : await sendFcm(device, m, n.kind);
          if (alive) sent++;
          else dead.push(device.token);
        } catch (e) {
          console.error("send", device.platform, e instanceof Error ? e.message : e);
        }
      })
    ),
  );
  if (dead.length) await admin.from("push_devices").delete().in("token", dead);
  return Response.json({ notifications: (data ?? []).length, sent, removed: dead.length });
});
