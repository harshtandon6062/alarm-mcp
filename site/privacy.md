---
layout: default
title: Privacy policy
permalink: /privacy/
---

# Privacy policy


Effective: {% if site.effective_date != "" %}{{ site.effective_date }}{% else %}<span class="pending">set on publication</span>{% endif %}

Agent Alarm is an Android alarm clock that AI assistants you connect can set alarms on. It is made by Harsh Tandon, an individual developer ("we"). Contact: {% include contact.html %}.

## In short

- Without a connected assistant, nothing leaves your phone.
- When you connect an assistant, your current alarm list goes to our server so that assistant can read and change it.
- We do not sell data, show ads, run analytics or track you.
- Disconnecting your last assistant deletes your alarm list from our server.

## Using Agent Alarm on its own

Your alarms, their labels and your Recent list are stored only on your phone. They are not backed up by the app. Uninstalling the app deletes them.

## Connecting an assistant

You connect an assistant, such as Claude, with a code generated on your phone and an approval on your phone. While at least one assistant is connected:

- **Your current alarms** are sent to our server: each alarm's time, snooze time, on or off state, label, who created or last changed it, and any reference, time, lead time or custom details an assistant attached to it. Every connected assistant can see all current alarms, including ones you created yourself.
- **Changes an assistant asks for** pass through our server to your phone: the requested time, time zone, label and details.
- **How an assistant's alarms ended** (dismissed, missed, skipped, deleted or cancelled, and when) is shared with the assistant that created that alarm, without its label or custom details.
- **Your Recent list stays on your phone.** Assistants cannot read it.
- **Technical identifiers:** a random installation identifier created on your phone, a push token from Google Firebase Cloud Messaging, and the access records that let each assistant connect.
- **IP addresses** of pairing requests are converted to a one-way hash and kept for about a minute to limit guessing of codes.

Assistants are run by other companies under their own privacy policies. What an assistant does with the alarm information it reads is covered by its policy, not this one.

## Why we use it

Only to deliver alarms between your assistants and your phone, keep each assistant's access separate, prevent duplicate or stale changes, and protect the service from abuse.

## Who processes it

- **Cloudflare** hosts our server and its storage.
- **Google Firebase Cloud Messaging** wakes your phone when an assistant sends a change. The message carries no alarm details.

They process data on our behalf. We do not share data with anyone else, except where the law requires it.

## How long we keep it

- Your alarm list on the server is replaced each time your phone sends a new one, and deleted when you disconnect your last assistant.
- If you allow an assistant on your phone but don't finish connecting it before the code expires, it is never connected. When no other assistant is connected, what your phone sent for it is deleted at that time.
- An assistant's request details are removed once the request is delivered or can no longer apply, or as soon as you disconnect that assistant. Its outcome is kept for seven days.
- How an alarm ended is kept for seven days after its final ring time, or until you disconnect the assistant that created it.
- Small records that stop an old request being replayed, and a list of disconnected assistants, are kept as long as they are needed for that purpose.
- Pairing codes expire after five minutes. An assistant's access lapses 90 days after it last renewed it.
- If the phone stops contacting the server for 90 days, for example because it was lost or reset or the app was removed, the server deletes what it holds for that phone within a day after the 90 days end. An assistant's activity alone does not count as contact. Only a record of which assistants were connected stays, for up to 90 more days, so they cannot use their old access; then it goes too. Alarms on the phone are not affected.

## Your choices

- Disconnect an assistant in Settings > Connected assistants. That assistant loses access at once; your alarms stay on the phone.
- Disconnecting the last assistant deletes your alarm list from our server.
- Uninstalling the app deletes everything stored on your phone.
- To ask about or request deletion of other data, email {% include contact.html %}. Privacy and security reports go to the same address; see [Report a privacy or security problem]({{ "/security/" | relative_url }}). Because we identify phones only by a random identifier, we may need your help to find your data.

## Security

All connections use HTTPS. Pairing codes are single use. Each assistant gets its own access that you can revoke. Logs leave out alarm labels, details and personal information.

## Children

Agent Alarm is not directed at children under 13.

## Changes

We will post changes here and update the effective date.
