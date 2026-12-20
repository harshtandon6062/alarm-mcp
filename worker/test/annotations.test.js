import { test, after } from "node:test";
import assert from "node:assert/strict";
import { connect, rpc, dispose } from "./client.js";

after(dispose);

// The Claude connector directory requires a title and the applicable
// readOnlyHint or destructiveHint on every tool (#27). Claude asks before a
// destructive call, so only a change to an existing alarm counts as one.
test("every tool carries a title and the hints Claude's directory requires", async () => {
  const client = await connect("270001");
  const { tools } = await rpc(client.access_token, "tools/list");
  const hints = Object.fromEntries(
    tools.map(({ name, title, annotations }) => [
      name,
      { title, ...annotations },
    ]),
  );
  assert.deepEqual(hints, {
    set_alarm: {
      title: "Set alarm",
      readOnlyHint: false,
      destructiveHint: false,
      idempotentHint: true,
    },
    list_alarms: {
      title: "List alarms",
      readOnlyHint: true,
    },
    cancel_alarm: {
      title: "Cancel alarm",
      readOnlyHint: false,
      destructiveHint: true,
      idempotentHint: true,
    },
    update_alarm: {
      title: "Update alarm",
      readOnlyHint: false,
      destructiveHint: true,
      idempotentHint: true,
    },
  });
  for (const { name } of tools) assert.ok(name.length <= 64, name);
});
