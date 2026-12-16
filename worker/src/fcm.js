const oauth = "https://oauth2.googleapis.com/token";
const encode = (bytes) =>
  btoa(String.fromCharCode(...bytes))
    .replaceAll("+", "-")
    .replaceAll("/", "_")
    .replace(/=+$/, "");
const segment = (value) =>
  encode(new TextEncoder().encode(JSON.stringify(value)));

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
  if (!auth.ok) return;
  const { access_token } = await auth.json();
  if (!access_token || !stillPending()) return;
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
  await response.body?.cancel();
}
