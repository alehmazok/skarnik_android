# Architecture Decision Records

One file per decision that had real alternatives: `NNNN-short-title.md`, numbered in order, never renumbered.
Rules without alternatives go straight into [CLAUDE.md](../CLAUDE.md). A superseded ADR stays, with its
status changed to `Superseded by NNNN`.

Template: **Status** (Proposed / Accepted / Superseded by NNNN), **Context**, **Decision**, **Consequences**.

| # | Decision | Status |
|---|---|---|
| [0001](0001-objectbox-on-flutter-stores.md) | Keep ObjectBox and open the Flutter stores in place | Accepted |
| [0002](0002-maestro-end-to-end-tests.md) | Maestro for end-to-end tests | Accepted |
| [0003](0003-translation-network-and-html.md) | Translation: plain OkHttp, PostgREST without an SDK, jsoup HTML rendering | Accepted |
| [0004](0004-offline-downloads-in-workmanager.md) | Offline dictionary downloads run as a WorkManager job | Accepted |
| [0005](0005-firebase-app-distribution.md) | Firebase App Distribution via its Gradle plugin, on every merge to main | Accepted |
| [0006](0006-word-of-the-day-widget.md) | Word-of-the-day widget: Glance, a periodic job while placed, state in its own DataStore | Accepted |
| [0007](0007-analytics-and-consent.md) | Analytics: Firebase without the google-services plugin, one typed event logger, off until consent | Accepted |
| [0008](0008-sentry-crash-reporting.md) | Crash reporting: Sentry SDK without its Gradle plugin, not gated by analytics consent, non-fatals without network errors | Accepted |
| [0009](0009-wide-screen-list-detail.md) | Wide screens: own list–detail layout with a nested NavHost per list | Accepted |
| [0010](0010-baseline-profile.md) | Startup performance: committed Baseline Profile generated on CI's emulator, profileinstaller, startup macrobenchmark | Accepted |
| [0011](0011-whats-new.md) | What's new: release notes bundled in the app, a sheet once after an update, detected by package install times | Accepted |
| [0012](0012-edge-to-edge-play-warning.md) | Edge-to-edge: keep androidx `enableEdgeToEdge()` despite Play's deprecated-API warning | Accepted |
| [0013](0013-dictionary-link-experiment.md) | Dictionary link placement: one Remote Config string for a Firebase A/B test (`header`/`footer`/`none`) | Accepted |
| [0014](0014-fixed-http-cache-lifetime.md) | HTTP cache lifetime: a 24-hour constant, not Flutter's Remote Config parameter | Accepted |
| [0015](0015-screen-views.md) | Screen views: `screen_view` logged by hand from navigation destinations and tabs, automatic reporting off | Accepted |
| [0016](0016-in-app-updates.md) | In-app updates: Play's flexible flow once per available version, immediate below Remote Config `min_supported_version_code` | Accepted |
| [0017](0017-offline-downloads-from-skarnik-app.md) | Offline dictionaries: download skarnik.app's app shards instead of Supabase, word-id cursor | Accepted |
