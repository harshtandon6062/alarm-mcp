// Temporary entry point for the live lost-acknowledgement check in #6.
// It loses one applied confirmation before the Worker sees it, then behaves
// exactly like src/index.js. It adds no routes and grants no access.
import worker from "../src/index.js";
import { Commands as LiveCommands } from "../src/commands.js";
export { Pairing } from "../src/pairing.js";

export class Commands extends LiveCommands {
  // DROP_ACK_UNTIL is an ISO instant. Storage keeps the drop single after a restart.
  losesAck(data) {
    if (!(Date.now() < Date.parse(this.env.DROP_ACK_UNTIL))) return false;
    if (data?.status !== "applied" || this.ctx.storage.kv.get("dropped-ack"))
      return false;
    const [row] = this.sql.exec(
      "SELECT 1 FROM requests WHERE request_id=? AND alarm_id=? AND outcome IS NULL",
      String(data.request_id),
      String(data.alarm_id),
    );
    if (!row) return false;
    this.ctx.storage.kv.put("dropped-ack", true);
    return true;
  }
  ack(data) {
    // The phone's request fails with a server error and nothing is recorded.
    if (this.losesAck(data)) throw new Error("Acknowledgement dropped");
    return super.ack(data);
  }
}

export default {
  async fetch(request, env, ctx) {
    try {
      return await worker.fetch(request, env, ctx);
    } catch (error) {
      if (
        new URL(request.url).pathname === "/phone/ack" &&
        error.message === "Acknowledgement dropped"
      )
        return new Response(null, { status: 503 });
      throw error;
    }
  },
};
