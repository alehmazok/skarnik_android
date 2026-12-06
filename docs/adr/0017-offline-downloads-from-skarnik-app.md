# 0017. Offline dictionaries: download skarnik.app's shards, not Supabase

**Status:** Accepted (2026-12-01)

## Context

Downloads read `main_word` from Supabase page by page (as in Flutter), resuming after the last row id. Supabase's
Free plan allows 5 GB of egress a month. The Nov 8 – Dec 8, 2026 cycle reached 6.22 GB, and the steady part
was these downloads: about 17 MB for one Тлумачальны download, about five full downloads a day across the apps.
Over the quota, Supabase may restrict the project, which would also break word lookups in every app.

skarnik.app already builds the whole table into gzipped shards of 10,000 word ids for its installed web app,
keeps them on disk and rebuilds them only when words change or after a week (skarnik.app#40). Its web shards
carry sanitized HTML, which drops what the app renders (`data-word` links, colours), so it also builds app
shards with the raw translation: `/offline-data/apps/manifest.json` and `/offline-data/apps/<dict>/<n>.ndjson`.

Alternatives: a Supabase Pro plan (a monthly cost for a free app); Supabase Storage files (egress counts the
same); the admin API (one self-hosted server, no bulk endpoint, and it is the last fallback for lookups).

## Decision

`SkarnikAppOfflineDictionarySource` downloads the app shards. A page is one shard; the cursor is a word id: the
end of the last downloaded shard's id range, saved under `download_word_cursor_<dict>`. A shard whose word count
differs from the manifest is treated as a network error and retried. Supabase stays for single-word lookups.

The old cursor `download_cursor_<dict>` (Flutter and 4.1.1 and earlier) holds a Supabase row id, which says
nothing about word ids. A download left unfinished under it still shows as unfinished and starts over from the
first shard; stored words are replaced, so nothing is lost.

## Consequences

- A full download costs no Supabase egress and is smaller: the shards are gzipped on the server once.
- skarnik.app must serve the shards: while it builds them after a first deploy it answers 503 with
  `Retry-After: 20`. Retries wait that long (up to 30 s each, 4 retries), so a download rides out a build of
  about two minutes; past that it fails and a tap resumes it. Downloads no longer depend on Supabase.
- Older installs keep downloading from Supabase until users update.
- Shards come with hashes, so a later version could update downloaded dictionaries by fetching only changed
  shards (the web app does this daily).
