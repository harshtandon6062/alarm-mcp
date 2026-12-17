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

/**
 * Sends one wake-up. Reports whether Google accepted it, when it will accept
 * another, if it asks us to wait, and whether the token is dead. Other failures are left to the next try.
 */
export async function wakePhone(credentials, token, stillPending) {
  const { client_email, private_key, project_id } = JSON.parse(credentials);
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
  const signal = AbortSignal.timeout(8000);
  const auth = await fetch(oauth, {
    method: "POST",
    signal,
    redirect: "manual",
    body: new URLSearchParams({
      grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
      assertion: jwt + "." + encode(new Uint8Array(signature)),
    }),
  });
  if (!auth.ok) return { throttledUntil: allowedAgainAt(auth) };
  const { access_token } = await auth.json();
  if (!access_token || !stillPending()) return {};
  const response = await fetch(
    "https://fcm.googleapis.com/v1/projects/" +
      encodeURIComponent(project_id) +
      "/messages:send",
    {
      method: "POST",
      signal,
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
  if (!response.ok)
    return {
      throttledUntil: allowedAgainAt(response),
      tokenRejected: await tokenRejected(response),
    };
  await response.body?.cancel();
  return { accepted: true };
}
