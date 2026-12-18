# Alarms

An assistant can request alarms on a person's phone. The phone determines which alarms are scheduled.

## Language

**Alarm**:
A one-time alert scheduled on the phone for a specified date, time and time zone.
_Avoid_: Timer, reminder

**Label**:
An optional short name for an **Alarm**, such as “Leave for the airport”.
_Avoid_: Title

**Pairing**:
The phone user's authorization for one assistant to access the phone's **Alarm** list.

**External reference**:
An optional identifier an assistant reuses across runs to associate an **Alarm** with a commitment, such as a calendar event.

**Alarm metadata**:
Optional context an assistant stores alongside an **Alarm** for future use. It can include an **External reference**, a **Reminder offset** and custom details.

**Reminder offset**:
The intended number of minutes an **Alarm** should ring before its associated commitment.

**Recent alarms**:
Completed, missed and skipped **Alarms** available for reuse on the phone for seven days.

**Queued**:
The status of a pending request to create, update or cancel an **Alarm** while awaiting confirmation from the phone.
_Avoid_: Scheduled, confirmed

**Expired request**:
A request whose delivery deadline passed without confirmation. The **Alarm** may still have been scheduled if its confirmation was lost.

**Snooze**:
A ten-minute postponement of a ringing **Alarm**.
_Avoid_: Dismissal, cancellation

**Disabled alarm**:
An **Alarm** temporarily prevented from ringing. It can be re-enabled until its scheduled time.

**Missed alarm**:
An **Alarm** that timed out unattended, came due while the phone was powered off, or came due while Android did not allow exact alarms. It never rings late.

**Completed alarm**:
An **Alarm** dismissed by the user while ringing.

**Skipped alarm**:
A **Disabled alarm** that reached its scheduled time without being re-enabled.

**Failed request**:
A request known to have been rejected or to have failed to apply.

**Delivery deadline**:
The instant from which a pending change can no longer be applied to the **Alarm**.
