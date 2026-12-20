import { DurableObject } from "cloudflare:workers";

// Six random decimal digits. 4294000000 is the largest multiple of a million
// below 2^32, so rejecting larger draws makes every code equally likely.
function randomCode() {
  const [draw] = crypto.getRandomValues(new Uint32Array(1));
  if (draw >= 4294000000) return randomCode();
  return String(draw % 1000000).padStart(6, "0");
}

// One short-lived namespace for six-digit codes. Synchronous SQL keeps claims atomic.
export class Pairing extends DurableObject {
  constructor(ctx, env) {
    super(ctx, env);
    this.sql = ctx.storage.sql;
    this.sql.exec(
      "CREATE TABLE IF NOT EXISTS phones (installation TEXT UNIQUE, code TEXT PRIMARY KEY, flow TEXT UNIQUE, request_id TEXT, status TEXT, expires INTEGER, failures INTEGER)",
    );
    this.sql.exec(
      "CREATE TABLE IF NOT EXISTS limits (source TEXT PRIMARY KEY, attempts INTEGER, expires INTEGER)",
    );
    this.sql.exec(
      "CREATE TABLE IF NOT EXISTS flows (id TEXT PRIMARY KEY, auth TEXT, expires INTEGER)",
    );
  }
  async scheduleCleanup() {
    if ((await this.ctx.storage.getAlarm()) === null)
      await this.ctx.storage.setAlarm(Date.now() + 300000);
  }
  async alarm() {
    this.cleanup();
    const [{ remaining }] = this.sql.exec(
      "SELECT EXISTS(SELECT 1 FROM phones UNION ALL SELECT 1 FROM flows UNION ALL SELECT 1 FROM limits) AS remaining",
    );
    if (remaining) await this.ctx.storage.setAlarm(Date.now() + 300000);
  }
  cleanup() {
    this.sql.exec("DELETE FROM limits WHERE expires<=?", Date.now());
    this.sql.exec("DELETE FROM phones WHERE expires<=?", Date.now());
    this.sql.exec("DELETE FROM flows WHERE expires<=?", Date.now());
  }
  async permit(source) {
    await this.scheduleCleanup();
    this.cleanup();
    const [{ attempts }] = this.sql.exec(
      `INSERT INTO limits VALUES (?,1,?)
      ON CONFLICT(source) DO UPDATE SET attempts=attempts+1 RETURNING attempts`,
      source,
      Date.now() + 60000,
    );
    return attempts <= 25;
  }
  async begin(auth) {
    await this.scheduleCleanup();
    const flow = crypto.randomUUID();
    this.sql.exec(
      "INSERT INTO flows VALUES (?,?,?)",
      flow,
      JSON.stringify(auth),
      Date.now() + 600000,
    );
    return flow;
  }
  // The Worker picks the code, so a caller learns nothing about the codes other
  // phones hold and can only guess through claim, which counts failures (#109).
  async start(installation) {
    await this.scheduleCleanup();
    this.cleanup();
    // Regenerating frees the previous code and drops any request made with it.
    this.sql.exec("DELETE FROM phones WHERE installation=?", installation);
    const expires = Date.now() + 300000;
    for (let tries = 0; tries < 20; tries++) {
      const code = randomCode();
      if (
        this.sql.exec(
          "INSERT INTO phones VALUES (?,?,NULL,NULL,'waiting',?,0) ON CONFLICT(code) DO NOTHING",
          installation,
          code,
          expires,
        ).rowsWritten
      )
        return { code, expires_at: expires };
    }
    return null;
  }
  claim(flow, code) {
    this.cleanup();
    // The first three digits select the candidate group. Count wrong suffixes
    // against each live candidate, even if the browser or source IP changes.
    this.sql.exec(
      "UPDATE phones SET failures=failures+1 WHERE status='waiting' AND substr(code,1,3)=? AND code<>?",
      code.slice(0, 3),
      code,
    );
    if (
      this.sql
        .exec("SELECT 1 FROM phones WHERE code=? AND failures>=5", code)
        .toArray().length
    )
      return 429;
    return this.sql.exec(
      "UPDATE phones SET flow=?, request_id=?, status='pending' WHERE code=? AND installation IS NOT NULL AND flow IS NULL AND NOT EXISTS (SELECT 1 FROM phones WHERE flow=?) AND EXISTS (SELECT 1 FROM flows WHERE id=?)",
      flow,
      crypto.randomUUID(),
      code,
      flow,
      flow,
    ).rowsWritten
      ? 200
      : 400;
  }
  status(installation) {
    this.cleanup();
    const [row] = this.sql.exec(
      "SELECT status, request_id FROM phones WHERE installation=?",
      installation,
    );
    return row ? { ...row, assistant: "Claude" } : null;
  }
  cancel(installation, id) {
    this.cleanup();
    return this.sql.exec(
      "UPDATE phones SET status='cancelled' WHERE installation=? AND request_id=? AND status='pending'",
      installation,
      id,
    ).rowsWritten;
  }
  // When the browser step must finish by, or null if this request can't be allowed.
  allow(installation, id) {
    this.cleanup();
    const [row] = this.sql.exec(
      "UPDATE phones SET status='approved' WHERE installation=? AND request_id=? AND status IN ('pending','approved') RETURNING expires",
      installation,
      id,
    );
    return row?.expires ?? null;
  }
  // Whether the browser can still finish this request on this phone (#110).
  open(installation, id) {
    this.cleanup();
    return (
      this.sql
        .exec(
          "SELECT 1 FROM phones WHERE installation=? AND request_id=? AND status IN ('pending','approved')",
          installation,
          id,
        )
        .toArray().length > 0
    );
  }
  finish(flow) {
    this.cleanup();
    const [row] = this.sql.exec(
      "SELECT installation,request_id,status,auth,phones.expires AS expires FROM phones JOIN flows ON phones.flow=flows.id WHERE flow=?",
      flow,
    );
    if (row?.status === "approved")
      this.sql.exec("DELETE FROM flows WHERE id=?", flow);
    return row;
  }
}
