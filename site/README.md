# Agent Alarm site (source only)

GitHub Pages source for the homepage, privacy policy, terms, help and private reporting page (#27). It is **not published**: Pages is not enabled, and publishing waits for Harsh's approval.

- Preview locally: `jekyll serve -s site -d /tmp/site` (Jekyll 3.10, as GitHub Pages uses).
- Before publishing, set `contact_email` and `effective_date` in `_config.yml` and replace the lost-phone retention placeholder in `privacy.md` (#95). While `contact_email` is empty the pages say an address is coming, and the publish workflow refuses to run.
- Publishing: enable Pages with "GitHub Actions" as the source, then run the "Publish site" workflow by hand. It runs only from the default branch and never on a push.
