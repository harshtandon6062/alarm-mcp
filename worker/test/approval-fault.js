// Fail the first attempt to install the phone's grant for each installation.
import { Commands as LiveCommands } from "../src/commands.js";
export { default, Pairing } from "../src/index.js";

export class Commands extends LiveCommands {
  approve(id) {
    if (!this.ctx.storage.kv.get("failed-approval")) {
      this.ctx.storage.kv.put("failed-approval", true);
      throw new Error("Grant storage unavailable");
    }
    return super.approve(id);
  }
}
