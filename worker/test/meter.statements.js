// Which SQL statements read the most rows for one set_alarm at a heavy user's
// retained history. WORKER_ENTRY=test/meter.js node test/meter.statements.js
import { connect, rpc, phone, dispose, google, send } from "./client.js";
const meter = async () => (await send("/meter")).json();
const pause = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
let client;
google.fetch = async (request) => {
  const url = new URL(request.url);
  if (url.host === "oauth2.googleapis.com")
    return Response.json({ access_token: "t", expires_in: 3600 });
  setTimeout(async () => {
    const reply = await (await phone(client.key, "fetch")).json();
    for (const c of reply.commands)
      await phone(client.key, "ack", {
        request_id: c.request_id,
        alarm_id: c.alarm_id,
        status: "applied",
        sequence: 1,
        revision: 1,
        applied_at: new Date().toISOString(),
      });
  }, 20);
  return Response.json({ name: "m" });
};
client = await connect("515151");
await phone(client.key, "register", { token: "t1" });
const set = (i) =>
  rpc(client.access_token, "tools/call", {
    name: "set_alarm",
    arguments: {
      idempotency_key: "k" + i,
      date: "2099-01-15",
      time: "07:00",
      time_zone: "UTC",
    },
  });
const kept = Number(process.argv[2] ?? 140);
for (let i = 0; i < kept; i++) await set(i);
await pause(500);
await meter();
await set("x");
await pause(500);
const { statements, sql_rows_read } = await meter();
console.log("total sql rows read", sql_rows_read);
for (const [text, s] of Object.entries(statements)
  .sort((a, b) => b[1].read - a[1].read)
  .slice(0, 14))
  console.log(String(s.read).padStart(6), "runs", s.runs, " ", text);
await dispose();
