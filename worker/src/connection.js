const error = (status) =>
  new Response("Connection unavailable. Start again.", { status });
const validCode = (code) => typeof code === "string" && /^\d{6}$/.test(code);

export async function digest(token) {
  return Array.from(
    new Uint8Array(
      await crypto.subtle.digest("SHA-256", new TextEncoder().encode(token)),
    ),
    (b) => b.toString(16).padStart(2, "0"),
  ).join("");
}

function page(flow, waiting = false, status = 200) {
  return new Response(
    `<!doctype html><meta name="viewport" content="width=device-width,initial-scale=1">
    <title>Connect Claude to Agent Alarm</title>
    <h1>Connect Claude to Agent Alarm</h1>
    <p>Claude can view and manage all current alarms, including manual alarms and metadata from other assistants.</p>
    <p>Claude can also see how alarms it creates ended (deleted, dismissed, missed, skipped or cancelled) and when, until seven days after they were due, or until you disconnect it. It never sees Recent, the labels or custom details of ended alarms, or how other assistants' alarms ended.</p>
    <form method="post" action="/${waiting ? "finish" : "pair"}">
    <input type="hidden" name="flow" value="${flow}">
    ${waiting ? "<p>Approve Claude on your phone, then continue.</p>" : '<label>Six-digit code from Agent Alarm <input required name="code" inputmode="numeric" pattern="[0-9]{6}"></label>'}
    <button>Continue</button></form>`,
    {
      status,
      headers: {
        "content-type": "text/html; charset=utf-8",
        "cache-control": "no-store",
        // no-referrer would make browsers post these forms with Origin: null.
        "referrer-policy": "same-origin",
        "content-security-policy":
          "default-src 'none'; frame-ancestors 'none'; base-uri 'none'",
      },
    },
  );
}

// The phone's installation credential, if the request carries a well-formed one.
export const phoneToken = (request) =>
  request.headers
    .get("authorization")
    ?.match(/^Bearer ([A-Za-z0-9_-]{43})$/)?.[1];

// Removes the stored OAuth grant made for this pairing, with its tokens.
async function forget(env, installation, id) {
  let cursor;
  do {
    const page = await env.OAUTH_PROVIDER.listUserGrants(installation, {
      cursor,
    });
    for (const grant of page.items)
      if (grant.metadata?.grant_id === id)
        await env.OAUTH_PROVIDER.revokeGrant(grant.id, installation);
    cursor = page.cursor;
  } while (cursor);
}

export const connection = {
  async fetch(request, env, ctx) {
    const path = new URL(request.url).pathname;
    const db = env.PAIRING.getByName("codes");
    if (["/authorize", "/pair", "/phone/start"].includes(path)) {
      const source = await digest(
        request.headers.get("cf-connecting-ip") ?? "local",
      );
      if (!(await db.permit(path + source))) return error(429);
    }
    if (path === "/authorize" && request.method === "GET") {
      const auth = await env.OAUTH_PROVIDER.parseAuthRequest(request).catch(
        () => null,
      );
      if (
        auth?.redirectUri !== "https://claude.ai/api/mcp/auth_callback" ||
        !auth.codeChallenge ||
        auth.codeChallengeMethod !== "S256"
      )
        return error(400);
      if (
        auth.scope.some(
          (scope) => !["alarms", "offline_access"].includes(scope),
        )
      )
        return error(400);
      if (!auth.scope.length) auth.scope.push("alarms");
      if (!auth.scope.includes("alarms")) return error(400);
      return page(await db.begin(auth));
    }
    if (request.method !== "POST") return error(404);
    if (path.startsWith("/phone/")) {
      const token = phoneToken(request);
      if (!token) return error(401);
      const installation = await digest(token);
      const commands = env.COMMANDS.getByName(installation);
      if (
        [
          "/phone/fetch",
          "/phone/time",
          "/phone/ack",
          "/phone/register",
          "/phone/sync",
        ].includes(path)
      ) {
        // Records the phone's contact, which keeps its data (#95).
        const epoch = await commands.phoneEpoch();
        if (!epoch) return error(401);
        if (path === "/phone/sync" || path === "/phone/register") {
          const data = await request.json().catch(() => null);
          const sync = path === "/phone/sync";
          const accepted = sync
            ? await commands.sync(data, epoch)
            : await commands.register(data?.token, epoch);
          if (accepted === null) return error(401);
          return accepted
            ? Response.json({ status: sync ? "received" : "registered" })
            : error(400);
        }
        if (path === "/phone/fetch")
          return Response.json(await commands.pending());
        // The time alone, for a list the phone shares after a local change. It
        // hands over nothing, so waiting work stays withdrawable (#111).
        if (path === "/phone/time") return Response.json(await commands.time());
        return (await commands.ack(await request.json().catch(() => null)))
          ? Response.json({ status: "received" })
          : error(400);
      }
      // The Worker picks the code and ignores any the caller sends (#109).
      if (path === "/phone/start") {
        const started = await db.start(installation);
        return started
          ? Response.json({ status: "waiting", ...started })
          : error(503);
      }
      if (path === "/phone/allow" || path === "/phone/cancel") {
        const id = (await request.json().catch(() => null))?.request_id;
        if (typeof id !== "string") return error(400);
        if (path === "/phone/cancel")
          return (await db.cancel(installation, id))
            ? Response.json({ status: "cancelled" })
            : error(400);
        const expires = await db.allow(installation, id);
        if (!expires) return error(400);
        if (!(await commands.approve(id, expires))) return error(400);
        return Response.json({ status: "approved" });
      }
      // Disconnects one assistant. It works with or without other grants, and
      // repeating it succeeds, because the phone retries until it hears back.
      if (path === "/phone/revoke") {
        const id = (await request.json().catch(() => null))?.grant_id;
        if (typeof id !== "string" || !/^[a-f0-9-]{36}$/.test(id))
          return error(400);
        await commands.revoke(id);
        // The phone's record already blocks the grant, and so do the checks on
        // every call and renewal. Removing the stored grant also drops its
        // tokens, so a failure here only leaves them unusable, not working.
        ctx.waitUntil(forget(env, installation, id));
        return Response.json({ status: "revoked" });
      }
      // Which of the phone's saved approvals are connected, still waiting for
      // the browser, or ended, so it never lists one that can't work (#110).
      if (path === "/phone/approvals") {
        const ids = (await request.json().catch(() => null))?.grant_ids;
        if (
          !Array.isArray(ids) ||
          ids.length > 50 ||
          !ids.every(
            (id) => typeof id === "string" && /^[a-f0-9-]{36}$/.test(id),
          )
        )
          return error(400);
        const approvals = {};
        for (const id of ids) {
          // Asked first: once the code has gone, the browser can never finish,
          // so what the phone's grants say next is final.
          const open = await db.open(installation, id);
          approvals[id] =
            (await commands.approvalState(id)) ?? (open ? "pending" : "ended");
        }
        return Response.json({ approvals });
      }
      if (path === "/phone/status") {
        const state = await db.status(installation);
        return state ? Response.json(state) : error(404);
      }
      return error(404);
    }
    if (request.headers.get("origin") !== env.ORIGIN) return error(403);
    const body = await request.formData().catch(() => null);
    if (!body) return error(400);
    const flow = body.get("flow");
    if (typeof flow !== "string" || !/^[a-f0-9-]{36}$/.test(flow))
      return error(400);
    if (path === "/pair") {
      const code = body.get("code");
      if (!validCode(code)) return error(400);
      const status = await db.claim(flow, code);
      if (status !== 200) return error(status);
      return page(flow, true);
    }
    if (path === "/finish") {
      const row = await db.finish(flow);
      if (row?.status === "pending") return page(flow, true, 202);
      if (row?.status === "approved") {
        // Allow may have persisted the decision but failed to install the grant.
        // Never issue credentials until this installation can fetch its commands.
        if (
          !(await env.COMMANDS.getByName(row.installation).complete(
            row.request_id,
            row.expires,
          ))
        )
          return error(400);
        const auth = JSON.parse(row.auth);
        const { redirectTo } = await env.OAUTH_PROVIDER.completeAuthorization({
          request: auth,
          userId: row.installation,
          scope: auth.scope,
          metadata: { assistant: "Claude", grant_id: row.request_id },
          props: {
            installation_id: row.installation,
            grant_id: row.request_id,
          },
          revokeExistingGrants: false,
        });
        return new Response(null, {
          status: 303,
          headers: {
            location: redirectTo,
            "cache-control": "no-store",
            "referrer-policy": "no-referrer",
          },
        });
      }
    }
    return error(400);
  },
};
