---
layout: default
title: Help
permalink: /help/
---

# Agent Alarm help


## Set an alarm

Tap +, pick a time on the dial or type it, choose a date if it isn't today or tomorrow, add a label if you like, and tap Save. The first time, the app asks to allow exact alarms, notifications and the full-screen ringing screen.

## When an alarm rings

Snooze postpones it by ten minutes; you can snooze again. Dismiss stops it. The volume buttons also snooze. Alarms that ring together share one screen. An alarm left ringing stops after ten minutes and shows as Missed.

## Connect Claude

1. Tap Connect assistant and copy the connector URL.
2. In Claude, open the connectors page, choose Add, then Add custom connector, and paste the URL.
3. Choose Connect. On the page Claude opens, enter the code from Generate code on your phone within five minutes.
4. On your phone, tap Check for request and then Allow.
5. Back in Claude, choose Continue, then ask something like "Set an alarm for 7 AM tomorrow".

A connected assistant can see and change all your current alarms. It cannot see Recent.

## Disconnect

Settings > Connected assistants > Disconnect. Alarms already set stay on your phone. Disconnecting the last assistant deletes your alarm list from our server.

## An alarm didn't ring

- Check Settings > Permissions: exact alarms must be allowed. Without it Agent Alarm cannot schedule alarms, and alarms that came due are shown as Missed.
- Check the phone's alarm volume.
- Alarms due after a restart, before you first unlock the phone, are shown as Missed once you unlock it.
- An assistant's change may still be on its way if the phone was offline. Open the app to fetch it.

## Report a problem

Open an issue on <a href="{{ site.issues_url }}">GitHub Issues</a> (a free GitHub account is needed). Say what you did, what you expected and what happened, and your phone model and Android version. Leave out alarm labels or anything private, because issues are public. For a privacy or security problem, [report it privately]({{ '/security/' | relative_url }}) instead.
