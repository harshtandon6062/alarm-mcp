const oauth = "https://oauth2.googleapis.com/token";
const encode = (bytes) =>
  btoa(String.fromCharCode(...bytes))
    .replaceAll("+", "-")
    .replaceAll("/", "_")
    .replace(/=+$/, "");
const segment = (value) =>
  encode(new TextEncoder().encode(JSON.stringify(value)));

/** When Google will accept another request, if this response asks us to wait. */
function allowedAgainAt({ status, headers }) {
  const wait = headers.get("retry-after") ?? "";
  const at = /^\d{1,9}$/.test(wait)
    ? Date.now() + Number(wait) * 1000
    : Date.parse(wait);
  if (at) return at;
  // Google's documented default for a quota error without the header.
  return status === 429 ? Date.now() + 60000 : undefined;
}

/** Whether Google says this device token will never work again. */
async function tokenRejected(response) {
  const body = await response.json().catch(() => null);
  return !!body?.error?.details?.some?.(({ errorCode }) =>
    ["UNREGISTERED", "INVALID_ARGUMENT"].includes(errorCode),
  );
}

// Google's access tokens last an hour. Each isolate keeps the one it got, so a
// wake-up reuses it instead of signing in again. The cache holds only this
// isolate's memory: nothing is stored or logged, and another isolate signs in
// for itself.
const RENEW_BEFORE_MS = 5 * 60 * 1000;
const TOKEN_TIMEOUT_MS = 5000;
const SEND_TIMEOUT_MS = 8000;
let cached = null;

/** Forgets the token, so the next wake-up signs in again. */
function forget(credentials, access_token) {
  if (
    cached?.credentials === credentials &&
    cached.access_token === access_token
  )
    cached = null;
}

/**
 * A Google access token for these credentials, or the failed response. Calls
 * that arrive while one is being fetched wait for it.
 */
function accessToken(credentials) {
  if (
    cached?.credentials === credentials &&
    (cached.pending || cached.expires > Date.now() + RENEW_BEFORE_MS)
  )
    return cached.pending ?? Promise.resolve(cached);
  const entry = { credentials };
  entry.pending = signIn(credentials).then(
    (result) => {
      if (cached === entry) {
        // Without a lifetime the token is used once. Google always gives one.
        if (result.access_token && result.expires)
          cached = { credentials, ...result };
        else cached = null;
      }
      return result;
    },
    (error) => {
      if (cached === entry) cached = null;
      throw error;
    },
  );
  cached = entry;
  return entry.pending;
}

async function signIn(credentials) {
  const { client_email, private_key } = JSON.parse(credentials);
  const der = atob(private_key.replace(/-----[^-]+-----|\s/g, ""));
  const key = await crypto.subtle.importKey(
    "pkcs8",
    Uint8Array.from(der, (c) => c.charCodeAt(0)),
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
    false,
    ["sign"],
  );
  const iat = Math.floor(Date.now() / 1000);
  const claims = {
    iss: client_email,
    scope: "https://www.googleapis.com/auth/firebase.messaging",
    aud: oauth,
    iat,
    exp: iat + 3600,
  };
  const jwt = segment({ alg: "RS256", typ: "JWT" }) + "." + segment(claims);
  const signature = await crypto.subtle.sign(
    "RSASSA-PKCS1-v1_5",
    key,
    new TextEncoder().encode(jwt),
  );
  const asked = Date.now();
  const auth = await fetch(oauth, {
    method: "POST",
    signal: AbortSignal.timeout(TOKEN_TIMEOUT_MS),
    redirect: "manual",
    body: new URLSearchParams({
      grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
      assertion: jwt + "." + encode(new Uint8Array(signature)),
    }),
  });
  if (!auth.ok) return { throttledUntil: allowedAgainAt(auth) };
  const { access_token, expires_in } = await auth.json();
  const lifetime = Number(expires_in);
  return {
    access_token,
    // Counted from the request, so the token is renewed early rather than late.
    expires: lifetime > 0 ? asked + lifetime * 1000 : undefined,
  };
}

/**
 * Sends one wake-up. Reports whether Google accepted it, when it will accept
 * another, if it asks us to wait, and whether the token is dead. Other failures are left to the next try.
 */
export async function wakePhone(credentials, token, stillPending) {
  const { project_id } = JSON.parse(credentials);
  const { access_token, throttledUntil } = await accessToken(credentials);
  if (!access_token) return { throttledUntil };
  if (!stillPending()) return {};
  const response = await fetch(
    "https://fcm.googleapis.com/v1/projects/" +
      encodeURIComponent(project_id) +
      "/messages:send",
    {
      method: "POST",
      signal: AbortSignal.timeout(SEND_TIMEOUT_MS),
      redirect: "manual",
      headers: {
        authorization: "Bearer " + access_token,
        "content-type": "application/json",
      },
      body: JSON.stringify({
        message: {
          token,
          android: { priority: "HIGH", collapse_key: "sync" },
          data: { sync: "1" },
        },
      }),
    },
  );
  console.log({ fcm_status: response.status });
  // Google no longer accepts this access token, so the next try signs in again.
  if (response.status === 401) forget(credentials, access_token);
  if (!response.ok)
    return {
      throttledUntil: allowedAgainAt(response),
      tokenRejected: await tokenRejected(response),
    };
  await response.body?.cancel();
  return { accepted: true };
}
