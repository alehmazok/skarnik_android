# Architecture

Living reference for how the app is built. It describes the target shape; sections marked *(planned)*
arrive with the feature PR named in [parity.md](parity.md). Why a choice was made lives in [adr/](adr/README.md).

## Overview

```mermaid
flowchart TD
    subgraph UI["UI (Compose)"]
        Screen["Screen composable"] -->|events| VM["ViewModel<br/>StateFlow&lt;UiState&gt;"]
        VM -->|UiState| Screen
    end
    VM --> UC["Use case<br/>(only when it holds logic)"]
    VM --> Repo
    UC --> Repo["Repository<br/>interface"]
    Repo --> OB[("ObjectBox<br/>search · history · translation")]
    Repo --> DS[("DataStore<br/>preferences")]
    Repo --> Net["Network<br/>admin API · Supabase · starnik.by"]
    WM["WorkManager"] --> Repo
    Widget["Glance widget"] --> Repo
```

One Activity (`MainActivity`) hosts a Compose `NavHost`. Each screen has one ViewModel exposing a single
immutable `UiState` as `StateFlow`; the screen renders it and sends events back as method calls. ViewModels
call use cases where there is real logic (search fallbacks, translation chain, downloads) and repositories
directly otherwise. Repositories are interfaces owned by the feature; implementations sit in the feature's
`data` package and are bound with Hilt `@Binds`.

## Packages

```
by.mazokaleh.skarnik
├── SkarnikApplication, MainActivity
├── navigation/            NavHost, top-level routes, bottom bar
├── ui/theme/              Material 3 theme
├── core/
│   ├── common/            dispatcher qualifiers, result helpers
│   ├── model/             Dictionary and other shared domain types
│   ├── database/          ObjectBox entities, store opener, SkarnikDatabase
│   ├── network/           OkHttp client with disk cache, suspend calls
│   └── analytics/         Analytics (Firebase), typed events, AnalyticsConsent
└── feature/
    ├── consent/           first-launch analytics consent dialog
    ├── home/              top-level screen with the navigation bar
    ├── search/            word search
    ├── translation/       translation screen, source chain, HTML renderer
    ├── history/ favorites/   History and Bookmarks tabs, their repositories and the sort setting
    ├── vocabulary/        Dictionary tab: whole dictionaries in alphabetical order, letter index
    ├── offline/           offline dictionary downloads: skarnik.app shards, WorkManager job, rate limit
    ├── settings/          Settings screen (offline, appearance, history, contact, About sheet), settings button
    ├── stress/            «На́ціск»: stress candidates, starnik.by → skarnik_admin lookup, stress table
    ├── widget/            «Слова дня» Glance widget, hourly refresh worker, word picker
    ├── update/            Google Play in-app updates: flexible prompt, immediate below a minimum, restart snackbar
```

Each feature uses `data/` (repository implementations, DTOs), `domain/` (use cases, feature models, only
if needed) and `ui/` (screens, ViewModels, UiState). A single Gradle module for now; features move into
modules only if build times call for it. `:baselineprofile` is a test module that only generates the Baseline
Profile and benchmarks startup ([ADR 0010](adr/0010-baseline-profile.md)).

## Theme

`ui/theme/SkarnikTheme` takes `ThemeMode` (System/Light/Dark) and `useDynamicColor`. Dynamic colour
(Android 12+) is the default; the brand palette (white/`#E1251B`, `#0F0F10`/`#FF4438`, as on skarnik.app) is
used when the user turns dynamic colour off or the device is older. Both settings live in
`core/settings/AppearanceSettings` (DataStore keys `theme_mode`, `dynamic_color`); `MainActivity` collects them
and composes nothing until the first value arrives, so a forced theme never flashes the system one. It also
re-applies `enableEdgeToEdge` with the chosen dark/light, so system bar icons follow the app theme. Translation HTML colours are mapped to colour-scheme roles so
they stay readable in every scheme.

## Dependency injection

Hilt with KSP. `SingletonComponent` holds the database, HTTP client and repositories; ViewModels use
`@HiltViewModel`. Coroutine dispatchers are injected through `@IoDispatcher` and `@DefaultDispatcher` so
tests can swap them.

## Navigation

Navigation Compose with type-safe routes (`@Serializable` objects/classes). Target graph, mirroring Flutter:

- `HomeRoute` holds the bottom bar: History (start), Bookmarks, Dictionary (vocabulary). Tabs switch
  inside the one destination; a `SaveableStateHolder` keeps each tab's scroll position and its ViewModel lives
  on the `HomeRoute` entry, so hidden tabs keep their data. Back on another tab returns to History. Search and
  Translation open full screen above it.
- Full-screen: Search, Settings, Translation(`langId`, `wordId`, `word`), Stress(`word`) → StressTable(`id`, `source`, `word`, `tableName`).
- Wide screens ([ADR 0009](adr/0009-wide-screen-list-detail.md)): a `NavigationRail` replaces the bar from 600 dp.
  From 840 dp each tab and the search screen show their list at 360 dp with the tapped word beside it, in a
  nested `NavHost` per list (`navigation/TranslationPane.kt`: placeholder → translation → links and stress
  screens); the open row is highlighted. Below 840 dp a tap opens the word full screen; a word still open when the
  window narrows takes the list's place until back.
- Deep links `skarnik.app/r/<dict>/<id>` open Translation.

## Local storage

Three ObjectBox stores, inherited from the Flutter app and opened at the same paths with the same model
UIDs ([ADR 0001](adr/0001-objectbox-on-flutter-stores.md)):

| Store | Directory | Entities | Contents |
|---|---|---|---|
| search | `app_flutter/objectbox_search` | `ObjectboxSearchWord` | ~316k words, seeded on first launch from `assets/objectbox/search_seed.mdb.gzip` |
| history | `app_flutter/objectbox_history` | `ObjectboxHistoryWord`, `ObjectboxFavoriteWord` | search history and bookmarks |
| translation | `app_flutter/objectbox_translation` | `ObjectboxTranslationWord` | cached translations and downloaded offline dictionaries |

`SkarnikDatabase.stores()` opens all three once, lazily, on the IO dispatcher. Small key-value settings
(analytics consent, bookmark sort order, review counter, download cursors, widget history) move to DataStore,
migrated by the feature that owns each key from Flutter's `files/datastore/FlutterSharedPreferences.preferences_pb`
(Flutter's `SharedPreferencesAsync` is a Preferences DataStore on Android, so it is read with DataStore itself).
Flutter's HTTP response cache `DioCache.db` is a cache, not user data, and is deleted once after the upgrade.

## Search

`feature/search`: `SearchWordsUseCase` (domain) holds the algorithm ported from `ObjectboxSearchRepository`;
`SearchIndex` is the query interface, implemented on the search store by `ObjectBoxSearchIndex` (IO dispatcher).

1. Lowercase; prefix query on `lword`, then on `lwordMask` minus the ids already found, each for the query as
   typed and with letter substitutions (и→і, е→ё, щ→ў, ъ/'→‘), case-sensitive (the index is lowercase), 15 per stage.
2. Nothing found and ≥3 letters: load the first-letter bucket (up to 65k rows) and rank by Damerau–Levenshtein
   (distance 1 up to 5 letters, else 2) on `@DefaultDispatcher`.
3. Still nothing and the query starts with a one-letter preposition/conjunction: run 1–2 once without it.

`SearchViewModel` trims and debounces the query (50 ms, like Flutter) and cancels a running search when the
query changes (`mapLatest`). The screen is a full-screen expanded M3 `SearchBar` opened from a collapsed bar on
the start screen. `ObjectBoxSearchTest` runs the algorithm against the real bundled index.

## Translation

`feature/translation`, ported from Flutter's `TranslationCubit` and `GetTranslationUseCase`
([ADR 0003](adr/0003-translation-network-and-html.md)). The source order is the same in every Skarnik app
(Aleh, 2026-11-05): local store, Supabase, admin API. Flutter asked the API before Supabase:

```mermaid
flowchart LR
    W["Search index<br/>(word by langId + wordId)"] --> L["Local store<br/>(offline dictionaries)"]
    L -->|miss| S["Supabase main_word<br/>(PostgREST)"]
    S -->|error, no row or empty| A["Admin API<br/>/api/words/&lt;dict&gt;/&lt;id&gt;/"]
```

- `TranslationRoute(langId, wordId, word?, saveToHistory, redirectedFrom?)`; the ViewModel is assisted-injected
  with the route. It looks the word up in the index (so links and redirects open by id), runs the chain, saves
  the word to history (unless opened from history/bookmarks) and reads the bookmark state.
- Any source may answer with `redirect_to` (a `WordLink`: `skarnik.app/r/...`, `/<dict>/<id>` on any host or a bare
  path); the target replaces the alias in the back stack and shows «Перанакіравана з «…»».
- Both network sources go through one OkHttp client; a network interceptor makes successful GETs fresh in a
  20 MB disk cache (`cache/http`) for a fixed 24 h ([ADR 0014](adr/0014-fixed-http-cache-lifetime.md)). When a GET fails
  without an HTTP answer, `fetch` retries it once from the cache only (`FORCE_CACHE`), so words opened before
  still show offline after their 24 h. The app fetches Remote Config at every start without waiting for it (`core/config/RemoteConfig`).
- `translationHtmlToAnnotatedString` parses the HTML with jsoup and maps legacy colours to colour-scheme roles;
  links are `LinkAnnotation`s. The text is selectable.
- History and bookmark writes live in `feature/history/data` and `feature/favorites/data`; the tabs that list
  them come with their own PRs.

## History and bookmarks

`feature/history` and `feature/favorites` read the history store through `BoxStore.changes<T>()`
(`core/database/ObjectBoxChanges.kt`): a Flow that emits once and after every transaction touching the entity,
whatever wrote it, so both tabs update live (Flutter's bookmarks tab did not, skarnik-flutter#19). Each emission
re-runs a limited query (`limit + 1` rows, the extra one tells whether more follow); the ViewModel grows the
limit by 25 when the last row shows. Bookmarks sort by id (date added) or by `word`. Removing a bookmark deletes
it at once; undo puts the same row back with its old id, so it keeps its place in the date order.

## Dictionary (vocabulary)

`feature/vocabulary` lists a whole dictionary (~100k words) from the search store. `ObjectBoxVocabularyRepository`
reads it with `Query.forEach` (one entity at a time) on the IO dispatcher; `LoadVocabularyUseCase` sorts it on the
default dispatcher with an `Alphabet` sort key (each letter mapped to a private-use character in Belarusian or
Russian alphabet order, since code-point order puts ё, і, ў after я) and groups it by the stored `letter`, as the
iOS app does. Each `VocabularySection` knows its header's row in the flat list, so the letter index jumps with
`LazyListState.scrollToItem` in O(1). The ViewModel lives on the `HomeRoute` entry and keeps every dictionary it
has loaded (a few MB each). The list is one `LazyColumn` with sticky headers; `LetterIndexBar` maps a touch or
drag to a letter and opts out of the system back gesture at the screen edge.

## Settings (DataStore)

One Preferences DataStore, `files/datastore/settings.preferences_pb`, provided by `core/datastore`. Flutter's
`FlutterSharedPreferences.preferences_pb` is opened read-only as a second DataStore (`@FlutterPreferences`).
Each feature contributes a `FlutterPreferencesMigration` into a Hilt set; it copies that feature's keys once and
sets a `migrated_from_flutter_<name>` flag. An unreadable Flutter file counts as empty. Keys keep Flutter's
names and values (`favorites_sort_order` = `dateAdded` | `alphabetical`).

## Offline dictionaries

`feature/offline` ([ADR 0004](adr/0004-offline-downloads-in-workmanager.md)). Tapping a dictionary in Settings
checks the rate limit (4 starts per 5 minutes) and enqueues unique work `offline_dictionary_<path>` (policy
`KEEP`, so a second tap never runs a parallel download). `DownloadDictionaryWorker` (Hilt worker; WorkManager is
initialised by `SkarnikApplication` with `HiltWorkerFactory`) runs `DownloadDictionaryUseCase`:

1. Count the dictionary in Supabase (`Prefer: count=exact`, `Content-Range`). Drop a cursor that has no stored
   words behind it.
2. Fetch `main_word` keyset pages (`id > cursor`, `order=id.asc`, 5000 asked, Supabase may return fewer) until a
   page is empty; write each page into the translation store in one transaction (unique `key` replaces), then
   save the page's last `id` as `download_cursor_<path>`. Each request is retried 5 times on `IOException`.
3. Clear the cursor. Progress goes out through `setProgress`.

Download requests use the app's OkHttp client without the HTTP cache and with a longer call timeout. The
Settings row combines three flows: the job's `WorkInfo`, the stored word count (`BoxStore.changes`) and the
cursor; `OfflineDictionaryStatus.of` turns them into not downloaded / downloading / downloaded / failed. The
translation screen reads downloaded words first (`ObjectBoxLocalTranslationSource`).

## Stress (націск)

`feature/stress`, ported from Flutter's stress feature (spec: skarnik-flutter `shared/stress_spec.md`).
`stressCandidates(word, html)` gives the translation screen the words for the «На́ціск» chip. `StressResolver`
runs the cascade over two `StressBackend`s: `StarnikStressBackend` (JSON word list, the table scraped from the
`/pravapis/<id>` page with jsoup) and `AdminStressBackend` (skarnik_admin JSON, whose `word`/`lemma` fields are
swapped on reading). Entries carry their `StressSource`, because ids of the two backends are unrelated; a table
is fetched only from the entry's source. The chip's `StressLookupViewModel` (scoped to the translation) resolves
the word in place: one match opens `StressTableRoute(id, source, word, tableName, meaning)`, several open
`StressPickerSheet` (a modal bottom sheet, entries grouped by `stressPickerSections`), nothing or an error shows a
snackbar. Table cells are rendered with the
translation HTML converter, which also styles the tables' `pytanne` and `skarot` classes.

## Word-of-the-day widget

`feature/widget` ([ADR 0006](adr/0006-word-of-the-day-widget.md)). `RefreshWordOfTheDayUseCase` holds Flutter's
algorithm: up to 30 random Бел-Рус words from the search store (`ObjectBoxRandomWordSource`, random offset),
skipping words the widget history marks as recent or similar, translated through `GetTranslationUseCase`, and
rejected by `WordSimilarity` when the translation is the same word. The widget has its own DataStore
(`word_of_the_day.preferences_pb`) for its history and the current word.

`WordOfTheDayWorker` runs as one unique periodic job (hourly, `KEEP`), enqueued by the receiver on `onEnabled`
and `onUpdate` (sent after app updates and reboots too) and cancelled on `onDisabled`; a new periodic job runs at
once, so a new widget gets a word right away. After a refresh it calls `updateAll`, and
`WordOfTheDayWidget.provideGlance` reads the current word through a Hilt entry point. A tap starts
`MainActivity` with `WordLinkIntents.EXTRA_WORD_LINK`; the activity passes the parsed `WordLink` to the NavHost
(`WordLinkEffect`), which opens the translation over the start screen. App links (9.1) will feed the same path.

`feature/update` ([ADR 0016](adr/0016-in-app-updates.md)). `AppUpdateHost` at the app root asks
`AppUpdateViewModel` to check Play (`PlayAppUpdates`) at each `ON_RESUME` once consent is answered;
`ChooseAppUpdateUseCase` picks the flow (immediate below Remote Config `min_supported_version_code`, else
flexible once per available `versionCode`). The host starts it with an Activity Result launcher and shows the
restart snackbar in `LocalAppSnackbarHostState`, which the home screen's Scaffold displays above its navigation bar.

## Analytics and crash reporting

Analytics ([ADR 0007](adr/0007-analytics-and-consent.md)): ViewModels call `Analytics.log(AnalyticsEvent)`
and forget it. `AnalyticsEvent` is a sealed class with Flutter's event names and parameters, so the Firebase
reports continue across the update; `FirebaseAnalyticsTracker` turns it into a `Bundle`. Firebase is configured
from `gradle.properties` through generated string resources, without the google-services plugin.

Collection is off in the manifest. `AnalyticsConsent` keeps the answer under Flutter's keys
(`analytics_consent_answered`, `analytics_consent_granted`, migrated from Flutter's preferences), switches
collection on or off when it changes, and re-applies it at every app start. `AnalyticsConsentHost` at the app
root shows the non-dismissible dialog until there is an answer; the Settings switch writes the same answer.
Debug builds have collection deactivated for good and print events to Logcat (tag `Analytics`).
Whenever it switches collection on, `AnalyticsConsent` also sets the `install_source` user property from
`InstallSourceReader` (the installing package mapped by `InstallSource.fromInstaller`), so GA4 can count users
per store.

Remote Config (8.8) is fetched at app start, without waiting, by `core/config/RemoteConfig`.

Crash reporting ([ADR 0008](adr/0008-sentry-crash-reporting.md)): Sentry (sponsored org `skarnik`) instead of
Crashlytics. `CrashReporting.start` runs first in `SkarnikApplication.onCreate`, only in release builds that got a
DSN (the `SENTRY_DSN` secret in CI); the SDK reports crashes, ANRs and native crashes. Caught errors go through
`logError(tag, message, error)`, which logs to Logcat and reports a non-fatal, except network and HTTP failures
(`IOException`). Only the exception and tag are sent; messages and screenshots, which can hold the user's query,
are not.

## Testing

- JVM unit tests for logic, repositories and ViewModels (fakes, coroutines-test, Turbine).
- ObjectBox runs in JVM tests via `objectbox-linux`; `ObjectBoxStoreOpenerTest` opens the real Flutter seed DB.
- Compose UI tests for key screens; screenshots of Flutter screens in `docs/screens/` as the visual reference.
- Maestro end-to-end flows (`.maestro/`) for user journeys and the Flutter → native upgrade, run on an emulator in CI.
- CI (GitHub Actions): ktlint, detekt, Android Lint, unit tests, debug APK artifact, ObjectBox model drift check;
  then an `e2e` job runs the Maestro flows on an emulator and uploads screenshots.
