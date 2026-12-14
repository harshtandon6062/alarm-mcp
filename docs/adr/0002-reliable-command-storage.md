# Store alarm commands in SQLite-backed Cloudflare Durable Objects

Concurrent retries must agree on whether a command has already been accepted. Use transactional Durable Object storage for pending commands, duplicate prevention, acknowledgements and retry scheduling. Keep Workers KV for OAuth and the phone as the authority on scheduled alarms.
