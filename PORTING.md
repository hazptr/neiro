# Keeping Neiro on top of Mihon

Neiro is Mihon plus a small set of changes. The goal is that each new Mihon version merges with few or
no conflicts, so the rules below keep Neiro's changes out of the files Mihon edits most.

## Updating to a new Mihon version

```sh
scripts/sync-mihon.sh v0.22.0     # or: scripts/sync-mihon.sh main
```

The script merges Mihon into the current branch (merging, not rebasing, so history and release tags stay
intact) and, when Mihon's version changed, resets `neiro.properties` to `release=1`. With conflicts it stops before the
commit: resolve them, then `scripts/sync-mihon.sh --commit`. The **Mihon drift**
workflow test-merges Mihon's main branch every week and lists the files that would conflict and Mihon's commits in the
owned areas, so they show up before a release is cut.

### Owned areas

`scripts/owned-areas.txt` has the parts of Mihon that are Neiro's own by now, each with its old paths, where its code is now
(both, as git follows a moved file and puts Mihon's lines into ours without a conflict), the Mihon commit looked at last, and
what is still to come. An area without paths isn't taken yet.

- `sync-mihon.sh` doesn't start while Mihon changed something there that nobody has looked at. Go through its commits: copied
  with its test, or not needed, with a word why in the message of the commit that moves `seen` on. What can only be copied
  after the merge, or belongs to a later step, gets an `open` line, which each merge shows again.
- In the merge all of it stays as it was: files Mihon changed, those it has where we deleted them, and new ones of its own.
  `--commit` refuses while anything there differs; `scripts/owned-areas put-back` takes that out.
- It also stops when a file moved to a place the list doesn't have, by us or by Mihon.

After the merge:

1. Build and test: `./gradlew spotlessCheck testDebugUnitTest assembleRelease -Pdist=github`, and
   `scripts/check-backup-compat.sh`.
2. On a device, open a chapter with background music: it plays, the mute button appears in
   the reader menu, a downloaded chapter plays offline, and the extension store shows the music badge.
3. Compare the release APK's permissions with the last release
   (`aapt2 dump badging <apk> | grep uses-permission`). Any new permission, network call or stored data
   has to go into the privacy policy (`site/privacy/index.html`).
4. Diff `MangaInfoHeader.kt` and the blocks of `MangaScreen.kt` that Neiro replaced (the phone list's info box,
   action row and description items, the tablet's first column) across the merge
   (`git diff <old mihon> <new mihon> -- <file>`), and port anything new into `neiro.story` and
   what it draws with (`SeriesAbout`, `SeriesFacts`, `SeriesCover` in `neiro.preview`). Those Mihon components are
   unused now, so their changes merge without a conflict and would never show.
5. Add a section for the new version to `NEIRO_CHANGES.md` and tag `v<mihon version>.<release>`.

## Rules for Neiro changes

"Put code in Neiro's own files" and "Don't delete" hold outside the owned areas. Inside them there is no unused Mihon code. A hook
there is a call on something the class was given, not on an object that fetches for itself.

- **Put code in Neiro's own files.** Features live under `app/src/main/java/neiro/` (for example
  `neiro.bgm.ChapterAudioSupport`, `neiro.bgm.ReaderBgmController`). Mihon's files only get short hooks
  that call into them: a constructor parameter, one call, one line in a `when`.
- **Don't delete Mihon's code or files.** Stop calling it instead. A deleted file conflicts every time
  Mihon edits it; an unused one never does. The exceptions are files that would put Mihon's name on
  Neiro's repo or app (the funding file, issue templates, Mihon's Firebase config),
  `update_website.yml`, which updates Mihon's site, and the store page in `fastlane/metadata/android/en-US`: its
  title, texts and `images/` are Neiro's, so keep ours when they conflict. Its changelogs and the other languages stay Mihon's
  and are used nowhere.
- **Don't rewrite Mihon's lines when a separate one will do.** Neiro's package name and version are set in
  one block at the end of `app/build.gradle.kts`, derived from Mihon's untouched `versionCode` and
  `versionName` lines plus `neiro.properties`. Neiro's dependencies are in `gradle/neiro.versions.toml`,
  not Mihon's catalog.
- **Use Neiro's own copies of whole files Mihon also has.** Neiro's README, CONTRIBUTING and CODE_OF_CONDUCT are in `.github/`
  (GitHub shows them ahead of the root ones; `.github/assets/logo.png` is still the root README's), and Neiro's
  release workflow is `neiro-release.yml` (`neiro-announce.yml` then posts the release to Discord); Mihon's own
  workflows only run in Mihon's repository. `AGENTS.md` only works in the root, so Neiro's stands in place of Mihon's: it is in
  `scripts/keep-ours`, whose files stay ours when `sync-mihon.sh` or the drift workflow merges Mihon.
- **Backups stay Mihon's.** A Neiro backup has to restore in Mihon and a Mihon one in Neiro, so Mihon's backup
  fields are never removed, renumbered or retyped, and Neiro's own fields take numbers from 9000 up, clear of
  Mihon's future ones, a block of 100 per feature. In use: 9100 BackupManga.neiroPreview (read-only), 9200
  BackupManga.neiroKeptChapters, 9400 BackupManga.neiroUploadPicks, 9500 Backup.neiroReadingLog,
  9600 BackupManga.neiroFiles, 9700 BackupManga.neiroEdits,
  9300 BackupCategory.neiroParent (9302 neiroLock; 9301 was the category's picture, not to be used again). The one exception are the edits of a series
  as TachiyomiSY and Komikku write them, for backups to go both ways, with their numbers and types: 602 customStatus, 603
  customThumbnailUrl, 800 customTitle, 801 customArtist, 802 customAuthor, 804 customDescription, 805 customGenre, all in
  BackupManga. Should Mihon ever take one of these numbers, ours goes. Neiro's settings travel as ordinary preferences under
  `pref_neiro_*` keys.
  `scripts/check-backup-compat.sh` checks the models against the last Mihon commit merged (CI: **Backup
  compatibility**).
- **Neiro's tables go through `neiro.data.db`.** Declare each one in `NeiroTables` and use it through `NeiroDb`. No
  foreign keys at all: after a migration Mihon's driver runs
  `foreign_key_check` over the whole database and won't open it on any violation, and a migration that deletes series
  (with foreign keys off, so nothing cascades) leaves one. A column pointing at `manga`, `chapter` or `category` is a `Ref` instead,
  which `NeiroSchema` turns into a delete trigger on Mihon's table plus a sweep of rows pointing at nothing. That has to
  be exact, not eventual: Mihon reuses the highest id once it is deleted, so a row outliving its series would belong to
  the next one. The triggers are `TEMP`, made on the driver's one writer connection at every open and never stored in
  the file: a trigger in the file would be in place when Mihon's next migration runs, and one naming a column that
  migration drops (or anything missing) fails its `ALTER TABLE`, so the app couldn't open its database. Setup sweeps
  when writes may have happened without them (Mihon migrated, a setup failed, a table or one of its `Parent`s is new or
  renewed: a `Recreate` drops the parent without firing its children's delete triggers). Never drop or rename a
  declared table outside the helper (the triggers name it, so every delete of a series would fail until the next
  start); retire it through `NeiroTables.legacy`. A table's `Migrate` may rebuild it (create, copy, drop, rename):
  setup drops that table's triggers first. A Mihon migration renaming a column of `manga` or `chapter` that a ref uses
  leaves the tables naming it skipped (logged), so check the refs after each Mihon merge that renames columns
  (`neiro_series_setting` names `manga.source_id` and `remote_url`). A table that is a `Parent` of another is never
  written with `REPLACE` (`INSERT OR REPLACE`, `REPLACE INTO`, `UPDATE OR REPLACE`, `ON CONFLICT REPLACE`): the rows
  `REPLACE` deletes don't fire delete triggers while `recursive_triggers` is off, so its children's rows would stay.
  Upsert it (`ON CONFLICT ... DO UPDATE`). `NeiroDb` refuses such statements, and a table with a `MangaKey` ref (its
  move trigger is an `UPDATE OR REPLACE`) can't be a `Parent`. Each trigger also counts its table's changes in a `TEMP`
  table (`NeiroDb.generation`), so a store holding a copy reads it again only when a trigger changed it. Raw SQL on
  Mihon's own tables goes through `NeiroDb` too, with `mihonChanged` after writes so Mihon's queries refresh.
- **No source names.** Code, tests, strings and commits never name a source, a site or a series from one.
- **Format:** the section at the end of `.editorconfig` holds `neiro` packages to ktlint's rules that Mihon leaves off, all but `comment-wrapping`
  (it takes no `/* name = */` before a Java argument). Gradle keeps the file as it was read first: `./gradlew --stop` after a change to it.
  `git config blame.ignoreRevsFile .git-blame-ignore-revs` has blame skip the commit that formatted all of it; GitHub does so by itself.
- **Strict checks:** `./gradlew strict` holds every `neiro` package, not Mihon's files, to `strict/detekt.yml` (CI: **Strict checks**
  on main and pull requests; `neiro-release.yml` doesn't wait for it, so run it before a tag). What was there before is in `strict/baseline.txt`, one line for each hit. A run takes the lines of
  fixed hits out and never adds one; `neiro.trackers` can't have any. Swallowed cancellations and `!!` are only looked for in
  `neiro.trackers` and `neiro.sources`. A hit that is wrong gets a `@Suppress` with the reason. Don't
  delete the file to have it written anew, unless a merge or a new detekt version makes the old lines useless. detekt is
  built for one Kotlin version: when Mihon raises Kotlin, raise `detekt` in `gradle/neiro.versions.toml` too. `:strict` is a line in `settings.gradle.kts`.
- **Android lint:** `./gradlew neiroLint` fails on calls in Neiro's own code that older Androids don't have (`neiroLintChecks` at the end of
  `app/build.gradle.kts`). It runs over the whole app and takes minutes, so it is a step of its own in **Strict checks**.
- **Modules:** `:neiro:series` has the rules for a series' chapters and uploads, what counts and lists them and where the series stands, `:neiro:testing` what tests share
  (`neiro.db.TestDatabase`, JUnit's settings, the test JVM in `tests.gradle.kts`, which `app` applies too). Both are lines in
  `settings.gradle.kts` and in the dependencies of Neiro's block in `app/build.gradle.kts`. Packages are named as in `app`. A new one needs its folder in
  the `strict` task's list there; `scripts/check-boundaries` finds it by itself. `build.yml` uploads the test reports of all. No module for each feature.
- **Checks on a phone:** `:neiro:device` and the source it reads, `:neiro:device:source`, two lines in `settings.gradle.kts` and run by
  `scripts/check-device` (TESTING.md). They are in the `strict` task's list, which also compiles them on GitHub, but
  `scripts/check-boundaries` leaves them out: the checks can't name a class of the app, as the Android plugin leaves it out of what they compile with
  (`android.experimental.self-instrumenting`). The app loads a source's classes before its own, so the source's APK has no library in it, Kotlin's neither.
  - They go by the words on the screen, those of the last stable and the last Next too. When a button in `Filling.kt` or `Update.kt` gets
    another word, have them take both until no last version has the old one.
  - Once a released version keeps a new kind of data, it joins `library.tachibk` or the filling, and the list in `Update.kt`, for versions
    from then on. Else the check stays green and says nothing about it.
  - The backup in there is never made anew because it doesn't restore any more: every backup has to restore for good.
- **Boundaries:** `scripts/check-boundaries` takes a second and needs no Gradle, so run it before each commit (CI: **Strict checks**).
  It names the rule, the line and what to do instead.
  Today's faults are in `scripts/boundaries.txt`: a run takes out those that are gone and never adds one.
  A line there is a debt. One added by hand needs its reason after a `#` (`# moved`, for a file that did), and the review names it.
  What is right for good is in `scripts/boundaries-owners.txt`, by name and each with a reason that is true of it. No rule lets a whole
  package through. A run prints how many lines are open and how many have an owner: if the owners grow, talk about it.
  New is what the last commit doesn't have, or the one you name (`scripts/check-boundaries main`). One git doesn't know is an error.
  - `draws`: a file that doesn't draw (no Compose) imports none that does. A setting, word or helper both need gets its own file.
  - `looks`: the looks (`look`, `gestures`, `scroll`, `selection`, `ui`) use no feature.
  - `fetches`: what a class needs comes through its constructor, the time and what it asks of the app (as a function) too. No `Injekt`,
    `metroGraph`, `appGraph`, `.instance`, function called `...Graph()` or object that keeps what it fetched (`NotOnSource`). A page may use them to
    make its view model (`viewModel { }`), nowhere else. Mihon's own settings are read as Mihon does (`appGraph.uiPreferences`).
    Who is called from outside can't be handed anything, so it may have an owner's line: what it fetches, and the one file of Mihon's that
    calls it (`for App.kt`, or `for Android`, a worker). When that file doesn't name it any more, a run takes the line out. Called by ours only? Then it's a fault.
  - `tables`: SQL on a `neiro_` table stands in its store alone.
  - `files`, `folders`: who touches download files, and that a series' folder is named after its source's title.
    A door that is closed later is a line in `DOORS`.
- **Before you write: which part owns this?** Say it in the first line of your notes.
  - One question, one place. About to write `isX && !isY` about where a series may go, whose a file is or which source a chapter has? Ask
    the part that knows (`SeriesFiles` for files). If its answer is wrong, change it there.
  - One writer for each table, setting and file: its store.
  - Rules are plain functions in a module: facts in, answer out, without clock, network, database or `Context`. New ones for series,
    chapters and downloaded files start in `:neiro:series`, their tables in `:data`. What needs the app (hooks, backups, screens) is a thin file in `app`.
  - A screen draws one state made by its view model. A view model turns taps into calls and has no rules.
  - Test a rule in its module, as a table. If that needs `mockk` or a whole world, the rule is in the wrong place.
  - A review finding that takes more than three files with rules in them to fix means the boundary is wrong. Say so in the notes.
- **Keep hooks away from lines Mihon changes often.** Git reports a conflict when both sides edit
  neighbouring lines, so a hook goes next to a stable line, not next to a version number.

## Where Neiro touches Mihon

The changes inside Mihon's files, so a conflict is quick to place:

- **Words:** a series is a "series", never an entry, a title or a manga. Eight of Mihon's English strings on Neiro's
  screens say so (`action_open_random_manga`, `action_show_manga`, `downloaded_only_summary`, `possible_duplicates_summary`,
  `manga_interval_expected_update_null`, `also_set_chapter_settings_for_library`, `dialog_with_checkbox_reset`,
  `information_no_entries_found`), the value only: they mean what Mihon's translations say. Its other "entry" strings
  (settings, migration, statistics, backup, database) stay as they are, to merge without conflicts.
- **Background music:** hooks in `ReaderViewModel`, `ReaderActivity`, `WebtoonViewer`, `ChapterLoader`,
  `HttpPageLoader`, `DownloadPageLoader`, `Downloader`, `LocalSource`; Mihon's `Page.musicKey`, `SChapter.hasMusic` and
  `HttpSource.musicRequest`, plus Neiro's public `getMusicRequest` next to it (`source-api`), and the
  `ReaderPage.name` field, which `ArchivePageLoader`, `DirectoryPageLoader` and `DownloadPageLoader` fill in.
  `ReaderViewModel.onPageSelected` passes the page to the music only for pager modes or the
  high quality renderer (`if (ReadingMode.isPagerType(getMangaReadingMode()) || ...highQualityRenderer.get())`), since
  the long strip reports its top page from `WebtoonViewer.onScrolled` instead. Between chapters the music stops:
  `ReaderActivity.onTransitionSelected` (and `onMusicPageSelected`, the long strip's), called by the page trackers, `WebGpuViewer` and `WebGpuViewerContinuous`, as in
  Mihon's 1.7 branch (take its side when it merges). `ReaderActivity` draws
  `ReaderBgmOverlay` after `AppBars` and pauses/resumes the music in `onPause`/`onResume`. A downloaded or
  local chapter's pages carry the stored track in `ReaderPage.musicFile`, which `InsertPage` passes on. Downloads list
  their music in ComicInfo.xml in the format of our open Mihon pull request (`ComicInfo.Music`; its `core-metadata` code
  and `ComicInfoMusicTest` are taken as they are): when Mihon merges it, take its side there. `LocalSource` sets
  `hasMusic` from it. **Left out** of Mihon's ComicInfo change (63a691cc9), both halves: the file with the details of the
  entry in the series' folder (`Downloader.createComicInfoFile` writes the chapter's only), and a folder with nothing but that
  counting as empty (`DownloadManager.deleteChapters`, where ours asks `SeriesFiles`). They come with what reads it, in step 9b;
  `scripts/owned-areas.txt` shows it at each merge until then. `neiro.oldmusic` converts the downloads of Neiro up to 0.21.3.45 (`bgm.json`, `bgm_*`) to it
  once, composed by `MigrationHost`, without a hook of its own in Mihon's files. To be deleted in 2027 with `Need.OldMusic` and
  the `neiro_old_music_*` strings, and `File(app.filesDir, "neiro_old_music.json").delete()` added to `NeiroStartup`;
  `ChapterAudioSupport.isAudioFile` keeps the old names. The preferences are in
  `ReaderPreferences` and `DownloadPreferences`, the switch in `GeneralSettingsPage`; the `bgm_*`,
  `pref_bgm_*`, `action_bgm_*` and `extension_has_audio`
  strings in `i18n/src/commonMain/moko-resources/base/strings.xml`.
- **Music pane anchor:** one `.readerBgmBarAnchor()` on the top bar's modifier in `ReaderAppBars`, so the pane
  under it follows the bar's real position (`neiro.bgm.ReaderBgmBarAnchor`).
- **Extension music badge:** `Extension.hasAudio`, read in `ExtensionLoader` and from the store index's
  `Extension.audio` (field 601) in `NetworkExtensionStore`, drawn by `ExtensionIcon` through `neiro.ui.AudioBadgeBox`.
- **Identity:** the end of `app/build.gradle.kts`, the launcher icons and logo drawables, `app_name`,
  the `neiro://add-repo` deep link, the updater's repository (`AppUpdateChecker`), the About screen's privacy item
  and one `neiro.settings.AboutLinks()` item after it (website, Discord, GitHub; Mihon's link row is removed). Mihon asks
  for no donations here: the `ShowDonationCampaign()` call in `MainActivity` is out, and so are the Support row and its
  `onClickSupport` in `MoreScreen` and `MoreTab`.
- **Neiro's own update:** `neiro.app.SelfUpdate` installs it in a `PackageInstaller` session, with the release's profile
  (`neiro-profile-29.dm`, `-31.dm`) so Android compiles it, and its receiver in `AndroidManifest.xml` hears the result and offers to open
  the app again. One tap: Android 12 and newer ask nothing. `NewUpdateScreenModel`: `apkFile`, one line at the end of `downloadApk`,
  `installUpdate` and its call after the download; `NewUpdateScreen`: `isInstalling`, and "Update" on the button. No ABI in a release file's name
  that isn't an APK: `ReleaseServiceImpl.getDownloadLink` of every version out there goes by it.
- **Launcher icon and splash, as picked:** a mark, the look's until one is picked, and a color: `neiro.app.LauncherIcon`, `IconMark`,
  `IconColor`; the sheet is `IconPicker`. In `AndroidManifest.xml` `MainActivity` has no `LAUNCHER` filter and no shortcuts of its own:
  an `activity-alias` per icon in `app/src/icons/AndroidManifest.xml` (`neiro.icon.<Mark><Color>`, added in `app/build.gradle.kts`) carries
  both, one of them enabled, so bring over what Mihon changes in either. `LauncherIconSwitch` enables the picked one when the app goes to
  the background and gives Android 12+ its splash theme. Android drops the recents cards opened through an alias it disables, so only the
  manifest's own (Line, teal) is ever disabled; the others go back to default. The alias and `Theme.Neiro.SplashScreen.*` names are kept by
  launchers and by Android: once released, never rename or drop one. Android 11 and older draw the manifest's theme, Line's teal still, for
  every icon.
  Mihon's notifiers and `LogoHeader` take `neiro.app.neiroMark` where they had `ic_mihon`, `LogoHeader` with `neiro.app.neiroInk()` for its tint.
  One `neiro.app.NeiroSplash.letBrushFinish` call, around the argument of Mihon's `setSplashScreenExitAnimation` in
  `MainActivity`, holds the first frame on Android 12+ until the brush is done, and the system then fades the splash out itself.
  With Line's icon, opened from the launcher and with animations on, `neiro.app.LineRun` takes the exit over instead: the logo's
  line runs out to both edges as the page comes. Android 11 and older run it from the still logo; there the call gives Mihon's
  function null, as a second exit listener of androidx's would leave a splash view up for good. While it holds the frame it asks the content for its layout, so
  what loads meanwhile is composed by then. `SPLASH_MIN_DURATION` is 0 ms (Mihon's 500), for Android 11 and older. `Theme.Neiro.SplashScreen` (`values/neiro_splash.xml`) is based on Mihon's
  `Theme.Tachiyomi.SplashScreen` (`themes.xml`): diff the two after each Mihon merge, and check the hook is still
  inside Mihon's call. `LineRun` has the end of the logo's line and the pen's width as numbers: change them with the logo.
  The entries, drawings, colors and themes (`ic_launcher*`, `ic_mihon`, `neiro_mark_*`, `neiro_splash_<mark>`, `neiro_splash_still`,
  `neiro_splash_themes.xml`, `values*/neiro_icon.xml`, `app/src/icons`) are generated outside the repo: `python3 src/app.py <this checkout>`
  in the brand folder (`work/neiro-brand` in the maintainer's workspace). To change, add or drop a color, edit `src/colors.py` there, run
  it, and do the same in `IconColor` and its `neiro_icon_<color>` string. A launch drawing has its ink from the theme's
  `neiroSplashInk`, so load it with `LauncherIcon.splash`. Test builds have a slate tile for teal (`src/debug/res`).
  `LogoHeader`'s icon gets `.then(neiro.app.splashEgg)`: five quick taps on the logo play the splash full screen.
- **Privacy:** telemetry is hard-wired off in `gradle/build-logic/.../BuildConfig.kt`, analytics and
  crash reporting default to off, a fixed name replaces the random package in `WebViewUtil`, and the
  update check time is stored (`BasePreferences.lastAppUpdateCheck`).
- **Database:** one `neiro.data.db.NeiroSchema.onOpen(this)` line in `DatabaseBindings.providesSqlDriver`'s `onOpen`,
  before Mihon's `isMigrating` line, so Mihon's migration screen stays up while Neiro's setup runs after a Mihon
  migration. The driver calls `onOpen` on every open, after Mihon's create or migrations and their `foreign_key_check`
  and before the first statement, on the connection every later write uses, so Neiro's tables and `TEMP` triggers are in
  place before anything deletes a series. It never throws: a failed setup is logged, the database opens as Mihon's, and
  `NeiroDb` tries once more on first use. After each Mihon merge, check the line is still in the driver's `onOpen` (the
  `DatabaseBindingsTest` tests open the database through that binding, from Mihon's schemas 22 and 23 too). The compiler
  doesn't check raw SQL (`NeiroDb.query`): when Mihon retypes a column, look for its name in `neiro`, as
  `state_chapter_next_update` in `HomeData`, an epoch day.
- **Startup:** `neiro.app.NeiroStartup`, called from `App`: `clearStalePageLists`, `onCreate`, and
  `toMihonVersionCode` round both version codes given to the `Migrator`. Neiro's are Mihon's times 100, so without it
  Mihon's migrations run wrong, and the build doesn't notice.
- **Related titles:** no hook but `PreviewSourceHooks` (preview API, below): `neiro.related` is reached from
  `neiro.story`'s menu and page. The extension's API is read by reflection (`RelatedTitlesSupport`), so source-api stays
  Mihon's. The sheet's grid uses Mihon's
  `MangaComfortableGridItem`/`MangaCompactGridItem` and `InLibraryBadge`. When it asks a source is in the privacy policy.
  Strings `action_related_titles`, `related_titles_*`.
- **Tests:** one property in Mihon's `configureTest` (build-logic's `Project.kt`) makes JUnit's discovery warnings fail the
  build, as for a `@Test` function that returns a value, which JUnit otherwise leaves out.
- **Suggestions** (`neiro.discover`): no hook of their own. `KeptRow` has the day's row for a start, by the same gates as
  `Discovery`: one added there goes there too. `neiroHome` and `Restore` start `DiscoverFill`,
  `PreviewSourceHooks.onUpdate` tells `DiscoverFetch` of each update. What they send is in the privacy policy.
- **Covers after a restore:** `neiro.covers.LibraryCoversWorker` (its work is `CoverLoading`) stores the library's missing covers through Mihon's
  `MangaCoverFetcher`, on the connections the automatic library update may use. Two hooks, one line each:
  `LibraryCovers.onRestored` last in `BackupRestorer.restore`'s `libraryEntries` block, and `LibraryCovers.onSources` after
  `sourcesMapFlow` is set in `AndroidSourceManager`, for covers that need a source installed later. The first also starts `LinkedCoversWorker`, for the covers
  the user gave (Edited details, below), the second only when one of those is on his own server and that source has its login;
  `NeiroStartup` does too when any is missing. What it sends is in the
  privacy policy.
- **Covers fade in** only when they were downloaded just now: `App`'s image loader has
  `transitionFactory(neiro.covers.DownloadedFade(...))` in place of `crossfade(...)`, and `MangaCoverFetcher.fileLoader` a
  `dataSource` parameter, `NETWORK` for a library cover it has just stored.
- **Covers from a `file://` url** are read from its decoded path (`Type.File` in `MangaCoverFetcher.fetch`, one line), as the
  local source writes spaces as `%20`.
- **Chapter uploads:** one upload per chapter by default (`neiro.uploads`).
  `neiro.uploads.SeriesListFilter` makes the settings a list goes by, of what the series and the app are set to and its kept
  rows; nothing else reads those to say what a series shows. Classes of ours get it, `ShownUploads` or `ChapterListCounts`
  through their constructor, Mihon's files through one static door, `neiro.uploads.SeriesLists` (`filter`, `shown`, `counts`).
  `SeriesLists.filter.listed` runs first in each `applyFilters` of `ChapterFilter.kt` (one line each; the
  `List<Chapter>` one moves Mihon's `filter` call to the next line) and `forReader` in `ReaderViewModel.loadChapterList` ahead of
  Mihon's skip filters (keeps the opened chapter). In `MangaViewModel`, `State.Success.listed` holds the list's choice:
  its private `applyFilters` starts with it and gives each `ChapterList.Item` its `others`, and `allChapters` leaves out
  what it hides. **Left out on purpose:** Mihon's 7542439ae, which puts `ChapterFilter.kt`'s `applyFilters` there instead. With it a
  row has no `others`, and the list goes by the stored settings and not by those in the page's state
  (test: `LockedFilterPreferencesTest`).
  What handles chapters outside the list asks `SeriesLists.shown` (`ShownUploads`), one call each: `SyncChaptersWithSource`'s
  returned new chapters (notifications, automatic downloads), `SetReadStatus.await` (unread goes for every upload),
  `HistoryViewModel`'s two next chapters, `UpdatesViewModel`'s feed and
  `ReaderViewModel`'s download ahead. `MangaBackupCreator` and `MangaRestorer` call `UploadPickBackup`.
- **Downloading the next chapters** goes from where the series stands: `neiro.downloads.SeriesDownloads`, a
  constructor parameter of `LibraryViewModel` (its download action takes the chapters from `unread`) and of
  `MangaViewModel` (`runDownloadAction` starts with `startNext` and returns when that took the action).
- **Switching uploads in the reader:** `neiro.uploads.ReaderUploads`. `ReaderTopBar` starts its actions with
  `ReaderGroupButton`; `ReaderError` and `ReaderTransitionPage`'s error end with `OtherUploadsButton`; `ReaderActivity`
  draws `ReaderUploadsHost` (the list), makes a new viewer in `setChapters` for `ReaderViewModel.openedChapter` (the old
  one would keep its page), hides its `ChapterLoading` once `hasFailedToOpen()`, and `setInitialChapterError` first
  asks `ReaderUploads.offers`. `ReaderViewModel.openChapter`
  loads the other upload before it lets go of the open one, and keeps the page it opened on in `openedOn` for Home.
- **The reader's chapter list:** `neiro.reader.titleTouch` in place of `ReaderAppBars`' `clickable` round the title:
  holding it opens `ReaderViewModel.chapters`, what next and previous go through, and `openChapter` opens the one picked.
- **Reading time of each chapter:** `ReaderViewModel.loadAdjacent` starts with `updateHistory()` and `restartReadTimer()`,
  as Mihon's `loadNewChapter` does, so the next and previous buttons don't give one chapter the time of another.
- **Reading log:** every sitting with a chapter, for a year in review to come, in `NeiroTables.ReadSitting` and
  `ReadSeries` (no refs: they outlive Mihon's rows) through `neiro.readinglog.ReadingLog`, whose KDoc has the rules.
  `ReaderViewModel` gains a `readingLog` parameter and `neiroSittings` (`SittingRecorder`), told each page in
  `updateChapterProgress` after its incognito check (`shown`) and each time in `updateHistory` before `upsertHistory`
  (`read`). `HistoryRepositoryImpl`'s `resetHistory`, `resetHistoryByMangaId` and `deleteAllHistory` start with its
  deletes: a new way to remove history in Mihon needs one too. `ClearDatabaseViewModel.removeMangaBySourceId` calls
  `removeOutsideLibrary` when read entries go as well. A migration that replaces has it
  `merge` (`neiro.migration.TakesAlong`); `MigratorStore.move` is wrapped in `moving`. Backups: `Backup.neiroReadingLog`
  (9500, with the library and History options), written by `BackupCreator` and restored by `BackupRestorer.restoreReadingLog`.
- **Blocked groups and counts:**
  `SyncChaptersWithSource` calls `neiro.uploads.ChapterUploadsSeeder.seed` once the chapter numbers are recognised,
  which adds blocked groups to Mihon's per-title excluded scanlators
  the first time a title lists them. `MangaViewModel`'s `scanlatorFilterActive` is a lazy, warmed in `state`'s `onEach`.
  The library's counts go through `SeriesLists.counts` (`ChapterListCounts`)
  (around `getLibraryManga.subscribe()` in `LibraryViewModel` and `getLibraryManga.await()` in `LibraryUpdateWorker`),
  so the unread badge counts chapters as the series screen lists them.
  Downloads in `neiro.migration` are named by `DownloadProvider` from `Chapter.scanlator`, as the `Downloader` does.
  Also the `neiro_uploads_*` strings.
- **Edited details:** what the user changed of a series' details is one row of `neiro_series_edit`
  (`NeiroTables.SeriesEdit`), by the series' id, beside Mihon's columns, which keep what the source says and go on being
  updated (`neiro.details`: `SeriesEdits` is what is stored and computes what shows, `SeriesEditStore` reads and writes it).
  Mihon's repositories put the edits on what they hand out, for series in the library only, so everything in the app shows, searches,
  sorts and filters by them without a hook of its own. `Manga.given` has the source's values of a series that has edits
  (null for others): `Manga.sourceTitle` and `Manga.asGiven()`.
  **Whatever goes to a source, into Mihon's columns, into a backup's own fields or names a download folder takes the source's values.**
  - Put on: every read in `MangaRepositoryImpl` (`seriesEdits.shown`; `getUpcomingManga` picks by status afterwards), `HistoryRepositoryImpl` and
    `UpdatesRepositoryImpl` (`seriesEdits.titled`; the rows gain `sourceTitle`). `history` in `historyView.sq` and `getDuplicateLibraryManga` in `manga.sq`
    gain `:editedIds`, the series with an edited title that fits. Neiro's own SQL on these columns asks the store itself.
  - Taken off: `Manga.toSManga()`, `insertNetworkManga`, `RestoreRepositoryImpl.restore`, `MangaBackupCreator`, and the `manga` that `UpdateMangaFromRemote` hands to
    `SyncChaptersWithSource`: `mangaRepository.asGiven(manga)`, under the title the update has just stored, as the folder is renamed by then.
    `DownloadManager.downloadChapters` queues the series as the database has it for the same reason (`getManga.await(manga.id) ?: manga`): the library
    update hands on the one from before.
  - Folders: `sourceTitle` for `title` (`mangaTitle` in `UpdatesViewModel`) in `DownloadCache`, `DownloadProvider`, `DownloadManager`, `Downloader`,
    `DownloadPendingDeleter.toEntry`, `ReaderViewModel` (three), `TransitionDownloadState`, `ChapterFilter`, `ChapterFilterDownloaded` and `SyncChaptersWithSource`. After a merge `scripts/check-boundaries` names those that are missing.
    A copy of a series under another title of its source's is `manga.asGiven().copy(title = ...)`: with its edits on, `sourceTitle` stays the old one.
  - Backups: `BackupManga.neiroEdits` (proto 9700) through `neiro.details.SeriesEditBackup`, one line each at the end of
    `MangaBackupCreator.backupMangas` and `MangaRestorer.restore`; both get it in their constructors. `SyEdits` also fills
    TachiyomiSY's and Komikku's fields (Backups, above) and reads them when 9700 isn't there.
  - The editor: `EditDetailsSheet` on `EditDetailsViewModel`; `EditSession` has the steps, `EditWriter` stores what is typed once it pauses, is left or the
    app is, and only the fields that changed, so two editors of one series keep each other's. Hooks: `rememberDetailsEditor()` in `ui/manga/MangaScreen.kt` and `LibraryTab`, `onEditDetailsClicked` in `presentation/manga/MangaScreen.kt`
    and `LibraryBottomActionMenu`.
  - Load details: `DetailsAsker` says whom to ask and asks, `EditLoading` runs that for the series shown and drops it with the series or the sheet,
    `takes` (`TakeDetails.kt`) is what a filling or Take all puts into the edits. Its search is `MatchResults`, the lower part of `MatchContent`.
    A banner from Komga or Suwayomi is only ever kept as a file: its address may hold that of a home server, or a key.
  - Every picture that has to load goes through `LatePictures`, a tracker's or the user's own. `EditSession.wanting` decides whether it still counts once
    it is there; after Done it is stored if the series has the same cover as then.
  - Pictures (`SeriesPictures`): a cover is Mihon's custom cover, and the edits have the link it is from (`SeriesEdits.cover`),
    unless that is a file or an address with a login, key or signature in it (`isLinkToKeep`). A link and no custom cover is one
    still to load: `LinkedCovers` does after a restore, and keeps in `GoneCovers` where there is none any more. So whatever changes the custom cover goes through
    `seriesPictures.replace`: three times in `MangaCoverViewModel`, once in `ReaderViewModel.setAsCover`. A banner from a file lies in `banners/custom` of the app's external files and is the edit's
    value as a `file:` address, which a backup leaves out; `NeiroStartup` deletes those no edit names. One given by its link is
    that address, looked at once to see that it loads. What an edit names may be out of anyone's backup, so covers and banners load by it through
    `OkHttpClient.asStranger()`: no cookies, no WebView for a check, nothing in the user's own network. A banner loads as it did there: one line in `MangaCoverFetcher.ChapterThumbnailFactory`
    (`Banner.callFactory`) gives a picture of no source its own host as the Referer.
- **Series settings:** a series' own Neiro settings are rows of `neiro_series_setting`
  (`NeiroTables.SeriesSetting`), keyed by Mihon's
  `(source_id, remote_url)`, so they go with the series (Clear database included), follow a source migrator's move, and
  stay behind on a Mihon migration to another entry (`neiro.series.SeriesSettings`). Backups carry them as one app
  preference, `pref_neiro_series_settings`: one line in
  `BackupCreator.backupAppPreferences` (`.let(neiro.series.SeriesSettingsBackup::withSettings)`), so it follows the App
  settings option, and Mihon restores it and writes it into its own backups like any preference. Restore needs no hook:
  `SeriesSettings` imports that preference whenever it appears.
- **Whose a downloaded file is:** the table `neiro_download` (`NeiroTables.Download`) says which file of a download folder is which
  chapter, by source, series and chapter url; what exists is still for the storage and `DownloadCache` to say. The rules and the
  store are `neiro.downloads.DownloadIndex` in `:neiro:series`, what fills it `neiro.downloads.ChapterFiles`. Each entry says how it is
  known (`Known`): by the name, said by the app or the user, left unclear by the user, or fitting nobody. The last goes by Mihon's names, as
  does a file without an entry. One that fits several chapters is unclear: shown for none, and deleted when picked itself, or with all
  of its series when it can only be that one's. Its entry has the series it may be of (`may_be`), wherever their folders are by now;
  one from an older version gets all of its folder at the first start, and one from a backup only ever adds some. It can be asked about
  (`DownloadsExplorer`: `choices`, `give`, `leave`, `askAgain`; `ExplorerModel.unclear` lists them, `UnclearSheet` asks about them from Manage downloads).
  What is done with all of a series takes from a folder it shares only what is known to be its (`FolderFiles.isSurely`). Files keep Mihon's
  names and places; a download whose name another chapter has too gets the one with the hash, which Mihon also reads. What
  writes, renames or moves a file enters it before and takes the old entry out after. Nothing takes entries out because a file is missing.
  Files are always asked for by series and chapter, never by a chapter url alone; Mihon's `isChapterDownloaded` with five arguments has only a
  title, and is used for display.
  Backups carry those that say something else than the names (`BackupManga.neiroFiles`, proto 9600). Touch points:
  - `DownloadProvider`: the constructor's `neiroIndex`; `findChapterDir` tries `neiro.downloads.namesOf(...)` instead of
    `getValidChapterDirNames(...)`. It and `DownloadManager.isChapterDownloadedOnDisk` take the `Manga`, not its title,
    and so do their callers (`ReaderViewModel`, `ChapterLoader`, `DownloadPageLoader`, `TransitionDownloadState`, `ReaderChromePages`).
  - `DownloadCache`: the init loads the index first (one line). `MangaDirectory` gains `neiroKey` (last field), set by `folderKey(...)`
    wherever one is made. Every `getValidChapterDirNames(...)` is `provider.filesOf(...)`, and the two counts of a series
    `provider.neiroIndex.count(...)`. `getDownloadedChapterIds` also takes the series' url.
    `RootDirectory` gains `names` (last field) for `rootNames`, by which `ChapterFiles.isListed` tells a downloads folder the user
    emptied from one that only reads as empty; `invalidateCache` can leave the index on disk (`deleteDiskCache`).
  - `SettingsAdvancedScreen`: "Reindex downloads" calls `ChapterFiles.reindex()`, which also takes an empty folder for one.
  - `Downloader`: `chapterFiles`; `queueChapters` asks `chapterFiles.stored(...)` what is downloaded, `downloadChapter` takes the folder's
    name from `chapterFiles.expect(download)`.
  - `DownloadManager`: `renameChapter` is `seriesFiles.rename(...)` in the series' folder lock, `renameManga` passes the manga to
    `DownloadFolders.renamingSeries`. `UpdateMangaFromRemote` calls `DownloadFolders.beforeRenaming` before it saves a new title, as
    after that the rows can't tell whose the files in the folder of the new title were.
- **Downloads the source dropped, and migrated ones:** a downloaded chapter the source no longer lists keeps its row,
  marked "Not on source", and a migration brings the downloads that aren't exactly one of the new series' chapters as
  such rows, marked "From <old source>" (`neiro.downloads`; the rules are in the KDoc of `NotOnSource.refresh`,
  `KeptFiles`, `KeptChapters`, `MigratedRows` and `ChapterIdentity`). The records are rows of `neiro_kept_chapter`
  (`NeiroTables.KeptChapter`), keyed by Mihon's `(source_id, remote_url)` and the chapter URL. Backups carry them per
  series in `BackupManga.neiroKeptChapters` (proto 9200, only with the
  chapters option): `MangaBackupCreator.backupMangas`' result gains
  `.also { if (options.chapters) neiro.downloads.KeptChapterBackup.fill(mangas, it) }`, and `MangaRestorer.restore`
  gains `val neiroKept = neiro.downloads.KeptChapterBackup.restoring(backupMangas)` after its `LegacyPreviewBackup`
  line (before Mihon's restore: the chapter URLs each series has now) and `neiroKept.restore()` at its end (after
  the series and their chapters). Touch points:
  - `SyncChaptersWithSource`: `val neiroKept = neiro.downloads.NotOnSource.refresh(...)` right after the chapter
    numbers are recognised (before the uploads seeder, the loop and any database write); the `removedChapters` line is
    followed by `.let { neiroKept.removed(it, updatedChapters) }`; the `updateFromRemote` call is
    `neiroKept.writing(chapterRepository).updateFromRemote(` (the records in its transaction) and takes
    `removedIds = removedChapters.deletedIds`.
  - `DownloadCache`: `chapterDirNames`, `folders`, `rootListed`, `awaitRead` and `awaitIndex`, added
    before `getTotalDownloadCount`'s KDoc; `RootDirectory` gains
    `listed` (last field) and `kept`. The renewal job lists the root, each source and each series with
    `neiro.downloads.listed()`, not `listFiles()`: a folder that couldn't be listed keeps what the index `before` had of
    it, and `listed` is false when the root couldn't be, or the index before didn't have it;
    the renewal job calls `NotOnSource.onIndexRebuilt(this@DownloadCache, scope, ::notifyChanges)` after `_isInitializing.emit(false)`. The
    init's disk-cache load sets `lastRenew` only `if (diskCache.listed)`, so an index read with `listed = false` (older,
    or built while the folder was missing) is rebuilt on first use.
  - `DownloadManager`: `downloadFromChapterId` skips a kept chapter (one line); `deleteChapters` follows
    `getChaptersToDelete` with `.let { NotOnSource.withMarked(...) }`; `moveQueued` is ours (called by
    `LibraryMerger`, so the queue follows a series a source migrator moved); `deletePendingChapters` passes
    `NotOnSource.withoutMarked(...)`.
  - `DownloadManager` takes `neiro.downloads.SeriesFiles`, which has the rest of `deleteChapters` (`delete`) and
    all of `deleteManga` (`deleteAll`, no `removeQueued`): what Mihon changes in those two goes there. The explorer's delete
    goes through it too, so queue, records, files, index and rows have one order. Neiro's own code asks it whether a
    chapter is downloaded, never `DownloadCache` or `DownloadProvider` by name.
  - `NotOnSource.withoutMarked` also in `Downloader.queueChapters` (after the downloaded filter),
    `DeleteDownload.awaitAll` and `NotificationReceiver.markAsRead` (the `deleteChapters` argument, not reached now).
  - `ChapterLoader.getPageLoader`: a first `when` branch, a kept chapter reads through `NotOnSource.pageLoader`.
  - `ChapterSort`: the source branch's two lines call `compareSourceOrder` (end of the file), which breaks
    source-order ties by chapter number, then fetch date.
  - **Numbers:** Mihon's `Chapter.volume` and `number` are `MangaOrdinal`, where 1.10 comes after 1.9 and 19a isn't 19.1. Ours
    reckon with a plain number, by the extensions of `neiro.chapters.ChapterNumbers` (`chapterNumber`, `isRecognizedNumber`):
    1.10 is 1.1 there and 19a is 19.1, as before. Neiro's tables and backup fields keep them as text. Mihon's `Chapter.isDuplicateOf` (a refresh
    hands read marks, bookmarks and dates on by it) isn't `ChapterIdentity.same`, which moves downloads and stays ours: that
    also wants the same groups, language and name, and a volume on one side only is another chapter there, for Mihon the same one.
  - `MangaViewModel`: `runChapterDownloadActions`' delete goes through `NotOnSource.asks`, which reads the records away from
    the main thread and then asks or deletes (Mihon's own delete stays for a page without a series);
    `toggleFavorite`'s snackbar message is `NotOnSource.deleteDownloadsMessage`. `UpdatesViewModel.downloadChapters`:
    `NotOnSource.asks` (one line).
  - `ui/manga/MangaScreen`, `UpdatesTab`, `LibraryTab` draw `neiro.downloads.DeleteChaptersDialog`,
    `UpdatesDeleteConfirmationDialog` and `DeleteLibraryMangaDialog` (same arguments plus `manga`/`chapters`,
    `items`, `manga`; Mihon's imports go).
  - `presentation/manga/MangaScreen.kt`: both layouts read `val notOnSource = story.kept`
    next to `thumbnailsShown` and pass it to `SharedMangaBottomActionMenu` (Download hides and Delete shows for kept
    rows) and `sharedChapterItems` (the row's `downloadIndicatorEnabled` adds
    `&& neiro.downloads.downloadIndicatorEnabled(...)`).
  - Strings `neiro_not_on_source*`, `neiro_kept_from`; plurals `neiro_not_on_source_*` and `neiro_downloads_hidden`.
- **Chapter thumbnails:** a setting for every title, library or not, with a title's own choice
  (`neiro.thumbnails.ChapterThumbnailPreferences`). Nothing Neiro shows goes by Mihon's `Manga.CHAPTER_THUMBNAIL_MASK` or
  `LibraryPreferences.displayChapterThumbnail`, though Mihon's code still sets them. Hooks: `presentation/manga/MangaScreen.kt`'s
  Small and Large impls read `val thumbnailsShown = neiro.thumbnails.rememberChapterThumbnailsShown(state.manga)` once
  and pass it to `sharedChapterItems` (a `thumbnailsShown` parameter), whose chapter row passes `thumbnail =
  neiro.thumbnails.chapterThumbnail(manga, item.chapter, thumbnailsShown)` (one line for Mihon's block, its
  `ChapterThumbnailImage` and `asMangaCover` imports go).
  Mihon's `chapterThumbnailRatio` still sizes the image.
- **Set as default and Reset** of the chapter settings cover Neiro's own too (thumbnails, chapter languages, chapter
  order, the Locked filter): `MangaViewModel.setCurrentSettingsAsDefault` first calls `neiro.series.setChapterSettingsAsDefault` (ahead of Mihon's
  own defaults, whose old sort the chapter order needs) and
  `resetToDefaultSettings` calls `neiro.series.resetChapterSettings`.
- **Chapter languages:** each title's chapter rows name their language as Name, Code or Hidden, and the title can hide
  languages' chapters (`neiro.preview.ChapterLanguagePreferences`: series settings `chapter_language_display` and
  `chapter_languages_hidden`, the display's default `pref_neiro_chapter_language_display`, set only by "Set as default",
  which works as for thumbnails through the shared `neiro.series.setChoiceAsDefault`). The chapter sheet (below) sets
  both, the line over the groups the hidden ones too (`neiro.story.LanguageLine`: a menu of `ChoiceMenu`, which the order's
  word opens as well, and "Several…" for the sheet's section). Hidden languages are no filter: `MangaViewModel`'s
  `filterActive` stays Mihon's, the filtered line doesn't count them and its Clear leaves them; Reset shows them again.
  They are hidden inside `neiro.uploads.ChapterListFilter` (before One per
  chapter), so it holds wherever that does, library counts included. The `neiro_chapter_language` and
  `neiro_languages_*` strings.
- **Chapter sheet:** the series page's chapter settings are one bottom sheet, `neiro.chapters.ChapterSheet`, in
  place of Mihon's tabbed `ChapterSettingsDialog` (unused; only the line below differs from Mihon):
  Groups, Show chips (Mihon's three filters and Locked), Languages, Sort, Display, and a footer with Reset and "Use for all
  series". Its Groups row opens the same sheet with only the Groups section (One per chapter, the group list with
  visibility and drag order), which replaces Mihon's `ScanlatorFilterDialog`. Changes apply at once. Each section is its
  own composable over `ChapterSheetState` and `ChapterSheetActions`; `ChapterSheet` takes the sections to show. Hooks:
  `ui/manga/MangaScreen` draws from `rememberChapterWork(state)` alone (all that takes longer the more chapters there
  are, worked out off the main thread; `StoryWaits()` in place of `LoadingScreen` until the first is there; `successState` is its
  `state`, only the dialog comes from Mihon's) and makes the sheet's model once (`rememberChapterSheetModel(viewModel, chapterWork)`, which sets
  through `MangaViewModel`'s setters) for the page (presentation's `MangaScreen` takes it as one parameter, `chapterSheet`)
  and for its `Dialog.SettingsSheet` branch. `MangaViewModel`'s
  `mangaAndChapters` combines
  `neiro.uploads.SeriesLists.filter.settings(mangaId)` too (one flow, one lambda parameter) and carries the snapshot as
  `listFilter`, a field of `MangaAndChapters` and `State.Success` (two lines each); `processedChapters`
  goes by it, so a change to the title's languages, uploads mode
  or group order makes a new, unequal state (its `ChapterSettingsDialog` import goes; Mihon's
  `showScanlatorsDialog` and its `ScanlatorFilterDialog` stay as they are, never opened); `ChapterSettingsDialog`'s
  `SetAsDefaultDialog` is `internal` instead of `private`, for the footer. The `neiro_chapters_*`, `neiro_show_only`
  and `neiro_done` strings.
- **Anime-Planet tracker:** `neiro.track.AnimePlanet` (id 1001, clear of Mihon's numbering) is one more constructor
  parameter and list item after Hikka's in `TrackerManager`, and one `TrackerPreference` after Hikka's in
  `SettingsTrackingScreen`, whose login starts `neiro.track.AnimePlanetLoginActivity` (the site's login page in Mihon's
  `WebViewScreenContent`; declared in `AndroidManifest.xml` after `WebViewActivity`, with the same `configChanges`). Also
  `brand_animeplanet` and the `neiro_animeplanet_*` strings.
  A Cloudflare check that the app can't pass throws `CheckNeeded` and leaves the login: only a page of the site with an
  empty `TOKEN` logs out. Mihon's `trackAuthExpired` keeps that there is one; the app then asks again every 15 minutes at most.
  Chapters wait in Mihon's `DelayedTrackingStore`. Once the check is gone, passed in the dialog (below) or on the site's page or by itself,
  `AnimePlanet.sendWaiting` has them, automatic tracking and an open library scan go on, once. `GetTracks.awaitOne` lets a
  cancellation through, else a worker that is replaced drops them. What the user does himself doesn't wait the 15 minutes as long as he can be shown the check. A change of his that failed for it is told by `tellOfCheck` alone: hook in
  `BaseTracker.updateRemote`, `if (neiro.track.isToldOfCheck(this, e)) return`, before its toast. Hooks: the user's name in
  `TrackingPreferenceWidget` is `neiro.track.checkWords(tracker) ?: ...`, and Mihon's `TrackingLogoutDialog` in
  `SettingsTrackingScreen` begins with `if (neiro.track.checkDialog(...)) return`, which offers the site's page beside logging out.
  `WebViewScreenContent` hands out a loaded page (`onHtml`): `SignInCheck` says when Cloudflare lets that in and not the app.
- **Cloudflare check in a dialog:** Mihon's open pull request `mihonapp/mihon#4351` by AwkwardPeak7, picked in two commits
  under his name. **Once Mihon has merged it, take Mihon's version of all he touched** (`CloudflareInterceptor`,
  `CloudflareChallengeQueue`, `CloudflareChallengeDialog`, the switch in `SettingsAdvancedScreen`, the `cloudflare_challenge_*`
  strings) and put back only ours, which is:
  - `neiro.network.checkDialog()`, the first line of `CloudflareChallengeDialog`: always true, so his dialog after it is
    unused. Shows nothing while the app is locked or not in front; the queue then refuses. It leaves out what a page
    shows itself (`SiteChecks.pages`), and has only one message at the foot with Verify (`CheckMessage`) for the background and for
    what a page has no place for, whichever sites they are. It stays 5 s after a check that only ended with what needed it
    (`HeldChecks`): `isSettled` in the queue has the others, and `verifying` the sites Verify goes through.
  - `neiro.network.SiteChecks`, the view model of the dialog and of each page with checks: of all that is drawn, it alone
    knows the queue.
  - Pages that show a check themselves, by the host of their source (`pageChecks`): `SourceLoading` in place of the
    `LoadingScreen` in `BrowseSourceContent`, `ReaderCheck` after `ChapterLoading` in `ReaderActivity`, and
    `searchChecks` in `GlobalSearchContent` and `BrowseSearchContent`, whose loading rows go through its `Row`. For the
    first, `EmptyScreen` takes a `content`, which each look's `empty` draws; with one it has no face (`if (content == null)`) and
    TalkBack says its words (`saidOver`). `GlobalSearchContent` takes all sources `searched`,
    as "Has results" leaves the loading ones out of its `items`. On a tab out of sight they have the message instead.
  - `ReaderActivity`'s `keyScope` is `neiro.reader.rememberViewerScope(keyViewer)`, not Mihon's `key`: with one beside the page, Compose
    (1.13.1) crashes now and then on the message after the page, as the reader opens (`ReaderOpensFlow`).
  - `neiro.network.AsksUser`: only what the user is waiting for may ask, and nothing of the same action asks again after a
    check that wasn't passed. Unmarked requests (scans, trackers in the background) fail as before.
    `AsksUser.inBackground` marks `LibraryUpdateWorker` and `MangaCoverFetcher.executeNetworkRequest`, and
    `AsksUser.background` the whole job of `Downloader.launchDownloadJob`: they ask by the line only, and a site turned down there rests for 15 minutes, for 3 if he didn't answer. For a cover only
    making the call is marked, as what `inBackground` returns is lost when it is canceled. `followAsker()` in
    `NetworkHelper` ties it to the calls; `canAsk` and `turnDown` in the queue go by it. Marked: `SourcePagingSource`,
    `SearchViewModel`, `DeepLinkViewModel`, `MangaViewModel` (the refresh), `TrackInfoDialog` (each launch),
    `neiro.track.SeriesTracking`, and the reader: each `ReaderChapter` has its own `asker`, which `ChapterLoader` and
    `HttpPageLoader` load it for. It asks nothing while the chapter is only loaded ahead: `seen()` with its first page
    (`ReaderViewModel.onPageSelected`) or on the transition to it (`ReaderActivity.onTransitionSelected`), `again()` when it
    is opened or on Retry (`ReaderActivity.retryChapter`, called by both `TransitionHolder`s, and `HttpPageLoader.retryPage`).
  - A page that is left asks nothing more until he is back (`AskingPage`): `neiroAsking` in `SearchViewModel`, with an
    `asker()` for each source, and in `BrowseSourceViewModel`, in the scope of its `cachedIn`. `AskingHere` in the screens of
    both, and in those of the migration's search, says whether he is there.
  - `CloudflareInterceptor`: `CheckLock` in place of its `ReentrantReadWriteLock` (time limits stand still for those that wait,
    canceled ones go, and a cover's check goes on for the other covers), `latch.awaitUser(call)` in place of both waits
    (ends once nothing wants it, and OkHttp's time limit stands still), nothing shown for a cancelled request, a WebView without isolated worlds isn't put in the queue,
    and `turnDown` when what was shown wasn't passed or the site still refuses the request after it. Three that his version
    needs too: a passed check counts though the address answers the WebView with an error (`onReceivedHttpError`), a
    place for the box that can't be is left out, and one that failed while it waited doesn't count as turned down.
    Also there: `running` in the queue has a check from its start, for the pages to say so; it leaves the queue on
    Cloudflare's `complete`; it ends when the site's page starts (`onPageStarted`), not when it has loaded; and the script
    minds `visualViewport`.
    A check he was shown gets no toast about an outdated WebView (`isShown`): what he did says that it failed.
  - `SettingsAdvancedScreen`: the setting is "Cloudflare checks" (the value of Mihon's string), without his subtitle.
- **Browse:** one screen, no tabs (`neiro.browse`). `BrowseTab.Content` starts with `if (neiro.browse.browseHome())
  return` (one line), which is always true, so Mihon's tabbed content after it is unused
  (`MigrateSourceTab` is drawn by Neiro's own page): port new actions of `SourcesTab` and `ExtensionsTab` into
  `neiro.browse`. `neiroHome` sends `BrowseShowExtensionsEvent` for the update notification (`SHORTCUT_EXTENSIONS` pops to the tabs first) and `BrowseHome` shows the
  updates waiting for the user (`neiro.extension.ExtensionUpdates` runs them, in place of `updateAllExtensions`). Reselecting the
  tab needs no hook: `BrowseHome` collects `TopLevelRoute.Browse.reselectEventKey` itself.
  Neiro's screens are Navigation 3 routes, registered by one `neiroEntries()` line after `appEntries()` in `MainActivity`'s
  `entryProvider` (`neiro.navigation.NeiroEntries`); a new Neiro screen adds its `entry` there. Title search
  subclasses Mihon's `SearchViewModel` (`neiro.browse.TitleSearchViewModel`, overriding `getEnabledSources` and
  `sortComparator`); `SearchViewModel` has a `resetSearch()` (five lines) that stops the running search and clears its
  results, so a new query or source set searches again. Mihon's composables and models that Neiro's screens use:
  `GlobalSearchResultItem`, `GlobalSearchCardRow`, `GlobalSearchViewModel` and `GlobalSearchScreen` (`SearchAllScreen`),
  `migrateSourceTab()` (`MigrateSourcesScreen`).
  All languages is `BrowseLanguages`: Mihon's enabled languages hold every code, `pref_neiro_browse_languages_before_all`
  those to go back to, and `NeiroStartup` keeps it filled up. While it is on, a language turned off in Mihon's filter
  screens (only its unused tabs open them) comes back. One line first in `PreferenceRestorer.restoreApp` turns it off for a
  backup without that set.
  Strings and plurals `neiro_browse_*`.
- **Automatic extension updates:** `neiro.extension.ExtensionAutoUpdates` updates loaded extensions through Mihon's
  `ExtensionManager.updateExtension` after each store refresh, only where Android won't ask (Mihon's
  `PackageInstallerInstaller` already sets `USER_ACTION_NOT_REQUIRED`). Hooks:
  `ExtensionManager.setAvailableExtensions` starts them (one line), `checkForUpdates`
  leaves the same packages out of the update notification (one changed filter line), `ExtensionManager.isInstalling`
  and `ExtensionInstaller.isActive` (one line each) tell whether the installer has a package.
- **Saved filters:** the source filter sheet, its search and saved filters live in `neiro.filters` (the sheet is
  Neiro's copy of `SourceFilterDialog`, Mihon's stays unused; the check box, tri-state and sort rows are Neiro copies
  that tell TalkBack their state). `BrowseSourceViewModel` creates `neiro.filters.BrowseFilters` (one property line) and
  its `init` calls `neiroFilters.start(source)` in place of the block that set the source, listing and filters.
  `BrowseSourceScreen`: the toolbar's `onSearch` and the genre/text search events call `neiroFilters`, one
  `BrowseSourceChips` line replaces the Popular/Latest/Filter chip row, one `BrowseFilterSheet` line replaces the
  `SourceFilterDialog` call, and one `SavedFiltersHost` line after the dialogs (snackbars and the saved filters sheet).
  `BrowseSourceToolbar` has an `onSavedFiltersClick` parameter and overflow entry. `MigrateSourceSearchScreen`: its
  search and Filter button call `neiroFilters`, `PlainFilterSheet` replaces the `SourceFilterDialog` call, plus one
  `FilterLoadErrors` line. Saved filters are JSON values in the app preferences (`neiro_saved_filters_<source id>`,
  `neiro_saved_filters_last_id`), so backups carry them with the app settings and no sqldelight migration is needed.
  Strings `neiro_filters_*`; icons `more_horiz.svg` and `star.svg` (rounded and roundedFilled). If Mihon merges its own
  saved searches, move the stored values into its table once and drop these hooks.
- **Default saved filters in global and migration search:** `SearchViewModel` reads `neiro.filters.DefaultFilters`
  once per search and passes `defaults.filterList(source)` instead of `source.getFilterList()`;
  `SearchItemResult.Success` has a `filteredBy` field, set from `defaults.appliedName`, which `GlobalSearchScreen` passes
  to `GlobalSearchResultItem` (a `filteredBy` parameter; its title is `neiro.filters.FilteredTitle`).
  `SmartSourceSearchEngine` has a `neiroDefaults` property used in `makeSearchAction`, and its `regularSearch` and `deepSearch`
  for one name (Mihon's `search` goes through all names of a series by itself, ours by `SearchByName`); `MigrationListViewModel` copies
  its `appliedName` into `MigratingManga.SearchResult.Success.filteredBy` (one field), which `MigrationListItem` shows
  through `FilteredTitle`.
- **Migration, downloads:** `neiro.migration` takes the old entry's downloads along.
  `MigrateMangaDialog`'s flag loop draws `neiro.migration.DownloadsDialogRow(current)` for `REMOVE_DOWNLOAD` instead
  of its checkbox (Mihon's delete flag is no longer shown, and its stored value is ignored);
  `MigrationConfigScreenSheet`'s remove-downloads switch is gone and one `neiro.migration.DownloadsSheetItem()` line
  sits at the end of its data `FlowRow` (a chip next to Mihon's). `MigrateMangaUseCase` takes `MoveDownloadsToTarget`
  as a constructor parameter and has these lines: `val downloadMoves = moveDownloadsToTarget.plan(current, target,
  replace)` right after the target's chapters are fetched (no file work; it refuses a migration of an entry to itself,
  which Mihon's manual search allows, by an exception), `moveDownloadsToTarget.failed(current, e)` in Mihon's catch-all, which
  would keep the error to itself,
  `moveDownloadsToTarget(downloadMoves)` right before `// Delete downloaded` (a blank line between), Mihon's
  delete condition changed to `if (downloadMoves.deleteOld && currentSource != null)` (`deleteOld` is always false:
  a file that can't move stays with the old entry). Its writes of marks, categories and links are each handed over in
  `downloadMoves.first { }`, through the repositories, as Mihon's interactors keep a failure to themselves: they are made
  in the transaction that writes the move's journal, or without downloads in the one that ends the migration, so it is
  all or nothing. From `// Update custom cover` on, Mihon's lines are gone: `MigrationEnds` ends the migration, also after
  a kill, by `neiro.migration.TakesAlong`, the one list of what a series takes along besides those; a source migrator's
  `LibraryMerger` calls it too. **What Mihon adds there goes into it, and so does any new thing kept per series.** An old
  entry with downloads that couldn't move stays in the library. `MigrationListViewModel.migrateMangas`' `launch` gains `+ neiro.migration.MigrationRun()`, so a bulk run says
  once what happened. What a migration writes after the downloads is in
  `MigrationEnd`, which `MoveDownloadsToTarget.plan` fills. A move holds the folder locks of both series
  (`neiro.migration.DownloadFolders`), which Mihon's writers of a series folder take too: `Downloader.downloadChapter`
  wraps its `provider.getMangaDir(...)` call and its archive-or-rename plus `cache.addChapter` block in
  `DownloadFolders.series`; in `DownloadManager`, the `withContext(Dispatchers.IO)` that opens `deleteChapters`
  (`series`), `deleteManga` (`series`), `renameChapter` (`series`), `renameSource` (`renamingSource`) and `renameManga` (`renamingSeries`) is replaced by that
  call, given `Dispatchers.IO` and labelled `withContext@`, so
  the bodies and their `return@withContext` stay Mihon's. One
  `neiro.migration.MigrationHost()` line in `MainActivity`'s `Navigator` block
  shows the result pill over any screen and runs the recovery sweep on every app start.
  Strings and plurals `neiro_migration_*`.
- **Match tool:** `neiro.match` matches the downloads a migration brought as rows to the chapters their series lists.
  Hook: `presentation/manga/MangaScreen.kt`'s `sharedChapterItems` passes `onLongClick = neiro.match.rowLongClick(item,
  notOnSource, isAnyChapterSelected) { ... }` around Mihon's own lambda (it draws the row's menu). Strings
  `neiro_match*`, plurals `neiro_match_*`.
- **Mihon PRs carried ahead of Mihon:** the operator's PRs 4353 (an extension stays listed when its store's listing
  fails) and 4352 (an orphaned extension is untrusted, so disabled, until trusted again; stacked on 4353) are
  cherry-picked as their own commits ("Don't mark extensions obsolete when their store fails to load", "Disable
  orphaned extensions until they're trusted again", and a changelog entry each). Once Mihon merges them, drop those
  commits' changes for Mihon's in the files they touch (`TrustExtension`, `SourcePreferences`, `ExtensionManager`,
  `ExtensionLoader`, `ExtensionStoreRepositoryImpl`, `ExtensionStoreRepository`, `ExtensionStoreListings`, `Extension`,
  `ExtensionsScreen`, `CHANGELOG.md`, the `obsolete_untrusted_extension_message` string), but keep every Neiro line in
  them: the automatic update hooks in `ExtensionManager` (above), the store icon lines in
  `ExtensionStoreRepositoryImpl` (below), `Extension.hasAudio` and its reads (Extension music badge, above) and the
  Trusted signers line in `TrustExtension` (below).
- **Trusted signers:** one line in `TrustExtension.isTrusted` adds `neiro.extension.TrustedSigners`
  (the Keiyoushi and Neiro extension store keys) to the stores' keys.
- **Store icons:** Mihon's `ExtensionStore.iconUrl` and its `extension_store` column. One Neiro line in
  `NetworkExtensionStore`: `iconUrl = StoreIcons.resolve(iconUrl, indexUrl)` (relative icons resolved against the
  index). `ExtensionStoresContent` is Mihon's; Browse draws the icon with `neiro.extension.StoreIcon`.
- Icons: `neiro.browse.TileIcon` cuts the tile out of an extension's icon and gives it the look's `iconShape`.
  `BrowseIcons.kt`: an early return each in `SourceIcon` and `ExtensionIcon` (not for stubs and ones not loaded).
- **Extensions lib preview API:** tachiyomix 1.7 (main), in `source-api`:
  `SManga`/`SMangaImpl` (incl. `ContentRating`, `Rating`, `ExternalLink`, `Tracker`, `Stats`, `banner`),
  `SChapter`/`SChapterImpl` (incl. `Thumbnail`, `Stats`), `SMangaUpdate` (suspend callbacks incl. `related`, the value
  constructors and getters), `Source.language`/`CatalogueSource.language`, `SManga.extraInfo`, `SManga.DROPPED` and
  `UPCOMING`, `source.ResolvableSource`: all Mihon's since it took tachiyomix 1.7 (#4411), with its own keep rules in
  `source-api/consumer-proguard.pro` plus Neiro's `ResolvableSource$*`, `SChapter$*` and `SManga$*` wildcards. `ImageDecoder` is in
  `core/common` (`eu.kanade.tachiyomi.util`). `AppInfo.getMaxContentRating` and its setting (Browse settings,
  `SourcePreferences.maxContentRating`) are Mihon's. Deep links, `DuplicateMangaDialog`'s statuses and `AdaptiveSheet` are
  Mihon's. Mihon stores every 1.7 member in its own columns (migration 22) and backup fields, and Neiro reads only those.
  Neiro's earlier copy is retired: `NeiroStartup.onCreate` (one line in `App`) carries its content rating limit
  (`pref_neiro_content_rating_limit`, also when a restored backup brings it back) into Mihon's and starts
  `neiro.preview.PreviewStoreMove`, which fills Mihon's empty columns from the old `neiro_manga_meta`/`neiro_chapter_meta`
  tables one series per transaction, deleting its rows as it goes (Mihon's values win; the language Mihon's migration
  copied from the source, and migration 22's joined groups and rounded number, count as empty), and drops them once
  empty. A failing series keeps its rows for the next start, up to 5 tries. It works through `NeiroDb`; its tables
  (with `neiro_preview_move_tries`, `neiro_manga_preview`, `neiro_chapter_preview`) are deliberately not declared, so
  the helper neither creates them nor drops them mid-move. When the move is removed (first Mihon merge after
  2027-01-31), the five names go into `NeiroTables.legacy`.
  Old backups: `BackupManga.neiroPreview` (proto 9100) is read-only; one line at the start of `MangaRestorer.restore`,
  `neiro.preview.LegacyPreviewBackup.fill(backupMangas)`, fills the backup's empty 1.7 fields from it before Mihon restores
  them. `PreviewSourceHooks.onUpdate(manga, update, updateChapters)` after the update in `UpdateMangaFromRemote` (plus a constructor
  parameter) keeps each update's `related` in
  `neiro.related.RelatedTitlesStore`; the rest of what it does is in its KDoc. It also applies the source's
  reading mode (Mihon's `preferredReadingMode`, which Mihon stores but doesn't use) the first time the source names one,
  unless the user picked a mode.
  The app module gets `sqldelight.coroutines` in Neiro's
  dependency block for Neiro's own tables. UI: the series page is `neiro.story`'s, see below. Both layouts call
  `neiro.preview.SeriesPullRefresh` instead of Mihon's `PullRefresh` (same arguments; Mihon's import goes): its
  indicator only follows the finger and leaves once the refresh starts. The page and its About sheet read Mihon's
  `Manga` (the `shown*` helpers in
  `PreviewMeta.kt` leave out values that break the lib's contract). Each chapter's row takes a
  `preview` (`neiro.story.rememberRow`), which `neiro.story.ChapterLine` draws. The `preview_*`
  strings and plurals and the `star`, `lock`, `link`, `open_in_new` icons (`link` and
  `open_in_new` for the About sheet's links), and `keyboard_arrow_right.svg` in `autoMirroredRounded`.
- **Source migrators:** tachiyomix 1.7's `SourceMigrator` and `SourceMigrators` in `source-api` (copied verbatim, keep
  rules appended to `source-api/consumer-proguard.pro`). One line in `ExtensionLoader.loadExtension` before it returns
  `Extension.Loaded`: `neiro.migrators.SourceMigratorRunner.loaded(pkgName, versionCode, metaData, classLoader)`. It
  reads `tachiyomix.migratorClass` and, once `ExtensionManager` lists that version as loaded, runs the migrators in the
  background (`neiro.migrators`): so at app start and after an install or update, not when a reload keeps the loaded
  instance. Versions per entry and extension package are in Neiro's own table (`neiro.migrators.MigratorStore`,
  `NeiroTables.SourceMigrator`, gone with its entry; not in backups: restored entries are offered again). Moves write
  `manga.source_id`/`remote_url` directly; merges follow `MigrateMangaUseCase`'s steps (`neiro.migrators.LibraryMerger`)
  without its network refresh and downloads (their files stay in the old source's folder; the pill says how many and
  opens Manage downloads), so check it when Mihon changes that use case. Details follow
  `UpdateMangaFromRemote.awaitUpdateFromSource`; the decisions are pure (`MigratorPlan.kt`, tested).
- **Neiro settings:** every Neiro setting is on `neiro.settings.NeiroSettingsScreen`: one `Item` at the top of
  `SettingsMainScreen`'s list and two lines in `SettingsSearchScreen`'s screen list (the other: its page
  `neiro.settings.GesturesScreen`); its route entry, and Appearance's, is in
  `neiro.navigation.NeiroEntries`. Music's preferences stay in Mihon's
  `ReaderPreferences` and `DownloadPreferences`; the reader sheet keeps its own music switch.
  New settings get a dot until their page, Neiro, Appearance or Tracking, has been opened (`neiro.settings.NewSettings`; none on a
  fresh install), and so do the More tab, Settings and the page's row on the way there: `BasePreferenceWidget`'s title `Text` modifier starts
  with `neiro.settings.newSettingDot(title)` instead of `Modifier` (matched by title, as Mihon's search highlight is). A
  release that adds a
  setting adds it to `NewSetting` with its version code.
- **Appearance:** `neiro.settings.AppearanceScreen` (look, theme, light or dark, pure black, app icon) stands where
  Mihon's screen was: `SettingsMainScreen` names it twice (the item, `openSettings`' default) and `SettingsSearchScreen`
  lists it before Mihon's. `SettingsAppearanceScreen` is its Display row: its title is `pref_category_display`, and
  `getPreferences` returns the display group's items only. `getThemeGroup` stays there unused; a setting Mihon adds to it
  has to go into ours. What is picked is kept in `neiro.look.LookDraft` and all of the app is drawn in it, without the
  restart `BaseActivity` does when the preferences change: they are set together once the screen has gone or the app is
  left (`NeiroStartup`). Setup uses the same (`ThemeChoices`). Theme preferences Mihon adds go into `LookDraft` too.
- **Home, Library, Browse, More:** `HomeScreen` opens its tab navigator on `neiro.home.startTab()` (`rememberNavigator`'s
  root, so Back ends there), then returns when `neiro.home.neiroHome(tabNavigator)` is true, which it
  always is: Mihon's layout after it isn't used, nor its `TABS`. Since its `ResultEffect`s don't run either, `neiroHome`
  handles `TabEvent` and `ShowBottomNavEvent` itself (the result bus has one channel per key, so only one collector may
  run). After each Mihon merge diff `HomeScreen.kt` and port its changes into `neiro.home`.
  `neiro.home.HomeTabs` has what can stand in the bar: when Mihon adds or removes a home tab, update `all`, `id` and
  `title` (`title` copies each tab's title string). Updates and History are pages of Home under its words Reading, New
  and History (`neiro.home.HomeWords`) unless the user puts them in the bar; the tab navigator holds Mihon's own routes
  for them either way, so notifications, shortcuts and `isCurrentTab` need nothing special. All pages are in one pager,
  so one swipe goes through the words and on to the tabs. Every page may be composed while another is shown, so effects
  that act on being shown go in `neiro.home.WhileCurrentTab`, which starts them again when the tab is back: `UpdatesTab`
  wraps its `resetNewUpdatesCount` `DisposableEffect` in it, `LibraryTab` and `UpdatesTab` the `LaunchedEffect` that sends
  `ShowBottomNavEvent` (a line before and after each), and `neiro.browse.BrowseHome` its snackbar effect. Title bars: `UpdateScreen`'s and
  `HistoryScreen`'s `topBar` start with `neiro.home.newHeader(...)` and `historyHeader(...)`, which draw the actions beside
  the words on Home and return false in a tab and while selecting. An action Mihon adds to one of the
  bars goes there too; New's refresh is in the list's heading (`UpdatesHeader`). Selecting in History is
  `neiro.history`: `HistoryViewModel` has the `selection`, `removeSelected` and `Dialog.DeleteSelected`, `HistoryScreen` the
  bar and `PickingHistory` round its list; the rows are `neiro.history.historyRow` in every look (first in `HistoryItem`, whose own
  row after it isn't used). History's search is Find, `neiro.history.HistoryFind` in `HistoryViewModel` (`find`):
  `HistoryTab` wraps its `HistoryScreen` in `HistoryOrFind` and gives it `find::search` for `onSearchQueryChange`, so Mihon's
  `searchQuery` stays null and its search in the database isn't reached. Find's Unread counts by `neiroHistory.sq`, whose
  condition is `libraryView.sq`'s: a change there goes there too. `DownloadQueueScreen`'s `navigateUp`
  goes through `neiro.home.upUnlessTab`; its menu and its empty screen have `neiro.explorer.manageDownloads`. The bar
  draws over the tabs; presentation-core's `Scaffold` adds
  `neiro.ui.LocalFloatingBarInsets` to its `contentWindowInsets` (one line) so lists, FABs and snackbars clear it. The
  library search event still goes to Library. The saved bar is `pref_neiro_tabs`; `HomePreferences.carryOldTabs` (at
  each start, for restored backups) turns the six tabs' `pref_neiro_tab_order` and `pref_neiro_hidden_tabs` into it, and
  keeps the old bar in `neiro_old_tabs` for setup's Library first.
  A tab opened over another is built after the frame of the tap (`neiro.look.TabFill`), its first list from the top down over
  several frames (`ListFill`, in Neiro's scroller). The page before stays over it until it is whole (`neiro.home.TabTurn`),
  which a page with a `LoadingScreen` isn't; what else a tab waits for says `KeepsLastTab`. A tab stays composed once it was
  seen (`TabPager`'s `beyondViewportPageCount`), and the others are built one by one while nothing is touched, typed or
  selected (`neiro.home.Quiet`; `Quiet.goesAhead` says which: never Browse, nor one built before a series was opened).
  Out of sight a tab does nothing. Its lifecycle is stopped, so it reads its flows with `collectAsStateWithLifecycle`;
  Mihon's tabs do, but for a few settings in `MoreTab`, which hurt nothing: check a changed one. But what is composed goes
  on: a loop asks `neiro.look.rememberStill` or is a `WorkingRing` (`LoadingScreen` has it in place of Material's), a
  request asks `LocalTabSeen`, and what a tab does to things outside it goes in a `neiro.look.TabSeenEffect`, not a
  `DisposableEffect`. A tab left while a window is open over it is taken off, or its dialog would lie over the next one,
  and is built as it was when it is gone to; one that selects stays. A list whose first rows can change has
  `neiro.home.StaysAtStart` (two lines and `state` in `HistoryScreenContent`), or it opens below what is new. So nothing that grows with the library, the updates or the extensions is worked
  out while a tab is drawn, but with its state: `UpdatesViewModel.State` has `days` (one line), filled by
  `.let(neiro.updates.UpdateGrouping.instance::byDay)` in `state` (one line), and `BrowseHomeState.workOut`. `HistoryViewModel`'s
  `history` starts as null, not empty (one line), or History says it is empty until it is read; `find` gets `filterNotNull()`.
  Strings `neiro_home_*`, `neiro_opens_on`, `neiro_swipe_tabs`, `neiro_tab*`, `neiro_settings*`.
- **Series page:** everything over and under the chapters is `neiro.story`'s, laid out once for phones, tablets and
  every look: the page the series was left at (`neiro.live.SeriesPlace`, the library's tray's too), its
  name, the facts, the foot with the main button, the About sheet. The scaffold, the lazy list, selection, swipes and
  what a row can do are Mihon's. Hooks in presentation's `MangaScreen.kt`: `MangaScreen` builds one `Story` from its own parameters and
  passes it to both layouts (one parameter each), which call `story.follow(chapterListState)`, `StoryBar` first in
  `topBar` (Mihon's toolbar follows only while selecting; in the tablet layout its modifier ends in `overPane()`, so it stands
  over the series alone and the chapters don't move), `StoryFoot` first in `bottomBar`, `FOOT_READS` first in
  `floatingActionButton`, and in the list `storyItems` (in place of the info box, action row, description and
  `CHAPTER_HEADER` items) and `storyEnd`; the tablet's first column is `StoryPane`, scrolled by `story.paneScroll()`. In
  both layouts `StoryBanner` comes first in the pull to refresh, behind the list or `TwoPanelBox`, and the scroller has a
  `bottomContentPadding`, as the foot lies over the list. A series opening out of its cover is built as
  soon as its series is known, on its way too (`Arrival`).
  `SeriesAhead` reads it (its chapters, groups and place) from the moment a finger is on its cover: `MangaViewModel` has it as a
  parameter and `mangaAndChapters` emits that first, and `ui/manga/MangaScreen` calls `prepare` on `storyOf`. `SeriesModels`
  makes the page's view models then too, if the series is in the library and nothing of it has to be fetched: `ui/manga/MangaScreen`
  gets `MangaViewModel` from it instead of from the factory. In the small layout the list ends at the foot (`hiddenFoot`)
  where the look's hides what is under it. `StoryWaits` has bars only for one that is in its place before
  that. `story.rows` are the `chapters` of `sharedChapterItems`, and `story.listArrives(isPane)` goes on both lists' modifiers. In the tablet's the foot is under the first column only:
  `storyTail` follows `sharedChapterItems` (Line's rail on to the foot's), and `SnackbarHost` gets `overChapters(story)`. The
  status bar's signs are white on a banner: `ClockOnBanner` in `MainActivity`, after
  Mihon's `enableEdgeToEdge` effect. `neiro.story`'s `TwoSides.kt` has `TwoPanelBox`'s widths: a change there goes there too;
  its `isSwapped` (off for others) puts the series at the end (`Story.isAtEnd`, the setting "Series side"). The
  chapters: `sharedChapterItems` gets `story.list.items` (`StoryList`: from your place, those before it folded while
  `foldRead` is on; for
  display only, so whatever counts, marks or downloads keeps going by Mihon's `processedChapters`), `MissingLine` first
  for a gap, `UnderRow` after each row (its uploads, and chapters only hidden groups have), and `ChapterLine` first in
  `MangaChapterListItem`'s `SwipeableActionsBox` (a parameter Mihon adds to the
  row goes there too). The order is a series setting (`ChapterOrderPreferences`); a series with a sort of its own keeps
  that until someone picks. `ui/manga/MangaScreen` calls
  `neiro.story.storyOf(mangaId)` before it knows the series, so both load at once. What Mihon adds to the toolbar's menu
  goes into `StoryBar`'s, what it adds to the info box or action row into `StoryAbout` or the menu. Out: the phone
  `PullRefresh`'s `indicatorPadding` (the picture goes to the top; `behind` says how much of it the clock covers), the tablet selection bar's half width.
- **Snackbars** can be swiped away: `SnackbarHost` is imported from `neiro.ui` instead of `androidx.compose.material3`, in
  every file that uses it. `Toast` in there draws one, on `LookParts.toast`; `MigrationHost`'s result uses it too. How they
  come and go is `ComesAndGoes`, in place of Material's host, whose times are copied in `SnackbarDuration.millis`.
- **Toasts** are messages of the app (`neiro.messages`): `ToastExtensions.toast` in core makes a `neiro.messages.Message`
  in place of `Toast.makeText`, one line, so a new call needs nothing. `Messages` shows it in a window of its own over the
  `BaseActivity` in front, its sheets and dialogs, and moves it to the next one when that goes. It stays Android's toast
  while no window of the app is seen, and when none is in front for a second (a share sheet, a file picker). Material's
  reader menu has `modifier = neiro.ui.messagesOverThis()` on its bottom column (`ReaderAppBars`) and the page number
  has it last, so messages stand over them. `ReaderActivity.finish` cancels its two toasts last, or they would move on to the page under it.
  `UpdatesTab` says that a library update starts or runs by `neiro.updates.UpdateNotices.say`, as `UpdateRuns` does that there is
  nothing to update: the newer one takes the other's place.
- **Digits** are the locale's everywhere (`neiro.look.Digits.kt`, `grouped`): `formatChapterNumber` ends in `.localDigits()` and its
  symbols are `Locale.ROOT`'s, each formatter in `UiPreferences` ends in `.withLocalDigits()`, and `LibraryBadges`' two counts
  go through `grouped`. `Badge` with a text ends its modifier in `asOneLine`, or Arabic ones are higher than those beside them.
- **Undo for read marks:** `neiro.undo.ReadMarks` marks and offers Undo (`offerUndo`, Home's Hide too). Deleting the
  downloads and telling the trackers waits until the bar is gone; what waited when the app was closed is finished by
  `NeiroStartup`. `NotificationReceiver.markAsRead` starts with `ReadMarks.markForGood`, which is always true: the trackers hear
  of it as in the app, and a download is deleted once the mark is written. What Mihon does there isn't reached.
  `UpdatesViewModel`, `LibraryViewModel` and `MangaViewModel` have a `readMarks` parameter in place of
  `setReadStatus`; `markReadSelection` takes the bar, so `LibraryTab`'s two calls launch it. One line in `SetReadStatus.await`
  ahead of the deletion (`ReadMarks.holds`). `MangaViewModel.markChaptersRead` gives it the trackers' setting: its own
  code for Always after that isn't reached, `ReadMarks.track` is a copy to compare after a merge.
- **Offline errors:** a failed request of a device that is offline says "No Internet connection", whatever a source made of it
  (`neiro.app.OfflineErrors`). One line each: first in `Throwable.formattedMessage` (`ExceptionFormatter`), the toast in
  `ReaderActivity.setInitialChapterError`, `GlobalSearchScreen`'s error row, `ReaderTransitionPage`'s error text.
- **Downloaded only:** Continue goes to the first downloaded chapter from your place (`neiro.downloads.DownloadedOnly`,
  `Place.within`), on Home, in trays and on the series page; without one the button says so. One line in
  `ReaderViewModel.loadChapterList` after `filterDownloaded` keeps the chapter opened (`DownloadedOnly.withOpened`), which
  Mihon's reader fails without.
- **Bars go with the list** (`neiro.look.BarScroll` in presentation-core, `neiro.look.goesUp`, `neiro.home.HomeBars`): a page's
  header and the tabs leave as its list scrolls down. A tab's bars come down as `LocalBarScroll`: the header goes by
  `modifier = neiro.home.goesUp()` on `UpdatesAppBar` in `UpdateScreen` and on `SearchToolbar` in `HistoryScreen` (one line each), and the lists
  are followed by Neiro's scroller, or where there is none by `neiro.look.rememberBarList()` as the list's state in `MoreScreen` and
  `DownloadQueueScreen` (one line each). `BrowseSourceScreen` and presentation's `GlobalSearchScreen` keep their own: a
  `neiro.home.rememberBarScroll(...)` line, `modifier = bars.list` on the `Scaffold`, `bars.header { }` round the `topBar`, and an import.
  The series page's is `story.view.bars.list` on `SeriesPullRefresh` in `MangaScreenSmallImpl` (one line). A new list on a tab needs
  one of these, or the tabs don't know where its top and end are. String `neiro_hide_bars`.
- **Home's Reading** (`neiro.home`, no hook): when Mihon changes a gesture (holding a chapter, the title in the reader),
  change it in `neiro.gestures` too, which the settings page goes by.
- **What the reader leaves for Home:** `neiro.home.HomeReader` keeps the page a series was left on.
  `ReaderActivity.onCreate` calls `HomeReader.attach(this) { viewer }` after `LockedSeries.guardReader`.
- **How things move** (`neiro.look.LookMotion`): the times and curves of each look, the only place for them; the reader's
  and the WebView's windows have them again in `res/anim` and `res/interpolator` (`neiro_beside_*`, `neiro_over_*`), and
  `WindowMotionTest` compares the two.
  - Pages: in `MainActivity.kt` `pageMotion()` is in place of `rememberSlideDistance()`, its `open()` and `close()` of
    `materialSharedAxisX` in the two transition specs, and `clipToBounds()` last in the display's modifier.
    `TwoPaneSettingsScene.kt` has the same with `within(...)`.
  - The reader and the WebView: `WindowMotion.open(this)` after Mihon's own transition in `onCreate` of `ReaderActivity`
    and `WebViewActivity`, `WindowMotion.close(this)` last in `finish`. Mihon's `shared_axis_x_*` stay and are never seen.
  - The status bar leaves once the reader is in (`neiro.reader.OpeningBars`): in `ReaderActivity` a field, a line in
    `onCreate` before `setMenuVisibility`, `onEnterAnimationComplete`, `hides()` in `setMenuVisibility`'s second `if`, and
    `dispatchTouchEvent`, or a tap while the window slides is told from where the window is then.
  - `PredictiveBackNavEntryDecorator`: `isClosing()` in place of its two conditions, and `before`. A Back during a push
    left the page it goes back to faded out for good, as that one was leaving when the gesture began. Mihon has it too.
  - Sheets, menus and dialogs: Material's parts take `LookMotion.scheme`, which has no springs for what moves
    (`LookTheme`). `AlertDialog` is imported from `neiro.look` instead of `androidx.compose.material3` in every file that
    uses it, and `DropdownMenuPopup` in `DropdownMenu.kt`; they take the parameters used so far. `AdaptiveSheet` in
    presentation-core takes a `maxWidth` in place of its two 460.dp, and `onSurface` as the `contentColor` of both its sheets: the
    phone's has the clock by it, and in Cut the ground's own is a grey (`SheetClockCutFlow`); a tablet's has `LookDialogWindow()`, `lookPaneFade` for its two fades and `lookDialogOpening()` ahead of `modifier`.
    What is uncovered and the line are a `neiro.look.Reveal`, two parts of `LookParts`; `res/anim`'s `neiro_window_*` in
    presentation-core fade a dialog's window. `lookSheetTop` has every sheet's window fade when the sheet is taken away
    before it went down. `SelectItem`'s `ExposedDropdownMenu` is `neiro.look`'s by its import. Both menus' ground goes
    through `neiro.look.lookMenuGround`, asked for before the popup, as it is lighter over a sheet. In Material a dark theme whose
    icons would be too weak on it keeps its own ground (Tokyo Night). `MangaCoverDialog` closes by
    `rememberWindowFade` (`close` in place of `onDismissRequest`, `close.Opens()` in the dialog): its picture is a surface.
    `TrackInfoDialog`'s `transitionSpec` is `LookMotion`'s.
  - What unfolds in a page (`neiro.look.Unfold`): the read chapters, a chapter's uploads, what is under the cover and the queue's failed
    chapters (`ListUnfolds`), and trays (`TrayState`). It comes with `story.listArrives`, `story.rows`, `storyEnd`, `storyTail` and `neiro.story.unfolding(this,
    story)` before `sharedChapterItems`, so both lists in `MangaScreen` have to keep them. `TabbedDialog`'s pager has
    `rememberTabHeights(pagerState)`: `sheet` in place of `animateContentSize()`, or a sheet waits for that before it rises,
    and `of(page)` round a page's content. `LibraryViewList` has its own copy of the two calls in Mihon's
    `FastScrollLazyColumn` and `FastScrollLazyVerticalGrid`, whose modifier goes on the scroller and not on the list.
  - Selecting (`neiro.selection`): `MangaBottomActionMenu` and `LibraryBottomActionMenu` begin with `chapterActions(...)` and
    `seriesActions(...)` and return, so Mihon's bars after them go unused; a new action there goes into these too. They lie
    in the place of the tabs, whose `HomeLayout` hears of it by `ShowBottomNavEvent`, or over `StoryFoot`, which stays.
    One header fades into the other: `HeaderColumn(modifier, isActionMode)` in place of `AppBar`'s `Column`, and
    `TurningScaffold` in place of Material's in presentation-core's `Scaffold.kt` (its parameters so far).
    `LibrarySelectionToolbar`'s `AppBar` has `modifier = neiro.library.overSearch()`: the page doesn't make way for it.
    `Modifier.pickedRow` is what a picked row has, in `MigrateMangaScreen` and `ClearDatabaseScreen` in place of
    `selectedBackground`.
  - Downloads: `ChapterDownloadIndicator` begins with `neiro.downloads.downloadIndicator(...)` and returns, so Mihon's
    rings after it go unused; the bar in `DownloadQueueList` has `lookMotion.slide()` for its `animateFloatAsState`.
- **The bar** (`neiro.look.BarMotion`): Mihon's icons for History, Browse and More ran on after its mark, so the
  durations in `animated_history`, `animated_browse_enter`, `animated_browse_exit` and `animated_more_enter` are shorter
  here, and nothing else in them is changed.
- **The scroller of long lists** is `neiro.scroll.scroller` (presentation-core), in place of Mihon's thumb.
  In `VerticalFastScroller.kt` both scrollers return after one call to it, which is always true:
  `FastScrollerLayout` and `FastScrollerThumb` after that are unused. Its arithmetic is still Mihon's `ThumbPosition`:
  that is `internal` and its `scrollRange` readable, `startOf(index)` is added to it, to the list's one and to
  `MeasuredListScrollIndicatorState`, and both `scrollToItem` are `requestScrollToItem` (no other scroll can
  cancel that). After a Mihon merge, diff `FastScrollerThumb`. The four public functions there, in `LazyList.kt` and in
  `LazyGrid.kt` have a last parameter `labels` before `content`, one line each
  in `HistoryScreen` and twice in `MangaScreen` (`neiro.story.storyLabels`). The labels go by the rows' keys: a key Mihon
  changes in History changes in `neiro.history.historyDays` too, and the chapters' in `chapterLabels`.
- **Loading Continue ahead** (`neiro.home.LoadAhead`, off by default): Home loads the first pages of the first series'
  next chapter with the source's own calls into Mihon's `ChapterCache`; compare `ChapterStart` with
  `HttpPageLoader.getPages` and `internalLoadPage` after a Mihon merge. One hook: `HttpPageLoader.getPages` asks
  `neiro.home.AheadPages.take(...)` before the cache. That list stays out of `ChapterCache`, which would hand out its
  image addresses for an hour.
- **The number at New** is `neiro.updates.NewChapters`, not Mihon's `newUpdatesCount`, which counts every upload: that only
  says whether there is anything to count. It reads the list by the filters `UpdatesViewModel` has, so a filter Mihon adds
  goes there too. "Also new" on a tablet's Home is the same list. One hook: `UpdatesViewModel.resetNewUpdatesCount`
  calls `seen()`.
- **Adding a series** outside its page goes through `neiro.library.AddSeries` and `AddSeriesDialogs` (Home, related
  titles). It does what `MangaViewModel.toggleFavorite` does: compare the two after a Mihon merge.
- **Looks:** the app can be drawn in a look (`neiro.look.Look`; `LINE` is the default, `MATERIAL` for who
  updates), picked in setup, in Appearance or by holding
  More in the bar (`neiro.look.LookPreferences`, app state, so not in backups). The shared parts
  are in presentation-core's `neiro.look` (`LookParts`, colours, type and shapes in `LookStyle`). Neiro's own screens are
  laid out once with the parts in `app`'s `neiro.look.Parts` (`appLook`): Home, the bar (`TabBar`), words over pages
  and choices over a list (`PlaceWords`), chips (`LookChip`), the library, the rows of Updates, History and the settings
  (`ListRows`), section titles (`SectionHeader`). `AppLookParts` adds the reader's menu, which each look still lays out
  itself; `MaterialParts` is Material's. Each look is in its own package (`line`, `cut`). A hook in Mihon's files
  draws its part and returns true, or returns false and Mihon's code goes on, so with Material every hook is false and the
  code below it is Mihon's (but `lookTitle` draws a chapter's name that goes the other way than the layout, which would
  start at its end). Hooks, one call each unless said otherwise:
  - `TachiyomiTheme`: `BaseTachiyomiTheme`'s `content` goes through `PickedLook` (always the same calls, so a change of
    look keeps every screen's state), which also draws a `LookDraft`. `themeColorScheme` takes `isDark` and `isAmoled`,
    by default what it read itself.
  - `AppBar.kt`: `lookHeader` first in the `AppBar` with `titleContent`, `lookTitle` first in `AppBarTitle`, `lookIcon`
    in `UpIcon`. `TabbedDialog` (in its `Row`, before the tab row, with the overflow menu repeated):
    `lookTabs`. `MangaCover`: `lookCoverShape` round the default `shape`.
  - `ReaderAppBars` (all its parameters, in order; a parameter
    Mihon adds goes there too), `BasePreferenceWidget`, `PreferenceGroupHeader` (`neiro.settings`): first line.
    `TextPreferenceWidget`: `lookRowIcon` round the default `iconTint`. `MoreScreen`:
    `HorizontalDivider` from `neiro.look`, there, in `LogoHeader` and in `BrowseSourceScreen`.
  - A series opening out of its cover and going back into it (`neiro.story.SeriesOpening`, the two screens in
    `OpeningScreen`, the cover in the air in `CoverFlight`; how each look does it is `AppLookParts.opening`):
    in `MainActivity.kt` `openingTransition() ?:` first in two transition specs of `NavigatorDisplay`,
    `rememberOpeningNavEntryDecorator` first in `entryDecorators`, `isMoving` for `rememberPredictiveBackNavEntryDecorator`
    and `CoverFlightHost` after the display; that parameter in `PredictiveBackNavEntryDecorator.kt`, false where the look
    moves the page with the finger itself and while a series still opens; `coverFlies(data)` first on `MangaCover`'s modifier and in `NamedCover`, so every cover a series is
    opened from has it. `OpeningScreen` finds its screen by
    `NavEntry.contentKey` starting with the route's name, as Navigation makes it.
  - presentation-core: `AdaptiveSheet` (`lookSheetTop` above the phone sheet's content), `HeadingItem` and
    `TriStateItem` in `SettingsItems.kt`, `ListGroupHeader`, `Badges.kt` (both `Badge`s and `BadgeGroup`'s default shape),
    `Pill`, `material/Slider.kt`, `PullRefresh` (after its content), `EmptyScreen`, `LoadingScreen`,
    `Modifier.selectedBackground` and `ColorScheme.active`: first lines.
  - `Switch`, `Checkbox`, `RadioButton`, `FilterChip`, `SuggestionChip`, `ElevatedCard`, `OutlinedCard`,
    `LinearProgressIndicator` (known progress, not the WebView's) and `SmallExtendedFloatingActionButton` are imported
    from `neiro.look` instead of `androidx.compose.material3`, in every file that uses them; a merge that brings a new
    use only needs the import changed (grep for `material3.` and the name). They take the parameters used so far.
  - `SectionCard` (presentation-core) and `ExtensionPill`: `lookSection`, `lookTag` first.
    `AppThemeModePreferenceWidget`'s and `DownloadQueueScreen`'s title content: `lookSegments`, `lookTitle` first.
  - `neiro.look.wholeWords` as the `autoSize` of `AppThemePreferenceWidget`'s names and of
    `AppThemeModePreferenceWidget`'s, there with `maxLines = 1`: a word gets smaller instead of breaking.
  - The icons are SVGs in `icons/custom-material-symbols` (`line`, `cut`), two more nested packs in its build file, which
    presentation-core now depends on. Strings `neiro_look_*`. The looks' fonts (presentation-core's `res/font`) have
    their licences in `app/config`, which `aboutLibraries` in `app/build.gradle.kts` adds to the licences screen.
- **Library:** `LibraryRegularToolbar` starts with a `neiro.library.libraryChrome(...)` call and returns when that is
  true, which it always is: it draws no bar and hands the search query and the filter action to the library's own
  controls. The library shows one view at a time (`neiro.library.LibraryViews`): All, a category or a subcategory. The
  views are the view model's
  categories with All first as a category of its own (id `LibraryViews.ALL_ID`), so Mihon's "current category" code
  (select all, invert, range select, random, update) acts on the
  view. `LibraryViewModel` gains a `views: neiro.library.LibraryViews` constructor parameter; its two
  `getCategories.subscribe()` calls (`tracks`, `library`) are `views.of(getCategories)`; `applyGrouping(...)` is followed by
  `.let { views.build(it, data.categories) }` (merges a parent's children into its list, fills All); the state's
  `activeCategoryIndex` argument is `views.index(activeCategoryIndex, library?.groupedFavorites?.keys)` (the view shown,
  by id, the first view with a tile when it went, `LibraryViews.home`) and the `combine` feeding it takes
  `views.watch(activeCategoryIndex)`; the change-category
  dialog's filter is `it.id > 0L` (was `!= 0L`, keeps All out). `LibraryData.isLibraryEmpty` (set where it is built, read
  by `State.isLibraryEmpty`) goes by the library before search and filters, so erasing a search doesn't show the empty library
  for a moment. `LibraryContent` starts with
  `if (neiro.library.libraryViewContent(...)) { return }`, which is always true: Mihon's pager and tabs after it are
  unused. Mihon's `onContinueReadingClicked` only says whether the button shows.
  `searchQuery` goes through `neiro.library.typed` in place of `debounce`: only typing waits. The sources of the
  library are `neiro.library.LibrarySources.named` (constructor parameter `sources`), from the database, as
  `sourceManager.getOrStub` waits for the extensions. The two library queries of `MangaRepositoryImpl` are
  `neiroLibrary.sq`'s, `libraryView.sq` with a shortcut for series without excluded scanlators: port what Mihon changes
  there (`NeiroLibraryQueryTest` compares the two). `neiroHome` creates the view model
  once Home shows (`LibraryAhead`), so the list is there before the tab is opened.
  Covers keep their places while some are selected or a tray is open: `LibraryViewModel` has `heldOrder:
  neiro.library.HeldOrder` as a constructor parameter, its `library` flow a `.combine(heldOrder.holds(selection))` before
  `flowOn`, and `LibraryData.asked` what the user searches and filters by, as another list is sorted anew. `getFavoritesFlow()`
  goes through `heldOrder.sinceReturn`, whose count of returns to an open tray is in `asked` too. The state has the order
  shown, so range select, select all and the scroller go by it.
  `LibraryTab`'s change-category `onConfirm` ends with `sayMoved`. `DeleteLibraryMangaDialog` starts with its box ticked
  when it is the only one.
  `LibraryTab`'s refresh lambda maps the view to the category to update (`LibraryViews.updateCategory`: All = the
  whole library; two lines). `LibrarySettingsViewModel.setSort` starts with
  `if (neiro.library.LibraryViews.setSort(...)) return` (All's sort with per-category sort on goes to Neiro's preference).
  `LibraryUpdateWorker.startNow`'s `workDataOf` gets `LibraryViewUpdate.KEY to LibraryViewUpdate.ids(category)` (a
  parent's update covers its children) and `addMangaToQueue`'s one-category filter is
  `libraryManga.filter(LibraryViewUpdate.inCategories(inputData, categoryId))`. The filter sheet is Mihon's
  `LibrarySettingsDialog` without its "Show category tabs" row (four lines removed). Strings
  `neiro_library_*`.
- **Wide windows:** `MainActivity` puts `neiro.home.rememberBesideStrategy(navigator)` last in its `sceneStrategies` (a
  series beside the tabs) and `waitsForWindow()` last in the `NavigatorDisplay`'s modifier (a window without a size yet), `ui/manga/MangaScreen`'s `isTabletUi` is `neiro.look.hasColumns()` (a phone on its side too),
  and `Navigator` has `swapping` (a second constructor parameter and the block that starts `push`); its `restart` is
  setup's, for a start tab picked while the app runs.
- **Setup:** `neiro.setup` takes the place of Mihon's onboarding, whose files stay and are never called
  (`ShowOnboarding` and `OnboardingRoute`; a merge must not bring a call back). `neiroHome` draws it: `SetupFirst` for a
  new install, `SetupWays` once after the update from a Neiro without looks (0.21.3.45 and older), which the app knows by
  `onboarding_complete` without `neiro_setup_done`. That one starts as the app was: `Setup.onAppStart` sets Material and
  `HomeLayout.LIBRARY_FIRST`. It reads Mihon's
  `onboarding_complete`.
  A restore is Mihon's worker, database and options, always started by `neiro.setup.Restore`, which keeps its stage as app
  state. While one runs, and until its end was seen, `RestoreHost` draws `RestorePage` over the whole navigation and
  `neiroHome` draws nothing. `RestoreFrom` is the screen that finds other apps' backups: which apps count is by package
  name (`likeApps`), and a backup's app and time are read from Mihon's file name
  (`findBackups`), so a merge that changes `BackupCreator`'s file name changes that. Hooks:
  - `BackupNotifier.kt`: `Restore.onProgress`, `onStopped` and `onEnd` first in `showRestoreProgress`,
    `showRestoreError` and `showRestoreComplete`; the progress one's tap opens the app.
  - `BackupRestoreWorker.kt`: `Restore.onBegin` after `setForegroundSafely()`.
  - `RestoreBackupScreen.kt`: `startRestore` calls `Restore.start` in place of `BackupRestoreWorker.start`.
  - `MainActivity.kt`: `CheckForUpdates()` waits for `neiro.setup.isSetUp()`; both checks in it are
    tried again after `neiro.network.awaitReturn()` when there was no connection; the `ShowOnboarding()` call is out;
    `RestoreHost` after `CoverFlightHost`; `RestoreIntents.takes` first in `handleIntentAction` keeps a link or shortcut
    until the restore's end was seen, and takes a backup shared from another app.
  - `ReaderActivity.kt`: `RestoreIntents.closes` after `super.onCreate`, so a notification opens no chapter during a restore.
  - `AndroidManifest.xml`: `DeepLinkActivity` takes `SEND` of `application/x-protobuf+gzip`, what Mihon shares a backup as.
  - `MoreScreen.kt`: `NeedRow` for `TextPreferenceWidget` on Data and storage and on Settings; `FittedScaffold` for `Scaffold`
    and `FittedLogo` for `LogoHeader`, so the list fits without scrolling; `BasePreferenceWidget`'s vertical padding
    goes through `neiro.more.rowPadding`.
  - `SettingsDataScreen.kt`: `opensRestoreFrom` before `chooseBackup` in Restore backup, one line.
  - `SettingsAdvancedScreen.kt`: the onboarding item is "Setup" and calls `Setup.again()`.
  - `PackageInstallerInstaller.kt`: `FLAG_ACTIVITY_CLEAR_TASK` on Android's question, one line, so one the user left
    doesn't come up again in place of the new one.
  - `ExtensionInstallService.kt`: `onTimeout` leaves the foreground and every start enters it again, so a question left
    open is no ANR; `Installer.onDestroy` sets the install it leaves back to idle.
  - `LibraryTab.kt`: the branch for an empty library is gone (seven lines): `LibraryContent` draws that too, under its
    search field, with `emptyLibraryActions()` (`isLibraryEmpty`, its last parameter, handed on to `libraryViewContent`). Those are always the same two, as one missing would tell of hidden series.
  Strings `neiro_setup*`, `neiro_restore_*`, `neiro_sources_*`, `neiro_store*`.
- **Menu icons:** one icon line per menu item (`icon = MaterialSymbols...`, plus its imports) in `AppBar.kt`
  (`OverflowAction` takes a required `icon`, drawn in the overflow menu), `DownloadDropdownMenu`, `LibraryToolbar`,
  `MangaToolbar`, `ReaderTopBar`, `WebViewScreenContent`, `ExtensionDetailsScreen`, `BrowseSourceToolbar`,
  `ExtensionsTab`, `DownloadQueueScreen`, `DownloadQueueList`, `MigrationConfigScreen`, `MigrationListScreenContent`,
  `TrackInfoDialogHome`, `TrackerSearch`, `MangaBottomActionMenu`, `ChapterDownloadIndicator` and
  `MangaCoverDialog`. A menu nothing shows any more keeps Mihon's items (`MangaInfoHeader`, `ChapterSettingsDialog`).
  Files that called Material's `DropdownMenuItem` (and
  `MigrationListScreenContent` its `DropdownMenu`) import the wrapper's instead. The wrapper,
  `presentation/components/DropdownMenu.kt`, is Neiro's: Material 3's rounded menu container and item shapes
  (`MenuDefaults`), 112 to 280 dp wide, in Material's `DropdownMenuPopup` so it keeps Material's 8 dp margin from the
  screen's sides; `DropdownMenuItem` takes a required `icon`; `RadioMenuItem`
  (`SelectableDropdownMenuItem`) highlights the selected option, with its `icon` or a check; `CheckMenuItem`
  (`CheckableDropdownMenuItem`), both in `neiro.ui.selectedMenuItemColors` (secondary container: Material's tertiary
  is the default theme's Downloaded green); `NestedMenuItem` takes an `icon`. presentation-core's `SettingsItems.SelectItem` styles
  its `ExposedDropdownMenu` the same way, lists options as `SelectableDropdownMenuItem`s (same colours) and pads the
  `ExposedDropdownMenuBox`
  instead of the field, so the menu lines up with the field instead of the screen's edges. `DownloadDropdownMenu`'s
  Bookmarked row uses the bookmark icon; `DownloadQueueList`'s item menu gives the series moves double arrows and
  Cancel all for series `playlist_remove`. A new Mihon menu item
  needs an icon to compile. Icons added for it (and for the language line's `arrow_drop_down`): `shuffle`,
  `drive_file_move`, `library_books`, `extension`,
  `checklist`, `check_box`, `toggle_on`, `toggle_off`, `cookie`, `saved_search`, `vertical_align_top`,
  `vertical_align_bottom`, `restart_alt`, `keyboard_double_arrow_up`, `keyboard_double_arrow_down`, `playlist_remove`.
- **Locked chapters:** `neiro.downloads.LockedChapters` keeps what its source won't give yet out of the queue: one `.let`
  in `Downloader.queueChapters` after `NotOnSource.withoutMarked`, one line in `DownloadManager.downloadFromChapterId`, and
  the selection bar's Download in Mihon's `MangaScreen` takes one more condition. `OpenedChapters` downloads the ones a
  library update finds open: in `LibraryUpdateWorker` it is made in `doWork` before `lastUpdatedTimestamp` is set, asked
  before and after `updateManga`, and one line starts the downloads when there are no new chapters.
- **Locked filter:** the chapter sheet's Locked chip (`neiro.chapters.LockedFilter`, the same check as the downloads') is a
  series setting, `chapters_locked`, over the default `pref_neiro_chapters_locked`: `chapterFlags` is shared with Mihon and
  its forks through backups, and Mihon's default clears bits it doesn't know. It filters where Mihon's bookmarked filter
  does and, like that, not the library's counts. Hooks: one line in `MangaViewModel`'s `applyFilters` (`SeriesLists.filter` has it
  in `ChapterFilter.kt`'s two and in `ReaderViewModel.loadChapterList`), one more condition in
  `MangaViewModel`'s `filterActive`, a `.let` around its `mangaAndChapters` that lists a chapter when its time comes. `TakesAlong`
  takes it to another source. The string `neiro_not_locked`.
- **Download folder:** none is needed. The storage location's default is the app's own storage (one line first in
  `AndroidStorageFolderProvider.directory`), so with none picked Mihon's storage puts downloads there. `StorageManager`
  gains a line in `getDownloadsDirectory` (while downloads are on their way to a folder just picked they are still in the
  app), one in `getLocalSourceDirectory` (none without a folder: nobody could put files there), and `baseDir` looks again
  for a folder that was gone; `StoragePreferences` gains `downloadsMove`, app state like the location itself, so neither
  is in a backup. The rest of that is `neiro.storage.OwnStorage` in `domain`.
  `neiro.downloads.OwnDownloads` moves the downloads to the first folder picked, in `OwnDownloadsWorker`:
  `MoveToFolder` copies them all, switches, then deletes the app's own, so the app always has one downloads folder with
  everything in it. Its record is in `noBackupFilesDir`. Another folder picked meanwhile starts it over from what the app
  still has; picks, cancelling and the ends of its steps change the location and `downloadsMove` together, in `OwnDownloads`.
  `BackupCreateWorker`: without a folder `getAutomaticBackupLocation` gives `neiro.backup.DocumentsBackups.folder`, and
  `DocumentsBackups.save` in front of the call to `BackupCreator` makes the backup in Documents/Neiro through MediaStore.
  `SettingsDataScreen`: the location's picker is given `neiro.downloads.rememberPicking()`, which refuses the app's own storage (Android 10's
  picker offers it), its text without a folder is
  `neiro_storage_own`, and `neiro.setup.DownloadsMoveLine` is under it.
  A folder that was picked and is gone is never replaced by the app's storage: `neiro.downloads.DownloadLocation`
  tells, and Neiro's download code (the recovery sweep, the explorer's size index, migration moves, kept rows) reads
  the downloads folder through its `root`. `DownloadManager.startDownloads` gains one line after its `isRunning` check,
  `if (neiro.downloads.DownloadLocation.holdsBack()) return`: with the folder gone, or a move under way, the queue
  stays. For a folder that is gone `neiro.downloads.DownloadFolderHost` (composed by `MigrationHost`) asks with Mihon's
  `SettingsDataScreen.storageLocationPicker`, or, with no screen in front, a notification does (its tap opens the
  download queue and the prompt); it also asks when Local source is opened without a folder. `Downloader`'s four
  `createDirectory(...)!!`/`createFile(...)!!` (the chapter's temporary folder, a page's `.tmp` file in
  `downloadImage` and `copyImageFromCache`, `ComicInfo.xml`) call `neiro.downloads.StorageWrites.directory`/`file`,
  which throw an `IOException` naming the path instead of a bare null check. String
  `neiro_storage_failed_to_create_file`.
- **Download queue that goes on by itself:** `neiro.downloads.DownloadQueue` keeps the user's pause, why each chapter
  failed (those stay in the queue as ERROR until the user retries them) and which may use mobile data; `QueueWork` is what `DownloadWorker.doWork` runs, in place of Mihon's body and its
  `networkIssue` (the work has a network constraint, and one that has to wait ends and starts again). Touch points:
  - `Downloader`, with a `neiroQueue` parameter: `neiroQueue.follow` ends the restore in `init`; `hold` and `failed` are
    ours, the latter in place of `onError` and `stopIfCurrent` in `launchDownloadJob`; `neiroQueue.failed` runs before each
    `status = ERROR` in `downloadChapter`, whose block for too little space throws a `QueueWaitException`; `startLocked`
    takes `neiroQueue.toRun` and stops at none, where `editQueue` then calls `stopLocked`; `updateQueue` leaves failed
    chapters as they are; the two picks of chapters in `launchDownloaderJob` and `launchSourceJob` and
    `areAllDownloadsFinished` ask `neiroQueue.mayRun`; `endedJobs` has `launchSourceJob` look for a chapter again when a job ends;
    `stopIfFinished` isn't cancelled; `queueChapters` starts a queue of nothing but failed ones, asks `adding`, waits
    for the restore as `updateQueue` does, and reads `wasEmpty` as it adds, under the lock; `launchDownloadJob` calls
    `downloadChapter` in `neiroQueue.trying`, which runs it again when the connection broke; `stopLocked` puts chapters
    back as QUEUE, not ERROR; `removeFromQueue(manga)` is an `editQueue`, or the downloader never ends without its last chapter.
    `stopAndRemove` is ours: what `SeriesFiles.delete` takes from the queue, waiting for `downloaderJob` to end, which else
    still writes a `_tmp` folder where the files have just gone. `archiveChapter` lists the pages first, with
    `neiro.downloads.listed`, and stops when it can't: `UniFile.listFiles` has no files for a listing that failed, and the
    pages went for an empty archive. Whatever of ours deletes by what a folder holds asks `listed` or `MoveFs.list` too.
  - `DownloadManager`, with the same parameter: `startDownloads` leaves a paused queue alone, `startDownloadNow` ends the
    pause, and `queueStatus`, `downloadFailures`, `resumeDownloads`, `retryDownloads`, `useMobileData`, `stopMobileData`,
    `goOn`, `staysQueued` and `holdForMove` are ours; `pauseDownloads` and `clearQueue` wait for the restore, and the latter ends the pause.
  - `DownloadWorker.start` makes its work in `request`, with a linear backoff and a tag when it is for Wi-Fi.
  - `ReaderViewModel.cancelQueuedDownloads` leaves a chapter that `staysQueued`.
  - Resume in `DownloadQueueViewModel` and `NotificationReceiver` calls `resumeDownloads`; `MangaViewModel` and
    `UpdatesViewModel` call `retryDownloads` for failed chapters; `LibraryUpdateWorker.doWork`'s `finally` calls `goOn`,
    and so does `DownloadFolderHost` each time the app comes to the front.
  - `MainActivity.neiroIntents` keeps the intent that comes before the pages do, when a notification is tapped after Android
    ended the app: `HandleOnNewIntent` asks for it once it listens, and `neiro.app.OnIntent` is for Neiro's own hosts.
- **What the download queue waits for, and what failed:** `neiro.downloads.QueueSights` has what the app shows of the queue,
  `QueueNotes` when its two notifications come and go, `QueueNotifications` how they look (with `QueueReceiver` in the
  manifest). Touch points:
  - `DownloadQueueViewModel.state` is a `QueuePage`, which is the list of Mihon's sections without the failed chapters;
    `isDownloaderRunning` went and `retry` is ours.
  - `DownloadQueueScreen`: `topBar = withQueueLine(...)`, the button goes by `goesOn`, the menu by `isBlank`, Sort by
    whether there are sections, and `rememberFailedChapters` goes with the list. The view model is a parameter for the
    pictures.
  - `DownloadQueueList`: `failed?.over(this)` and `failed?.after(this)` round the sections, `isStill` on the progress
    line, and `animateItemModifier = failed?.moving ?: Modifier.animateItem()` on both `ReorderableItem`s, or what is under
    the failed chapters moves twice as those unfold. Its keys stay strings. The heading's `DragHandle` is in a `Box` with
    `besideHeading()`.
  - `Downloader`: no `notifier.onError` any more, `DownloadQueue.failed` notifies; `sayPaused` in place of
    `notifier.onPaused`; what leaves the queue is NOT_DOWNLOADED also when it had failed.
  - `DownloadManager.downloadChapters` has `isAsked`, false for downloads ahead in `ReaderViewModel` and for new chapters
    in `MangaViewModel`; it, `startDownloadNow` and `retryDownloads` end with `neiroQueue.asked`.
  - `MoreScreen`: `queueRow` in place of the queue's row. `ChapterDownloadIndicator` passes a `chapterId` on.
- **Invalid backup reason:** `RestoreBackupViewModel.validate` builds its `InvalidRestore` message with
  `neiro.backup.BackupErrors.reported(e, uri)` instead of `e.message`, so the restore screen shows the reader's reason
  under "Backup file is corrupted" and the error is logged with its causes.
- **Subcategories:** a category nested under another is a row of `neiro_category_parent` (`NeiroTables.CategoryParent`,
  both columns `Ref.Category`, so a nesting goes with either category and a reused category id inherits nothing),
  read and written through `neiro.category.CategoryParents` (one level, never the default category). Backups carry the
  parent's name in `BackupCategory.neiroParent` (proto 9300):
  `CategoriesBackupCreator` gains a `neiroCategories: neiro.category.CategoryBackup` constructor parameter and
  `.also { neiroCategories.fill(it) }` after its `map(backupCategoryMapper)`; `CategoriesRestorer` gains the same
  parameter and `neiroCategories.restore(backupCategories)` as its last line (after Mihon created or matched the
  categories by name; a category that already has a parent keeps it). Categories settings: `CategoryScreen.kt`'s
  `CategoryContent` starts
  with `if (neiro.category.categoryList(...)) return`: the list as the hierarchy (a parent and its children share one
  card, `neiro.category.NestedCategoryRow` in place of Mihon's `CategoryListItem`, so diff that file after a merge), the
  drag handle also dragging sideways to nest or un-nest, accessibility actions Nest / Un-nest. A drop is stored in one
  transaction (`CategoryParents.store`): nestings, then Mihon's category `order` arranged so each child follows its
  parent, so Mihon's lists show the same order; a restore arranges it too. Mihon's
  `onChangeOrder` goes unused. The drop rules are pure (`neiro.category.CategoryTree`, tested). Strings
  `neiro_category_nest`, `neiro_category_unnest`.
- **Library view menu:** long-pressing a view's word opens
  `neiro.library.ViewMenu`: Update category (All: library), Open random, Library updates (Default, Include, Exclude; not
  on All), Rename and Delete (Mihon's `RenameCategory`, `DeleteCategory` and their
  `CategoryRenameDialog`/`CategoryDeleteDialog`).
  Library updates writes Mihon's `updateCategories` / `updateCategoriesExclude`, the sets Mihon's Global update
  categories screen shows, and the worker reads them as Mihon does: a subcategory is a category like any other, no
  inheritance from its parent. Hooks in `LibraryUpdateWorker`: `doWork`'s
  `UpdateRuns.track` (Library updates below) runs `neiro.library.LibraryUpdateProgress.track`,
  `withUpdateNotification` ends with `neiro.library.LibraryUpdateProgress.done(manga.id)` after `completed += 1`, and
  `updateChapterList`'s "not in library" skip is `return@forEach neiro.library.LibraryUpdateProgress.done(manga.id)`.
  Strings `neiro_view_*`.
- **Library updates:** `neiro.updates` keeps what each library update did with each series: `neiro_update_run` (the
  last 10), `neiro_update_result` (a run's series) and `neiro_update_last` (each series' latest result and how often in
  a row it failed), written by `UpdateStore`, none of it in backups. `UpdateRuns` follows Mihon's job and starts one for
  a retry or the rest of a stopped one (`neiro_run` in the job's
  input). The two library filter settings (`pref_neiro_filter_update_*`) do go in backups.
  Screens: `LibraryUpdatesRoute`, `UpdateHistoryRoute`, `UpdateRunRoute` (`NeiroEntries`).
  Hooks in `LibraryUpdateWorker`, all on `UpdateRuns.instance`: `doWork` runs `updateChapterList()` inside `track`;
  `addMangaToQueue` starts with `resumed(...)`, returning with its queue, and calls `started(...)` after the queue size
  warning; `updateChapterList` calls `checked(...)` after `updateManga` and `failed(...)` after `failedUpdates.add`, and
  its error notification counts `failures(...)`, without Mihon's error file (`writeErrorFile` stays, unused); `stop` starts
  with `cancelling()`; `startNow` gains `run: Long? = null` and its `workDataOf` entry; `TAG` and the `WORK_NAME_*`
  are `internal`. `LibraryUpdateNotifier`: `progress(...)` first in `showProgressNotification`, `large()` before the
  size warning, and the error notification's intent is `UpdateNotices.failuresIntent`, which `MainActivity`'s
  `handleIntentAction` opens. The Updates tab's list is `neiro.updates.updatesFeed`
  (chips for grouping and Mihon's filters, `UpdatesHeader`, a card per series and day): `UpdateScreen`'s `PullRefresh`
  content starts with it and returns, so Mihon's list after it (`UpdatesUiItem.kt`) goes unused;
  `UpdatesBottomBar` gives `neiro.selection.Unusable` for four of its actions where Mihon gives null, which
  `neiro.selection` greys, so the others keep their place; `HistoryScreen`'s day headings are
  `neiro.look.SectionHeader`, as New's;
  `UpdatesViewModel`'s `updateItems` goes through `UpdateGrouping.ordered`, so a range selects what is between on screen;
  `LibraryTab`'s message goes through `UpdateNotices` and only when an update runs already (the line over the tabs says the rest); `SettingsLibraryScreen` gains
  `libraryUpdatesPreference()`, `MoreScreen` an `item { neiro.updates.LibraryUpdatesRow() }`; the library filter gains
  `UpdateFilterItems()` (`LibrarySettingsDialog`) and
  `updateFilter` (`LibraryViewModel`). The series page's notice is in Neiro's header; `PreviewSourceHooks` ends it when
  the page's own refresh works (`UpdateMangaFromRemote` passes it whether chapters were fetched). `SkipReason` matches
  Mihon's skip messages by their strings: check them when Mihon
  changes the worker's `when`. Strings `neiro_updates_*`.
- **Locked and hidden views:** a user category's lock is a row of `neiro_category_lock` (`NeiroTables.CategoryLock`,
  `Ref.Category`), set from the view menu's Lock and Hide, one or neither (`neiro.library.ViewLocks`; Hide is a lock
  that also takes the view's tile away). A subcategory is closed while its own lock or its parent's is. Tapping or holding a locked view's
  word asks for the device's lock (`neiro.library.askDeviceLock`: Mihon's prompt and
  `AuthenticatorUtil.AuthenticationCallback`) and opens it until the process' ON_STOP (`neiro.app.NeiroStartup`'s
  observer) or a tap on its mark closes it again (`OpenedMark`; All's closes every one). Hidden views show after the
  lock from "Show hidden" (`ShowHiddenItem`: under Tabs in the filter sheet's Display, one line at the end of
  `LibrarySettingsDialog`'s `DisplayPage`, which is internal for the pictures; at the foot of the Categories sheet; in
  All's menu), from Neiro settings, and by holding All, or Library while it lists a single view (`ViewUnlocker`).
  "Show hidden" is there whether any are or not: only the lock tells. While closed, a view's series are out of sight everywhere: a series in any closed view stays hidden wherever else
  it is. `ViewLocks.publish` (started by `NeiroStartup`) writes the hidden series ids to `neiro.library.HiddenSeries`
  in `domain` (so the widgets reach it), whose flows wait for the first publish. Hooks, one each: `LibraryViewModel`'s
  favourites read `HiddenSeries.library(getLibraryManga.subscribe())` inside its `SeriesLists.counts.library`
  hook; `UpdatesViewModel`'s `getUpdates.subscribe(...)` gains `.let(HiddenSeries::updates)`; `WidgetManager` and
  `BaseUpdatesGridGlanceWidget` gain `.let(HiddenSeries::widgetUpdates)` (every locked view's series, open or not: the
  widget outlives the session); `HistoryViewModel`'s `getHistory.subscribe` gains
  `.let(HiddenSeries::history)` and its `getNextChapter` (History's resume)
  `?.takeUnless { HiddenSeries.awaitIsHidden(...) }`;
  hidden series are left out of a source's lists by source and url (`HiddenSeries.hiddenKeys`, published with the
  ids): `BrowseSourceViewModel`'s pager flow gains `.let(neiro.library.HiddenListings::paging)` after `cachedIn` (the
  loaded pages filtered again on each lock change, not fetched), and `SearchViewModel` gains a
  `neiro.library.HiddenSearchResults(viewModelScope, state)` property and `.let { neiroHidden.visible(source.id, it) }`
  after `networkToLocalManga` (it keeps each source's answer and filters it again on each lock change), and
  `GlobalSearchCardRow`'s `items(titles)` gains a key (source and url), so a card that leaves takes its title with it
  (its `getManga` state is per position otherwise); Neiro's related
  titles row and sheet filter the same way; `GetDuplicateLibraryManga` drops hidden series
  (`.let { HiddenSeries.awaitVisible(it) { ... } }`, the duplicate dialogs);
  `LibraryUpdateNotifier.showProgressNotification` lists `HiddenSeries.notifiable(manga)`, and `LibraryUpdateWorker`
  hands `showUpdateNotifications` `HiddenSeries.awaitNotifiable(newUpdates)` (series of every locked view, open or
  not: notifications outlive the session). Neiro's own: views (`LibraryViews.of`: hidden ones dropped; a closed view
  shown goes back to the first with a tile that isn't closed), the
  sheet of all views and its counts. Backups: `BackupCategory.neiroLock` (9302: 1 locked, 2 hidden), restored by
  name; a restore never takes a lock off. Strings `neiro_view_lock*`, `neiro_view_hide`, `neiro_view_hidden`,
  `neiro_view_reveal`, `neiro_view_show_hidden`; icon `lock_open` added.
  Every check waits up to 10 s for the locks and counts every series as hidden until they are read (`isHidden`
  and `isLocked` without waiting); a failed read of the locks or memberships keeps the last state, is logged and
  retried. Keeping locked views closed everywhere: `CategoryViewModel`'s `getCategories.subscribe()` is wrapped in
  `neiro.library.ViewLocks.instance.openCategories(...)` (More > Categories leaves closed views out; Neiro's
  `categoryList` puts their rows back in place on a save, `CategoryTree.withHidden`) and its `deleteCategory` starts
  with `ViewLocks.instance.carryLock(categoryId)`, as the view menu's Delete does: a deleted locked parent's lock moves
  to its children. `ChangeCategoryDialog`'s `remember { mutableStateOf(...) }` is a `retain` (ticks outlive a turn of the screen) and filters through
  `ViewLocks.openChoices(initialSelection)` (closed views aren't offered; a shown series has none, so
  `setMangaCategories` drops nothing). `UpcomingViewModel` and `MigrateMangaViewModel` gain
  `.let(HiddenSeries::manga)`; `MigrateSourceViewModel`'s `getSourcesWithFavoriteCount.subscribe()` gains
  `.let { HiddenSeries.sourceCounts(it) { s -> s.id } }` (Neiro's Browse home counts too). `DownloadQueueViewModel`'s
  `queueState` gains `.let(LockedDownloads::queue)` (also `MoreViewModel`'s, the More tab's "N remaining"), its
  `clearQueue` starts with `if (LockedDownloads.cancelShown(viewModelScope)) return` (Cancel all leaves hidden
  downloads queued) and `reorder` passes `LockedDownloads.inQueue(downloads)` (hidden downloads keep their slots);
  `StatsViewModel` reads `HiddenSeries.awaitVisible(getLibraryManga.await())` and wraps the read time and download
  count in `HiddenStats.readDuration(...)` / `HiddenStats.downloadCount(...)`; `CategoryScreen`'s create and rename
  dialogs get `categories = takenCategoryNames(...)` (a closed view's name is refused as taken, Mihon's message);
  `SettingsDataScreen`'s CSV export reads
  `HiddenSeries.awaitNotifiable(getFavorites.await())`. `DownloadNotifier.onProgressChange` blanks the title for a
  locked series (`|| HiddenSeries.isLocked(...)` on the hide-content check) and `onError` starts with a line that drops
  title, chapter and the Show action for one. `LibraryUpdateWorker`: the Updates badge adds
  `HiddenSeries.counted(manga.id, newChapters.size)`.
  `AppNavGraph`'s `MangaRoute` entry wraps `MangaScreen` in `neiro.library.LockedSeries.Gate` (a hidden series opened
  directly, from a link, shortcut or search result, asks to unlock the views holding it); `MainActivity` composes
  `LockedSeries.PopOnRelock(navigator)` after `MigrationHost()` (a relock over a series some open page shows goes back
  to the start); `ReaderActivity.onCreate` calls `LockedSeries.guardReader(this, viewModel.mangaId)` after the
  incognito block (the reader closes for a hidden series). `SecureActivityDelegateImpl.setSecureScreen` gains
  `.let { neiro.library.ViewLockScreen.secure(activity, it) }` before its `onEach`: while a view is unlocked the recent
  apps screen gets no snapshot (`setRecentsScreenshotEnabled(false)`, Android 13 and later; the window is secure
  before). Strings `neiro_series_unlock`.
- **Series by any name:** `neiro.names`. `SeriesName` compares and finds series by title, other names and tracker ids
  (Try next's duplicates too, no hook); `SearchByName` searches by the other names when nothing found by the title has a
  name of the series, three at most. The library's and the history's own search by other names is Mihon's. Hooks:
  `SearchViewModel`'s `getSearchManga` call is wrapped in `SearchByName.page(state.value.from, query) { ... }` (`from` is only set when
  migrating); `MigrationListViewModel.searchSource` picks its result in `SearchByName.one(manga) { name -> ... }`.
- **Tracking the entry the source names:** `neiro.track.SourceLink`. One line: `TrackInfoDialogHomeScreen`'s `onNewSearch`
  is `neiro.track.linkingFirst(mangaId) { ... }`. A tap on a tracker not linked yet looks the source's id up with the
  tracker's own `id:` search and registers what it gives; where it gives nothing, and for a tracker that is linked,
  the search opens. It knows trackers by Mihon's ids (`TRACKERS`): add new ones there.
- **Tracking sheet:** `neiro.track.TrackInfoDialogHome` and `neiro.track.MatchScreen` (the list below, for one tracker) draw
  it in the looks. The hooks in `TrackInfoDialog.kt` are the import of the first and the line of `entry<TrackerSearchRoute>`.
  Mihon's `TrackInfoDialogHome`, `TrackerSearchScreen` with its view model, and `TrackerSearch` aren't shown: compare them
  after a merge. Like Mihon's, ours animates its size only once `LocalSheetOpened`; `TabbedDialog` has `TabHeights` in place of
  Mihon's `animateContentSize`, which holds no sheet back. One of their menus is used and so internal: `TrackInfoItemMenu`. The dialogs for a status, number, date and
  unlinking are Mihon's.
- **Details from trackers:** `neiro.trackers.TrackerDetails` asks a tracker's site what it says about a series, only when
  called. `canAnswer` says offline whether one can be asked now; `of` gives null for one that wants a login after all, which is
  left out. Each site has a `DetailsSite` of its own beside Mihon's API classes, with own queries (`Neiro*Details.graphql`
  in Mihon's folders, as Apollo has one for each schema). A new tracker needs one in `sites`. The hooks: `interceptor` is `internal`
  instead of `private` in `Bangumi`, `Comick` and `Kavita`, as a second one would renew the token behind the first one's back.
- **Tracking by itself:** `neiro.track.TrackingAnswers` has two answers, each also not asked yet: the trackers the
  library is tracked on (`pref_neiro_track_library`) and whether MangaBaka may be asked (`pref_neiro_match_mangabaka`).
  Beside them stands `asksToTrack` (`pref_neiro_ask_to_track`): whether series ask by themselves on their page.
  `carryOld` makes them of the two settings before 0.21.3.48, at the start (`NeiroStartup`, where `deleteOld` clears
  what that kept) and in one line after `restorePreferences` in `PreferenceRestorer.restoreApp`. `TrackFinder` has the
  rule: any id the source names counts, its own for a tracker is the entry there, and `MangaBakaCatalog` has the others
  by it (`SameSeries` turns down what speaks against the source). `TrackFinder` also drops the source's ids once the
  user linked another entry than one of them. `AutoTracking` links in `AutoTrackingWorker`: what was picked, what the
  user had tracked by its ids, and later ones of a library that is tracked, once read
  or once an update brings an id their source didn't name before (`PreviewSourceHooks`)
  (`failed` has those it couldn't). `MatchedLinks` marks the links MangaBaka gave the id of. It never goes through
  `Tracker.register`: Mihon's `bind` sets an entry on the user's list to Reading. `ListEntry` asks `Tracker.listed`
  first and writes only a new entry; it sets that entry's dates itself, as Mihon does it in `TrackChapter` and `AddTracks` and
  not in `Tracker.update`. `AutoTracking.track` reads the lists of all trackers the series is to go on, once
  each, before it adds to any: a private entry on one makes all new ones private. While one with private entries can't
  be read (no answer, or none from MangaBaka, which would give the id) nothing is added but what he picked
  by a tap. One he is logged out of, or that refuses the login, holds nothing back; an entry known to be private there still counts. `ListChanges` changes an entry as `listed` gives it, never as the app has it: a tracker is sent status, progress, score and dates together. What waits and what MangaBaka said is `Held` in memory,
  and stored every ten seconds of a run. Hooks:
  - `Tracker.listed` (after `refresh`), one override in each tracker: **a new tracker needs one**, writing nothing and
    throwing when the list can't be read, a case in `ListEntryTest`, and its id in `SourceLink.TRACKERS`.
  - `ApolloExtensions.dataOrElse`: `neiro.network.FailedAnswers.check` before its last line, or a GraphQL request that failed
    reads as "not on the list". Above it `checkRefused`, before `onException`: what a tracker turned down (`Refused`) isn't
    tried again, and is shown in its words.
  - `BaseTracker.updateRemote`: `FailedAnswers.pass` first in its `catch`, so `ListChanges` can say which tracker it was.
  - `TrackStatusSelectorViewModel.setStatus`: one line before `setRemoteStatus`, `neiro.track.catchUp`. As from the row under the
    cover, a status that keeps the chapters sends those read here where the list is behind.
  - Mihon's `Tracker.updateWithRefresh` is what all selectors, the date remover and the private switch send through: the
    entry stored here may be older than the list. Mihon reads the list first only for a tracker with volumes, and stops when it can't;
    the others take `neiro.track.asListed` there (one line). One more line: a check the user is told of anyway shows no toast.
  - What Mihon writes wrongly to a list, put right in its own files (tests: `ListEntryTest`, `ReadChapterTest`); keep these in a merge:
    - `TrackChapter.await`: no check against the stored chapter before the request, which may be behind or ahead of the list;
      after `refresh`, a list that is at the chapter and the volume or further is only taken over (progress went back, On hold
      became Reading). Whether it is, Mihon's `hasNewChapter` and `hasNewVolume` say: to a site of whole numbers 10.5 after 10 is nothing new.
    - Volumes: `ListEntry.readList` takes the total along, `ListEntry.add` and `ListChanges.catchUp` send none of their own.
    - `AnilistApi` and `MyAnimeListApi`: `neiro.track.SiteDates` knows the dates the site gave, and only one changed here is
      sent (a year alone was lost or became 1 January). So `$startedAt` and `$completedAt` in `AniListUpdateManga.graphql`
      aren't required. An entry it doesn't know yet is sent with its dates, those it has none of too.
      `AnilistUtils.toTrack` reads a year alone as 1 January, as `MyAnimeListApi.parseDate` does (test: `AnilistApiTest`): read
      as none, the day of the next chapter took its place on the list.
    - `TrackChapter.setReadingDates` and `BaseTracker.setRemoteLastChapterRead`: a finish date that is there isn't replaced
      (tests: `TrackChapterTest`, `BaseTrackerTest`). `TrackChapter.await` has a `readAt` for `ReadMarks`, whose marks may
      be finished a start of the app later.
    - `MyAnimeList.refresh` throws instead of adding an entry that was taken off the list on the site.
    - `MUListItem.copyTo`: a wish-list entry has chapter 0 only where the site says 1, which it gives each new one; more is kept.
    - `HikkaApi.addUserManga`: its PUT replaces the whole entry. Mihon sends the note and the volumes back as `getRead` gives them,
      ours the dates not changed here (`SiteDates`, asked before `getRead`, which makes the site's the known ones).
    - `ApolloExtensions.dataOrElse` by `checkRefused`: AniList's 400 "Invalid token" is a 401, a login to be made again.
  - `BangumiApi.statusLibManga` keeps `private`; `MangaUpdatesApi.getSeriesRating` throws when the rating couldn't be read
    (the next update would delete it).
  - Triggers: `onRead` last in `ReaderViewModel.writeChapterProgress` (`autoTracking` in its constructor), `onAdded` in
    `UpdateManga.awaitUpdateFavorite` and in `BrowseSourceViewModel.changeMangaFavorite`, which doesn't go through it (adding
    many at once must not call it), `onUnlinked` in `TrackerRemoveViewModel.unregisterTracking`, `onMigrated` in
    `TakesAlong`. Marks come through `ReadMarks`.
  Series settings, so in backups: the trackers a series is kept off (`SeriesSettings.TRACKERS_UNLINKED`; "all" after Undo,
  Remove tracking or unlinking the last one; "public" after Track privately, for all without private entries, also those he
  logs in to later), what was asked about it (`TRACKING_ASKED`: the ids
  of the trackers, "none" after None of these, "shown" from 0.21.3.48 and 49, which counts for matches by name only), the score he picked (`TRACKING_SCORE`) and the matched links
  (`TRACKERS_MATCHED`, as "tracker:entry").
- **Scan library:** `neiro.track.LibraryScan`, run by `ScanWorker`, after the user's tap or his yes to tracking the library
  or to MangaBaka. It goes through the started series that can go on a tracker they aren't on, in three steps: `ScanSources`
  has their sources name ids, `AutoTracking.follow` follows ids, and `TitleLookup` has MangaBaka look for the rest by title.
  Which series those are is settled when it begins, so its total never grows. A match by title is only to be checked,
  and without a tick an id only makes a series ready.
  What the user skipped or took off (`TrackFinder.leftOutAs`) is only listed, never gone through, but behind a door. What he does on a series'
  page is told to `ScanStore` at once (`keptOff`, `noneOf`), and an entry he picked is left to that
  (`AutoTracking.pickedOn`), so that scan and popup never have the same thing. `asksToTrack` is only for the popup.
  - `ScanStore` has where each series is (`neiro_scan_series`) and what was linked by itself (`neiro_scan_tracker`, for 30
    days, 500 series), also outside a scan; not in backups. A scan goes on from there once the app is opened. The queries
    name columns of `manga` and `manga_track`: check them when a Mihon migration renames any (`ScanStoreTest`).
  - Undo is `AutoTracking.takeBack`, on a series' page (`undo`) as on the Track page (`undoTracked`): it only takes an entry
    off the list that it was put on then, on the same account, and that he neither read on in nor changed since (`Added`). Else
    only the link goes, and nothing is ever written to an entry. What he tracks of a series the last scan left to him
    (`ScanStore.isLeftToUser`) can be undone too. What he picked (`Pick.account`) isn't put on another account's list either:
    from Ready or Check it is offered again.
  - What was found by title waits in Check. `TrackPageModel.answer` has the ticked ones tracked as an entry he picked
    (`Pick.isKept`, so it can be undone and is seen on the page until it is linked) and settles the others as none of these.
    `CheckRows` only shows as many as fit, and `CheckSight` says which of those the button takes: those he had a second to
    look at. What couldn't be linked is under Not tracked; with a new login it goes on by itself (`AutoTracking.renewed`).
  - The page (`TrackPageRoute`, from the line, the settings and Scan): `TrackPageModel` puts scan, results and what is being
    done together, `TrackLists` makes each `TrackTab`'s rows of it, both off the main thread, and `TrackPage` and `TrackRow`
    draw them. A finger on the list, or being further down, keeps new rows out of Tracked; under Not tracked they come in at
    the end. `RowMoves` drops a tap on rows that only just moved.
  - `ScanSources` has Mihon's `UpdateMangaFromRemote` fetch the details, with `updateDetails` as Mihon's own refresh, so titles
    and custom covers stay by Mihon's rules. A source that never named an id is asked for one series. A 429 or three failures
    in a row leave the source alone. `neiro_source_asked` (`SourceAsked`, not in backups) has the series whose details came
    without an id from a source that named one for another; `PreviewSourceHooks` writes it after each fetch, so neither a
    library update, the series' page (`TitleLookup.askSource`) nor a scan has them asked again. `MigratorStore.move` takes out
    a series that gets another source.
  - What MangaBaka answered to a title is in `neiro_title_match` for 30 days, what it answered to an id in `TrackFinder`.
  - What he wants to pick from himself (`LibraryScan.open`) is a `TrackDoor` for a `TrackScope`: a category, from
    `ViewMenu`; a selection, from `seriesActions` (`onTrackClicked` of `LibraryBottomActionMenu`, one line in `LibraryTab`'s
    call); or the library, from the question after a login. `trackDoor()` gives what opens one. It has what isn't started, and
    what he left out before (`TrackFinder.readyAgain`). Those series (`neiro_scan_series.door`) are never tracked by
    themselves, ticked or not, by a look at their page or by what else finds their ids (`ScanStore.isAwaited`): they are Ready
    until `TrackPageModel.trackReady`, or until he reads a chapter, which tracks them where the library is, as any other.
    One that can go nowhere any more is under Not tracked with its reason (`ScanStore.leadsNowhere`).
  - `TrackFinder.open` alone says where a series may go right now (locked, incognito, left out, private): Check, Ready, Retry,
    the page's Track and what goes by itself all ask it when they are about to, never what a row or the scan knew before.
    What waits is asked about again when it is linked (`AutoTracking.barred` for what he picked, `wanted` for what he had
    tracked by its ids): it doesn't go to another account, nor once the series is in incognito or locked, unless it was when
    he tapped Track on its own page. From Ready or Check it is offered again; on its page he is told.
  - `ReadyChoices` has what he unticked in Ready and Check, the trackers he turned off there and Track privately, for both
    lists: in a preference, not in backups, until he has a series tracked or a scan of it begins that he asked for. Reading
    goes by it too. Unreadable, all are unticked and private. Trackers off or Track privately hold for what he taps: when a
    scan begins by itself, what then waits in Ready and Check is left to him as behind a door (`ScanStore.hold`).
  - There is one scan: a door opened while one runs has its series go first in that.
    `ReadyTab.kt` draws the list and what the trackers are picked in.
  - The line over the tabs is `Need.Unlinked` (`Untracked`, until answered once), then `Need.Scan`.
- **Settings, Tracking:** `neiro.track.TrackingSettings` draws Mihon's page: an override of `Content` in
  `SettingsTrackingScreen` (a copy of `SearchableSettings.Content`, to compare after a merge, with Continue at its foot and
  its own Back while something is to be asked), and one line first in its list, `trackingPreferences()`, the two
  answers, Ask to track and Scan library.
  The questions are `TrackingQuestions.kt`, on setup's page. A scan and "Tracking, Set up" are `Need`s
  (`neiro.setup.Needs`), said over the tabs.
- **Tracking on the series page:** `neiro.track.SeriesTracking`, one for each page from `SeriesTrackings`, has all the
  page shows (`TrackState`) and does (Track, Undo, Remove tracking, one status or score for all trackers by
  `ListChanges`). `TitleLookup` has MangaBaka look for a series without an id by its title, `MatchList` is the list to
  pick from, whose answer to the series' title the row takes over. A new tracker's words for a status go into `ListStatus`. `PageTracking` is that and what is open,
  `UnderCover` the row under the cover, one line in every state (`RowParts` says what goes first when it is narrow),
  `TrackPopups.kt` what unfolds from it (`TrackPopup`; a `Question` may come by itself: `TrackState.asks` has which,
  `SeriesTracking.unasked` for which trackers, `AskMoment` whether the page is still for it, and it counts for each
  tracker once it was seen for a second or answered), `MatchSheet.kt` the list, `HoldToTrack` the menu with Track privately on what tracks (`Tracker.supportsPrivateTracking`). `TrackingOnPage` starts it once the
  page has opened, the only place that may: until then the page keeps the row's room and reads nothing. What unfolds
  goes through `ListUnfolds` (`neiro.look`), of which a tablet's pane has its own (`StoryView.across`): it has its room from the
  first frame, and each part of the page under it moves by its own layer until it is open. A page made anew with the popup
  open, as on a turned phone, goes up for it by `TrackSlot.raise`. Hooks: `presentation/manga/MangaScreen.kt` has one
  `TrackMessages` line (what a tracker refused) and `story.view.touches.on` on both lists: the popup opens by itself
  only on a page nobody touched, and a tap there closes an open one (`TapBeside` has what else the tap does). `ui/manga/MangaScreen.kt` waits for `isStoryKnown` with its loading check, or the row
  would push the page. `UpdateMangaFromRemote` has one `SourceLink.keepIds` line: an update without details still stores
  the source's tracker ids. After `awaitUpdateFromSource` stands `previewHooks.onDetails(manga)`: a new id is told, or that
  there is none, whatever becomes of the chapters. Before `syncChaptersWithSource`, `isAsGiven`: asked for details alone, many
  sources give back the chapters they were handed, which Mihon would take as what the source lists now. Others fetch
  the list anyway; that one is stored as in Mihon. The chapters handed over are `NotOnSource.listed`, without those kept
  that aren't on the source, as a source may add new ones to them.
- **Library by score, ages and original language:** `neiro.library.DetailFilter`. The sort is a `Score` in `LibrarySort`
  (flag `0b00111000`, the far end from Mihon's next free one, and `NEIRO_SCORE`; Mihon reads both as Alphabetical): five
  lines in `LibrarySortMode.kt`, its count in `LibraryFlagsTest`, one `when` branch in `LibraryViewModel.applySort` and
  three lines in `LibrarySettingsDialog`'s `SortPage`. If Mihon takes the flag, move it with a migration. The filters are
  one line at the end of `FilterPage`; they reach the view model through its `updateFilter`, and are one preference,
  `pref_neiro_filter_details`.
- **Reader renderer library:** `ca.mpreg:webgpuviewer` comes from `gradle/neiro-maven` only (one repository in
  `settings.gradle.kts`, `neiro.webgpuviewer` in the app's dependencies) as 61.5, which wins over Mihon's 61 and loses to
  62. When Mihon moves on: rebase the `neiro` branch of hazptr/webgpuviewer onto that version if it lacks the fixes,
  or drop the folder and both lines, plus `contentBounds` in `ReaderChromePages`' `ProgressPage` and `TransitionPage`,
  which only that build has. So are `WebGpuOptions`, `isSoftware`, `onRenderUnavailable` without a reason, and counting
  Dawn's Null adapter as a failure, which `HighQualityCheck` and `HighQualityFailure` need.
- **High quality reader by default:** `neiro.reader.HighQualityPreference` takes the place of the plain preference in
  `BasePreferences`: while it's not set, `HighQualityCheck` decides, once per system and library version
  (`BuildConfig.WEBGPU_VIEWER`), in a file of its own. The value it finds is never stored, so backups stay Mihon's.
  A driver that ends the app before a first page is drawn turns it off: `WebGpuViewer` and `CoverEffect` have a
  `HighQualityTrial` for it, which needs the library's `onPagePresented`.
- **High quality reader failing:** `neiro.reader.HighQualityFailure`. It never switches by itself: `ReadingMode.toViewer`
  shows its viewer with the message instead (one line), `ReaderActivity.onCreate` has `watch` and `remakeViewer` makes the
  viewer anew, `WebGpuViewer` sets `onRenderUnavailable`, and `ReaderViewModel.updateHistory` skips the history while the
  message shows. `MangaCoverDialog` shows the plain picture then (`useNewRenderer`, `CoverEffect` for its
  `LaunchedEffect`). `HighQualityTest` forces the failures in debug and benchmark builds (`BuildConfig.READER_TESTS`).
- **Automatic reading mode:** `neiro.reader.AutomaticMode` is one more value of Mihon's Default reading mode, on until a
  mode was picked. It has its own preference, `pref_neiro_automatic_reading_mode`; Mihon's int stays the last mode picked,
  which is also what can't be told opens in. A series without its own mode opens by its source's word, the shape of its
  pages (`PageShapes`; kept as the series setting `page_shape`), its tags or its language (`SeriesHints`), in this order.
  `ReaderViewModel` gains an `automaticMode` parameter and `State.automaticMode`, null while the default is a mode, which
  `getMangaReadingMode` and `ReaderSettingsViewModel.readingMode` take for the default. `loadChapter` calls
  `FirstOpening.opened` after the loader: the first time it measures the pages, those on the device before the chapter
  shows, the others as the reader loads them. It holds the chapter until the coroutine `loadChapter` was called in has ended,
  so that has to go on until `viewerChapters` has it. `ReaderActivity`: `AutomaticModeSwitch.watch` makes the viewer anew when the
  mode changed, and the bars get the mode it came to; `ReaderNavigationOverlayState.forget` keeps the tap zones from showing for it. The sheets name it with `modeName` (`ReadingModeSelectDialog`, which
  then lists it with the modes in place of its button, `ReadingModePage`, `WebGpuViewerSettings`), and `SettingsReaderScreen`'s
  first setting is `defaultModeChoice()` with `defaultModes()`. Whatever reads `defaultReadingMode` for a series has to ask
  `AutomaticMode` first; Home does in `neiro.live.PageByPage`.
- **Reader settings in the high quality reader:** in `WebGpuViewer`, the page colors (`imageLut`), side padding
  (`homeScale`), Stretch and Smart fit (`applyFitModeAnchor`), page transitions off (`moveToPage`) and wide pages: rotated
  or split by Mihon's `processPagedImage` and `processStripImage` before decoding (`processed`), the second half an
  `InsertPage` after its page (`splitInto`, `lastHalf`, `PageKey.Reader.isInsert`). The sums are in
  `neiro.reader.HighQualityPages`. `WebGpuViewerContinuous` scrolls as far for a tap as the standard strip.
  `ReaderSettingsViewModel.navigation` gives strips their own tap zones in both readers. `WebGpuViewerSettings` shares
  `PagedWidePagesItems`, `WebtoonWidePagesItems` and `WebtoonSidePaddingItem` with `ReadingModePage`, and
  `SettingsReaderScreen` hides what the reader in use ignores (`isHighQuality`). Mihon's pull request 4195 does most of
  this its own way: once it's in, take that and keep the colors.
- **Cover from a link, copy the cover:** `neiro.covers` (`CoverLink.kt`, `CopyCover.kt`). Hooks: `EditCoverAction.LINK`, the edit
  menu in `MangaCoverDialog` (always opens now: File, Link, and Reset for Mihon's Delete), `MangaCoverViewModel.editCover(HttpUrl)` with
  `network` in its constructor, and `CoverLinkDialog` after `MangaCoverDialog` in `ui/manga/MangaScreen.kt`.
- **Back closes the keyboard first:** `neiro.ui.BackHidesKeyboard()`, one line after `MigrationHost` in `MainActivity`; a sheet with a
  search of its own is another window and needs its own (`FilterSheet`).
- **Cover viewer:** one line in `MangaCoverDialog`'s high quality viewer, `onTap` with `neiro.ui.isBeside`: a tap beside
  the picture closes it, as any tap does in the standard one. `key(state)` round it shows a changed cover at once.
- **Loading page in long strip:** `ReaderChromePages.ProgressPage` reports where its sign is (`contentBounds`), so the
  renderer captures only that; `TransitionPage` does the same for its text. A page is as high as the screen until
  the renderer has measured it, since 61.5: without a height it takes no room, and the first frame would reach all of the chapter
  and load it, also with loading ahead only on Wi-Fi (`LongStripAheadTest`). As pages can come in shorter,
  `WebGpuViewerContinuous.preloadReached` asks again whenever a frame reaches further than the one before. For Mihon too.
- **Cropping a fit height page:** in `WebGpuViewer`, `previewStart` and `rehome(page, keepPan)` place a page again once its
  trim is known, also one the reader has panned. For Mihon too: once it has its own fix, take that.
- **High quality reader as the standard one:** in `WebGpuViewerContinuous`, `onViewport`, `select`, `readerPageFor`, `setChapters` and
  `moveToPage` go through `neiro.reader.StripReading`, so a chapter only opened doesn't mark the one before as read.
  `onViewport` also comes at rest after a zoom (61.5), where it leaves the menu as it is.
  `WebGpuViewer.onLongTap` asks `pageAt` for the page under the finger, which `WebGpuViewerContinuous` overrides; the sums are in
  `neiro.reader.HighQualityReader`.
  `ViewerReaderPage.prev` and `next` ask its `showsTransition`.
  `WebGpuViewerSettings` takes the crop setting of the mode. For Mihon too: once it has its own fixes, take those.
- **First frame of an animation, high quality reader:** `imagedecoder` opens a GIF or an animated WebP only with the whole
  file in. `neiro.reader.FirstFrame` cuts the first frame out as a file of its own, which `WebGpuViewer.showFirstFrame`
  shows until the whole one goes on from it in `decodeInto` (`startStreamDecode`, `decodeReaderPage`). `HttpPageLoader`
  gives every page it loads a `downloadStream` (`streamsPages`, from `ReaderViewModel` through `ChapterLoader`), also the
  ones the viewer hasn't asked for yet; so pages wait for their bytes off the one decoding thread (`decodeStream`), or one
  would hold up the page being read.
- **Smooth long strip on slow devices (standard viewer):** `ImageDecoder.decodeStrips` makes hardware bitmaps
  (`toStrip`), at most 4096 rows each (`MAX_STRIP_SIDE`, Mihon's `MAX_STRIP_WIDTH`), so nothing uploads while a frame
  draws; `WebtoonViewer.extraLayoutSpace` lays pages out 1.5 screens ahead; `WebtoonPageHolder` and `PagerPageHolder`
  import `neiro.reader.PageLoadingView as ReaderProgressIndicator`, a plain view (Mihon's keeps animating on every loaded
  page), with `themeColorScheme` in `TachiyomiTheme.kt` for its colours.
- **A swipe after a stop scrolls on (standard long strip):** in `WebtoonFrame`, `lastTouchStoppedScroll` and `lastDownTime` in
  `dispatchTouchEvent`, and `FlingListener.onScroll` with `WebtoonRecyclerView.cancelDoubleTap`; `flingDetector` without
  long press. For Mihon too: once it has its own fix, take that.
- **One loading sign from the tap to the page:** each look's is a `LoadingMark` (`neiro.look.Loading.kt`, `LineLoadingMark`,
  `CutLoadingMark`; Material's is `LoadingRing`), drawn by the uptime clock, so one goes on where another stopped. The
  hooks, all in `neiro.reader.ReaderLoading.kt`: `ChapterLoading` for `LoadingScreen` (before the
  `if`, as it stays until a page's own sign is drawn or replaced: `ProgressPage.cleanup`) and `SmallLoading` for the dialog's
  `CircularProgressIndicator` in `ReaderActivity`, `SmallLoading` in `ReaderTransitionPage`, `PageLoading` for both
  `CombinedCircularProgressIndicator`s of `ReaderChromePages`' `ProgressPage`, `PageLoadingView` above, which `PagerPageHolder.setImage`
  also makes for a page that is there already. It is in the middle
  of the page everywhere: `STRIP_PROGRESS_TOP_FRACTION` and the top margin in `WebtoonPageHolder.createProgressIndicator`
  are 0. `ReaderProgressIndicator.kt` and `CombinedCircularProgressIndicator` are unused.
- **Download ahead:** `ReaderViewModel.downloadNextChapters` runs once per opened chapter (`downloadedAheadFor`).
- **Loading pages ahead:** `HttpPageLoader.loadAround` takes the place of Mihon's `loadByRollingChunked` and
  `rollingChunked`: five pages load at once with no batches to wait for, and turning a page no longer cancels downloads
  further along (`HttpPageLoaderTest`). Only the page a chapter opens on (`openedIndex`) loads alone, until it is
  turned. On a merge that
  changes those two functions, compare what they fix and keep ours if it isn't the same thing.
- **The next chapter's first pages:** once the chapter being read is in, `ReaderViewModel.preloadNextChapterAfter` calls
  `neiro.reader.loadStartOf`, which has the next one's `HttpPageLoader` load its first ten (`loadStart`) through the same
  `plan` as `loadAround`, and stop (`stopStart`) while a page of the one being read is missing. The first
  page loads alone, and one that fails ends it, so a site's check is tried once, as for the page list (`hasFailedAhead`). It
  goes back to the queue instead of showing an error, unless a viewer asked for it (`asked`).
- **Crash logs:** `CrashScreen` and `SettingsAdvancedScreen` open `neiro.settings.crashLogExport` (Save or Share) instead
  of calling `CrashLogUtil.dumpLogs`, which gains `saveTo` and writes `neiro_crash_logs.txt` (`FILE_NAME`).
- **Installed by a store:** `neiro.app.isFromStore`, asked where `updaterEnabled` is, in `MainActivity` and `AboutScreen`: with
  F-Droid or another store as the installer, Neiro doesn't check for updates and About has no row for it.
- **Neiro Next:** the test channel is the `next` build type (`app.neiro.next`, `neiro.app.NextChannel`), declared in Neiro's
  block of `app/build.gradle.kts` and signed like a release. Bump `next` in `neiro.properties`, add a `## Next <number>` section to
  `NEIRO_CHANGES.md` and tag `next-<number>`: the release workflow publishes it as a prerelease. It updates itself from those
  (`neiro.release.NextReleases`), through Mihon's nightly check. Hooks: `AppUpdateChecker` (arguments, tag), `AboutScreen`'s
  version and `ReleaseServiceImpl`'s nightly branch.
- **Baseline profile:** `app/src/main/baselineProfiles/neiro-prof.txt` lists the code of Neiro's screens that phones compile at
  install, next to Mihon's `baseline-prof.txt`, which stays as Mihon ships it. The build merges every file of that folder. It holds
  only what Mihon's doesn't. Make it again when screens changed a lot: build `:app:assembleNonMinifiedFoss`, drive the app through its
  screens in each look, and take what ART's profile (`pm dump-profiles --dump-classes-and-methods`) names. The generator in
  `baseline-profile/` is Mihon's and doesn't know Neiro's screens. Rules for code that is gone are skipped.
- **F-Droid repository:** `.github/workflows/pages.yml` builds it into the site after each release (`fdroid/`,
  `.github/scripts/fdroid-repo.sh`) from the last three releases' APKs, signed with a key of its own (`FDROID_KEYSTORE`).
  Name, texts, icon and pictures there are those of `fastlane/metadata/android/en-US`.
- **Website:** `site/`, published by the same workflow, which puts a hash on each link to `site/assets`. It works without a script;
  `assets/looks.css` has the three looks as variables, and only the pictures of the one that is on load.
  The pictures in `site/assets/app`, `.github/assets` and `fastlane`'s `images/`, and the drawings and fonts of the site, are made outside
  the repo: `python3 src/front.py <this checkout>` in the brand folder. When a feature changes, its line is in the README, the
  store's `full_description.txt` and `site/index.html`.
