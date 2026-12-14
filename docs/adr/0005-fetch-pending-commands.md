# Fetch pending commands after a push

Use Firebase Cloud Messaging to ask a paired phone to fetch current commands from the Worker. The extra network round trip keeps alarm details out of push messages and lets the Worker withhold expired, withdrawn or revoked commands. A command already fetched can still arrive late, so the phone checks deadlines, revocations it knows about, ordering and local revisions before applying it.
