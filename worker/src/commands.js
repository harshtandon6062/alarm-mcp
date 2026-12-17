import { wakePhone } from "./fcm.js";
import { nextWakeUp } from "./retry.js";
import { DurableObject } from "cloudflare:workers";
import { Temporal } from "@js-temporal/polyfill";

export const setAlarmTool = {
  name: "set_alarm",
  description:
    "Create a one-time alarm on the paired phone with a unique idempotency key. Follow next_action: none means report without resubmitting. Status queued means awaiting confirmation. Status expired means confirmation is missing at the deadline and the alarm may still ring. Code expired means the requested time has passed. For retry after a temporary failure or a lost reply, repeat identical input with the same key. Use a fresh key after correcting input (correct_input) or after the owner restores exact alarm access (user_intervention).",
  inputSchema: {
    type: "object",
    additionalProperties: false,
    required: ["idempotency_key", "date", "time", "time_zone"],
    properties: {
      idempotency_key: { type: "string", minLength: 1, maxLength: 256 },
      date: { type: "string", description: "YYYY-MM-DD" },
      time: { type: "string", description: "HH:mm, 24-hour clock" },
      time_zone: { type: "string", description: "IANA time zone" },
      label: { type: "string", maxLength: 100 },
    },
  },
};

export const listAlarmsTool = {
  name: "list_alarms",
  description:
    "Look up your set_alarm request by request_id. Its outcome is historical. Current alarm state is unavailable until synced.",
  inputSchema: {
    type: "object",
    additionalProperties: false,
    properties: { request_id: { type: "string", minLength: 1 } },
  },
};

const unsent = () => ({ attempts: 0, last: Date.now() });
// Work the phone still has to answer. Takes the current time.
const waiting =
  "outcome IS NULL AND grant_id IN (SELECT id FROM grants) AND deadline>?";

// A separate SQLite database for each authenticated installation.
export class Commands extends DurableObject {
  constructor(ctx, env) {
    super(ctx, env);
    this.sql = ctx.storage.sql;
    this.waiters = new Map();
    this.sql.exec("CREATE TABLE IF NOT EXISTS grants (id TEXT PRIMARY KEY)");
    this.sql.exec(`CREATE TABLE IF NOT EXISTS requests (
 request_id TEXT PRIMARY KEY, alarm_id TEXT UNIQUE, grant_id TEXT, key TEXT,
 deadline INTEGER, payload TEXT, digest BLOB, outcome TEXT, UNIQUE(grant_id,key))`);
  }
  approve(id) {
    this.sql.exec("INSERT OR IGNORE INTO grants VALUES (?)", id);
  }
  authorized() {
    return this.sql.exec("SELECT 1 FROM grants LIMIT 1").toArray().length > 0;
  }
  register(token) {
    if (typeof token !== "string" || !token || token.length > 4096)
      return false;
    const { kv } = this.ctx.storage;
    if (kv.get("fcm") === token) return true;
    kv.put("fcm", token);
    // The phone fetches whenever it registers, so this contact is an attempt.
    kv.put("wake", { attempts: 1, last: Date.now() });
    this.planWakeUp();
    return true;
  }
  // One saved wake-up time covers every request waiting for this phone.
  wakeUpAt() {
    const { kv } = this.ctx.storage;
    const [{ deadline }] = this.sql.exec(
      `SELECT MIN(deadline) AS deadline FROM requests WHERE ${waiting}`,
      Date.now(),
    );
    if (!deadline || !kv.get("fcm") || !this.env.FCM_SERVICE_ACCOUNT)
      return null;
    return Math.max(
      nextWakeUp(kv.get("wake") ?? unsent(), deadline),
      kv.get("throttled_until") ?? 0,
    );
  }
  planWakeUp() {
    const at = this.wakeUpAt();
    if (at === null) this.ctx.storage.deleteAlarm();
    else this.ctx.storage.setAlarm(at);
  }
  countWakeUp() {
    const { kv } = this.ctx.storage;
    const { attempts } = kv.get("wake") ?? unsent();
    kv.put("wake", { attempts: attempts + 1, last: Date.now() });
    this.planWakeUp();
  }
  async alarm() {
    const at = this.wakeUpAt();
    if (at === null || at > Date.now()) return this.planWakeUp();
    // Save the next attempt first, so a restart during this one cannot lose it.
    this.countWakeUp();
    const { kv } = this.ctx.storage;
    const token = kv.get("fcm");
    const { throttledUntil, tokenRejected } = await wakePhone(
      this.env.FCM_SERVICE_ACCOUNT,
      token,
      () => {
        if (this.wakeUpAt() === null) return false;
        // This wake-up also covers requests that arrived while it was prepared.
        if (!kv.get("wake").attempts) this.countWakeUp();
        return true;
      },
    ).catch(() => ({}));
    if (throttledUntil) kv.put("throttled_until", throttledUntil);
    // The phone may have replaced the token while this one was being refused.
    if (tokenRejected && kv.get("fcm") === token) kv.delete("fcm");
    this.planWakeUp();
  }
  ack(data) {
    if (
      !data ||
      typeof data.request_id !== "string" ||
      typeof data.alarm_id !== "string" ||
      data.sequence !== 1
    )
      return false;
    const { request_id, alarm_id } = data;
    const [row] = this.sql.exec(
      "SELECT deadline,outcome FROM requests WHERE request_id=? AND alarm_id=?",
      request_id,
      alarm_id,
    );
    if (!row) return false;
    let result;
    if (
      data.status === "failed" &&
      data.code === "exact_alarm_access_required"
    ) {
      result = {
        request_id,
        status: "failed",
        code: data.code,
        next_action: "user_intervention",
      };
    } else {
      if (
        data.status !== "applied" ||
        data.revision !== 1 ||
        typeof data.applied_at !== "string" ||
        !(Date.parse(data.applied_at) < row.deadline)
      )
        return false;
      result = {
        request_id,
        alarm_id,
        status: "confirmed",
        revision: 1,
        next_action: "none",
      };
    }
    if (row.outcome) return row.outcome === JSON.stringify(result);
    this.sql.exec(
      "UPDATE requests SET outcome=?,payload=NULL WHERE request_id=?",
      JSON.stringify(result),
      request_id,
    );
    this.planWakeUp();
    this.waiters.get(request_id)?.(result);
    return true;
  }
  list(grant_id, input = {}) {
    if (
      !input ||
      typeof input !== "object" ||
      Array.isArray(input) ||
      Object.keys(input).some((key) => key !== "request_id") ||
      ("request_id" in input &&
        (typeof input.request_id !== "string" || !input.request_id.trim()))
    )
      return {
        status: "failed",
        code: "invalid_input",
        next_action: "correct_input",
      };
    const result = {
      alarms: null,
      synced_at: null,
      warning: "Current alarms are unavailable.",
    };
    if (!input.request_id) return result;
    const [row] = this.sql.exec(
      "SELECT request_id,alarm_id,deadline,outcome FROM requests WHERE grant_id=? AND request_id=? AND grant_id IN (SELECT id FROM grants)",
      grant_id,
      input.request_id,
    );
    return {
      ...result,
      request: row
        ? this.result(row)
        : { status: "unavailable", next_action: "none" },
    };
  }
  result({ outcome, request_id, alarm_id, deadline }) {
    return outcome
      ? JSON.parse(outcome)
      : this.unconfirmed(request_id, alarm_id, deadline);
  }
  async create(grant_id, input) {
    const invalid = (code = "invalid_input") => ({
      status: "failed",
      code,
      next_action: "correct_input",
    });
    if (
      !input ||
      Object.entries(input).some(
        ([key, value]) =>
          !Object.hasOwn(setAlarmTool.inputSchema.properties, key) ||
          typeof value !== "string",
      )
    )
      return invalid();
    const { idempotency_key, date, time, time_zone, label } = input;
    if (
      !idempotency_key?.trim() ||
      idempotency_key.length > 256 ||
      !/^\d{4}-\d{2}-\d{2}$/.test(date) ||
      !/^([01]\d|2[0-3]):[0-5]\d$/.test(time) ||
      [...(label ?? "")].length > 100
    )
      return invalid();
    if (!time_zone || !/^[a-zA-Z]/.test(time_zone))
      return invalid("invalid_time_zone");
    try {
      new Intl.DateTimeFormat("en", { timeZone: time_zone });
    } catch {
      return invalid("invalid_time_zone");
    }
    let instant;
    try {
      instant = Temporal.PlainDateTime.from(date + "T" + time)
        .toZonedDateTime(time_zone, { disambiguation: "reject" })
        .toInstant();
    } catch {
      return invalid();
    }
    const digest = await crypto.subtle.digest(
      "SHA-256",
      new TextEncoder().encode(JSON.stringify([date, time, time_zone, label])),
    );
    const [existing] = this.sql.exec(
      "SELECT request_id,alarm_id,deadline,outcome,digest=? AS matches FROM requests WHERE grant_id=? AND key=?",
      digest,
      grant_id,
      idempotency_key,
    );
    if (existing) {
      if (!existing.matches) return invalid("idempotency_key_reused");
      return this.result(existing);
    }
    if (instant.epochMilliseconds <= Date.now()) return invalid("expired");
    const scheduled_at = instant.toString();
    const request_id = crypto.randomUUID(),
      alarm_id = crypto.randomUUID();
    this.sql.exec(
      "INSERT INTO requests VALUES (?,?,?,?,?,?,?,NULL)",
      request_id,
      alarm_id,
      grant_id,
      idempotency_key,
      instant.epochMilliseconds,
      JSON.stringify({ scheduled_at, label }),
      digest,
    );
    // New work goes out at once and restarts the intervals for everything waiting.
    this.ctx.storage.kv.put("wake", unsent());
    this.planWakeUp();
    return new Promise((resolve) => {
      const timeout = setTimeout(
        () => {
          this.waiters.delete(request_id);
          resolve(
            this.unconfirmed(request_id, alarm_id, instant.epochMilliseconds),
          );
        },
        Math.min(10000, instant.epochMilliseconds - Date.now()),
      );
      this.waiters.set(request_id, (result) => {
        clearTimeout(timeout);
        this.waiters.delete(request_id);
        resolve(result);
      });
    });
  }
  unconfirmed(request_id, alarm_id, deadline) {
    if (deadline <= Date.now())
      return {
        request_id,
        status: "expired",
        warning: "Application is unconfirmed. The alarm may still ring.",
        next_action: "none",
      };
    return { request_id, alarm_id, status: "queued", next_action: "none" };
  }
  pending() {
    return this.sql
      .exec(
        `SELECT request_id,alarm_id,grant_id,payload FROM requests WHERE ${waiting}`,
        Date.now(),
      )
      .toArray()
      .map(({ payload, ...ids }) => {
        const changes = JSON.parse(payload);
        return {
          ...ids,
          operation: "set_alarm",
          sequence: 1,
          expected_revision: null,
          deadline: changes.scheduled_at,
          changes,
        };
      });
  }
}
