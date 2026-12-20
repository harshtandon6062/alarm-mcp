package com.harshtandon.alarmmcp.alarm

import java.time.Instant

/** An assistant's change to a current alarm, as the Worker sent it (#15). */
internal data class UpdateRequest(
  val requestId: String,
  val alarmId: String,
  /** The assistant asking. It becomes the alarm's latest author. */
  val grantId: String,
  /** The command's place among all commands for this alarm. Its creation was the first. */
  val sequence: Int,
  /** The revision the assistant read. Any other current revision makes this a conflict. */
  val expectedRevision: Int,
  /**
   * After this the phone never applies the change: the alarm's next ring when the assistant asked,
   * or the new time if that is earlier. A later snooze does not extend it.
   */
  val deadline: Instant,
  val changes: AlarmChanges,
)

/** The fields an assistant may change. A null property leaves that field as it is. */
internal data class AlarmChanges(
  /** A new time, which ends a snooze. */
  val scheduledAt: Instant? = null,
  val label: Change<String>? = null,
  val referenceTime: Change<Instant>? = null,
  val offsetMinutes: Change<Int>? = null,
  /** A JSON object that replaces all of the alarm's custom pairs. */
  val metadata: Change<String>? = null,
)

/** A new value for a field, or null to remove it. */
internal data class Change<out T>(val value: T?)

/** The phone's lasting answer to an [UpdateRequest]. */
internal data class UpdateAnswer(
  val requestId: String,
  val alarmId: String,
  val sequence: Int,
  val status: Status,
  /** The alarm's new revision once [Status.Applied], or its current one for a [Status.Conflict]. */
  val revision: Int?,
  val answeredAt: Instant,
  /** Whether the Worker has accepted this answer. Until then every contact sends it again. */
  val delivered: Boolean = false,
) {
  /** When the change was applied, if it was. */
  val appliedAt: Instant?
    get() = answeredAt.takeIf { status == Status.Applied }

  enum class Status {
    Applied,
    /** The alarm had another revision, so nothing changed. */
    Conflict,
    /** No current alarm has this ID, so nothing changed. */
    NotFound,
    /** Android refused the new time without exact alarm access, so nothing changed. */
    AccessRequired,
    /** The phone never had the request before its deadline, so nothing changed (#19). */
    NotDelivered,
    /** Android held as many alarms as it allows the app, so the new time was refused (#145). */
    PhoneFull,
  }
}
