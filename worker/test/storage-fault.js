// Exercise real OAuth and MCP while the command store is unavailable.
import { Commands as LiveCommands } from "../src/commands.js";
export { default, Pairing } from "../src/index.js";

export class Commands extends LiveCommands {
  create() {
    throw new TypeError("Private alarm at 07:30:15");
  }
  list() {
    throw new TypeError("Private alarm at 07:30:15");
  }
}
