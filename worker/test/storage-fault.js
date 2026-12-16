// Exercise real OAuth and MCP while the command store is unavailable.
import { Commands as LiveCommands } from "../src/commands.js";
export { default, Pairing } from "../src/index.js";

export class Commands extends LiveCommands {
  create() {
    throw new Error("Storage unavailable");
  }
  list() {
    throw new Error("Storage unavailable");
  }
}
