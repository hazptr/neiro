# Keeping Neiro on top of Mihon

Neiro is Mihon plus a small set of changes. The goal is that each new Mihon version merges with few or
no conflicts, so the rules below keep Neiro's changes out of the files Mihon edits most.

## Updating to a new Mihon version

```sh
scripts/sync-mihon.sh v0.22.0     # or: scripts/sync-mihon.sh main
```

The script merges Mihon into the current branch (merging, not rebasing, so history and release tags stay
intact) and, when Mihon's version changed, resets `neiro.properties` to `release=1`. The **Mihon drift**
workflow test-merges Mihon's main branch every week and lists the files that would conflict, so a
conflict shows up before a release is cut.

After the merge:

1. Build and test: `./gradlew spotlessCheck testDebugUnitTest assembleRelease -Pdist=github`, and
   `scripts/check-backup-compat.sh`.
2. On a device, open a chapter with background music: it plays, the mute and repeat buttons appear in
   the reader menu, a downloaded chapter plays offline, and the extension store shows the music badge.
3. Compare the release APK's permissions with the last release
   (`aapt2 dump badging <apk> | grep uses-permission`). Any new permission, network call or stored data
   has to go into the privacy policy (`site/privacy/index.html`).
4. Diff `MangaInfoHeader.kt` and the blocks of `MangaScreen.kt` that Neiro replaced (the phone list's info box,
   action row and description items, the tablet's first column) across the merge
   (`git diff <old mihon> <new mihon> -- <file>`), and port anything new into `neiro.preview.Series*`. Those
   Mihon components are unused now, so their changes merge without a conflict and would never show.
5. Add a section for the new version to `NEIRO_CHANGES.md` and tag `v<mihon version>.<release>`.

## Rules for Neiro changes

- **Put code in Neiro's own files.** Features live under `app/src/main/java/neiro/` (for example
  `neiro.bgm.ChapterAudioSupport`, `neiro.bgm.ReaderBgmController`). Mihon's files only get short hooks
  that call into them: a constructor parameter, one call, one line in a `when`.
- **Don't delete Mihon's code or files.** Stop calling it instead. A deleted file conflicts every time
  Mihon edits it; an unused one never does. The exceptions are files that would put Mihon's name on
  Neiro's repo or app (the funding file, issue templates, Mihon's Firebase config).
- **Don't rewrite Mihon's lines when a separate one will do.** Neiro's package name and version are set in
  one block at the end of `app/build.gradle.kts`, derived from Mihon's untouched `versionCode` and
  `versionName` lines plus `neiro.properties`. Neiro's dependencies are in `gradle/neiro.versions.toml`,
  not Mihon's catalog.
- **Use Neiro's own copies of whole files Mihon also has.** Neiro's README, CONTRIBUTING and CODE_OF_CONDUCT are in `.github/`
  (GitHub shows them ahead of the root ones), and Neiro's release workflow is `neiro-release.yml`; Mihon's own
  workflows only run in Mihon's repository.
- **Backups stay Mihon's.** A Neiro backup has to restore in Mihon and a Mihon one in Neiro, so Mihon's backup
  fields are never removed, renumbered or retyped, and Neiro's own fields take numbers from 9000 up, clear of
  Mihon's future ones, a block of 100 per feature. In use: 9100 BackupManga.neiroPreview (read-only), 9200
  BackupManga.neiroKeptChapters, 9400 BackupManga.neiroUploadPicks, 9300 BackupCategory.neiroParent (9302 neiroLock; 9301 was the category's picture, not to be used again). Neiro's settings travel as ordinary preferences under `pref_neiro_*` keys.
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
  `HttpPageLoader`, `DownloadPageLoader`, `Downloader`; Mihon's `Page.musicKey`, `SChapter.hasMusic` and
  `HttpSource.musicRequest`, plus Neiro's public `getMusicRequest` next to it (`source-api`), and the
  `ReaderPage.name` field. `ReaderViewModel.onPageSelected` passes the page to the music only for pager modes or the
  high quality renderer (`if (ReadingMode.isPagerType(getMangaReadingMode()) || ...highQualityRenderer.get())`), since
  the long strip reports its top page from `WebtoonViewer.onScrolled` instead; `ReaderActivity` draws
  `ReaderBgmOverlay` after `AppBars` and pauses/resumes the music in `onPause`/`onResume`. Tracks are keyed (cache, download sidecar) by the music key, and the request is built by the
  source each time the cache goes upstream (`neiro.bgm.MusicDataSource`); a downloaded chapter's pages carry the stored
  file in `musicKey` instead; the preferences and their settings rows; the `bgm_*`, `pref_bgm_*`, `action_bgm_*` and `extension_has_audio`
  strings in `i18n/src/commonMain/moko-resources/base/strings.xml`.
- **Music pane anchor:** one `.readerBgmBarAnchor()` on the top bar's modifier in `ReaderAppBars`, so the pane
  under it follows the bar's real position (`neiro.bgm.ReaderBgmBarAnchor`).
- **Extension music badge:** `Extension.hasAudio`, read in `ExtensionLoader` and from the store index's
  `Extension.audio` (field 601) in `NetworkExtensionStore`, drawn by `ExtensionIcon` through `neiro.ui.AudioBadgeBox`.
- **Identity:** the end of `app/build.gradle.kts`, the launcher icons and logo drawables, `app_name`,
  the `neiro://add-repo` deep link, the updater's repository, the About screen's privacy item
  and one `neiro.settings.AboutLinks()` item after it (website, Discord, GitHub; Mihon's link row is removed).
- **Splash:** `MainActivity`'s theme in `AndroidManifest.xml` is `Theme.Neiro.SplashScreen` (`values/neiro_splash.xml`),
  and one `neiro.app.NeiroSplash.letBrushFinish` call right after Mihon's `setSplashScreenExitAnimation` in
  `MainActivity`, which holds the first frame on Android 12+ until the brush is written. Neiro sets no exit listener
  there, like Mihon: the system fades the splash out itself. The theme is based on Mihon's `Theme.Tachiyomi.SplashScreen` (`themes.xml`): diff the two after
  each Mihon merge, and check the hook still sits after Mihon's call. Generated from `scripts/brush/brush.json`, so rerun the scripts instead of editing:
  `brush_icon.py` writes the launcher icon layers (main and debug) and `ic_mihon.xml`, and an `icon.svg` for
  `.github/assets/` and `site/assets/`; `brush_splash.py` writes `drawable/neiro_splash.xml`, `neiro_splash_still.xml`
  and the four `values*/neiro_splash.xml`.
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
  `DatabaseBindingsTest` tests open the database through that binding, from Mihon's schema 22 too).
- **Startup:** `neiro.app.NeiroStartup`, called from `App` (`clearStalePageLists`, and `onCreate`: it moves Neiro's old
  1.7 store and content rating limit into Mihon's, see the preview API below, loads the series settings in the
  background and, when the app goes to the background, waits briefly for their queued writes if there are any).
- **Related titles:** an entry of the series page's menu (`neiro.related.neiroMangaOverflowActions()`), and the `action_related_titles`, `related_titles_more_like_this` and `related_titles_suggested`
  strings. The entry reads the series from the screen's existing `MangaViewModel` (androidx default key) and the
  extension's related titles API by reflection (`neiro.related.RelatedTitlesSupport`), so source-api stays Mihon's. If
  Mihon ever creates that view model with a key, the entry disappears without a build error: check it after each Mihon
  merge. The series page's "More like this" row (`neiro.related.SeriesRelatedRow`) uses
  the same reflection and its own `SeriesRelatedViewModel`; `neiro.related.RelatedTitlesStore` keeps each series'
  related titles as links to `manga` rows in `NeiroTables.RelatedSection` and `RelatedTitle` (a section goes with
  its series, its links with it and with their entries; reads also match each link's source and url, so an entry moved
  in place counts as gone; a cache: a new version of either recreates that table, and setup sweeps the links of a
  renewed section table), and the `related_titles_more_like_this_count` string. It fetches when a series page opens with nothing stored and after a
  pull to refresh, which the privacy policy says. The row and the entry open `neiro.related.RelatedTitlesSheet` (a
  bottom sheet with a refresh action: the source's list, then one chip per keyword search, each fetched when first
  selected and stored there too; a source whose list comes only with updates refreshes through the screen's
  `MangaViewModel.fetchAllFromSource`, found like the overflow entry finds it), hosted by the header overlay and the tablet info pane. Its grid uses Mihon's `MangaComfortableGridItem`/`MangaCompactGridItem`
  and `InLibraryBadge`, and its long-press copies `BrowseSourceViewModel`'s add/remove (categories, duplicates): keep
  them in step when Mihon changes Browse's.
- **Tests:** one property in Mihon's `configureTest` (build-logic's `Project.kt`) makes JUnit's discovery warnings fail the
  build, as for a `@Test` function that returns a value, which JUnit otherwise leaves out.
- **Suggestions** (`neiro.discover`): no hook of their own. `DiscoverFill` asks for ten series once after a restore or the
  first start with a library, started by `neiroHome`. `PreviewSourceHooks.onUpdate` tells `DiscoverFetch` of each
  update; it stores the related titles of the ten series read last, when they have none, one request at a time and
  under the automatic library update's restrictions. `Discovery` ranks what `RelatedTitlesStore` has, comparing series
  by any of their names and their tracker ids (`SeriesName`), and sends nothing. `TryNext` mixes it with the library's own waiting series for Home and
  keeps the day's order as app state. `DiscoverFetch` also stores the covers of the first twelve after an update, so
  opening Home sends nothing. The titles the user doesn't want are an ordinary preference,
  `pref_neiro_not_interested`, so they are in backups.
- **Chapter uploads:** one upload per chapter by default (`ChapterUploads.Mode`). `SameChapter` says which uploads are one
  chapter, `UploadChoice` which of them shows, `UploadPicks` holds the ones picked by hand (a series setting, in backups as
  `BackupManga.neiroUploadPicks`, proto 9400, with the chapters option), `GroupFacts` what each group has.
  `neiro.uploads.ChapterListFilter` runs first in each `applyFilters` of `ChapterFilter.kt` (one line each; the
  `List<Chapter>` one moves Mihon's `filter` call to the next line) and in `ReaderViewModel.loadChapterList` ahead of
  Mihon's skip filters (keeps the opened chapter). In `MangaViewModel`, `State.Success.listed` holds the list's choice:
  its private `applyFilters` starts with it and gives each `ChapterList.Item` its `others`, and `allChapters` leaves out
  what it hides. The mark on a row, its uploads under it, the group line and hidden chapters are
  `neiro.story`'s (below); `UploadsUi.kt` has the line of one upload and the reader's list of them.
  What handles chapters outside the list asks `neiro.uploads.ShownUploads`, one call each: `SyncChaptersWithSource`'s
  returned new chapters (notifications, automatic downloads), `SetReadStatus.await` (unread goes for every upload),
  `LibraryViewModel`'s download of next chapters, `HistoryViewModel`'s two next chapters, `UpdatesViewModel`'s feed and
  `ReaderViewModel`'s download ahead. `MangaBackupCreator` and `MangaRestorer` call `UploadPickBackup`.
- **Switching uploads in the reader:** `neiro.uploads.ReaderUploads`. `ReaderTopBar` starts its actions with
  `ReaderGroupButton`; `ReaderError` and `ReaderTransitionPage`'s error end with `OtherUploadsButton`; `ReaderActivity`
  draws `ReaderUploadsHost` (the list), makes a new viewer in `setChapters` for `ReaderViewModel.openedChapter` (the old
  one would keep its page), shows its `LoadingScreen` only `if (!hasFailedToOpen())`, and `setInitialChapterError` first
  asks `ReaderUploads.offers`. `ReaderViewModel.openChapter`
  loads the other upload before it lets go of the open one.
- **The reader's chapter list:** `neiro.reader.titleTouch` in place of `ReaderAppBars`' `clickable` round the title:
  holding it opens `ReaderViewModel.chapters`, what next and previous go through, and `openChapter` opens the one picked.
- **Blocked groups and counts:**
  `SyncChaptersWithSource` calls `neiro.uploads.ChapterUploadsSeeder.seed` once the chapter numbers are recognised,
  which adds blocked groups (single names, as `Chapter.scanlators` lists them) to Mihon's per-title excluded scanlators
  the first time a title lists them; Mihon then hides an upload once every group it credits is excluded. The title's groups
  (mode, order, visibility) are set in the chapter sheet (below), which writes Mihon's excluded scanlators through
  `MangaViewModel.setExcludedScanlators`. `MangaViewModel`'s `scanlatorFilterActive` is a lazy, warmed in `state`'s `onEach`. The library's counts go through `neiro.uploads.ChapterListCounts`
  (around `getLibraryManga.subscribe()` in `LibraryViewModel` and `getLibraryManga.await()` in `LibraryUpdateWorker`),
  so the unread badge counts chapters as the series screen lists them; a series is counted again only when it changed. The settings
  (`neiro.uploads.ChapterUploadsPreferences`: group lists as JSON arrays, blocked groups a string set) are on the Neiro
  settings screen, each title's own mode, order and seeded groups are series settings (below); preferred and blocked
  groups each open `neiro.uploads.GroupListScreen` (a Neiro route). `ChapterUploadsLegacyPreferences` moves the
  comma/line separated values of older builds (and older backups) as part of the series settings import (below).
  Downloads in `neiro.migration` are named by `DownloadProvider` from `Chapter.scanlator`, as the `Downloader` does.
  Also the `neiro_uploads_*` strings.
- **Series settings:** a series' own Neiro settings (its chapter upload mode, group order, seeded groups and picked uploads, its
  chapter thumbnails choice, and its chapter language display and hidden languages) are rows of `neiro_series_setting`
  (`NeiroTables.SeriesSetting`), keyed by Mihon's
  `(source_id, remote_url)`, so they go with the series (Clear database included), follow a source migrator's move, and
  stay behind on a Mihon migration to another entry. `neiro.series.SeriesSettings` keeps them in memory for synchronous
  reads (loaded eagerly in the background from `NeiroStartup.onCreate`) and writes through in the background, flushed
  when the app goes to the background; the seeded groups are written at once. Backups carry the whole table as one app
  preference, `pref_neiro_series_settings` (JSON, read from the table; the backup fails when it can't be): one line in
  `BackupCreator.backupAppPreferences` (`.let(neiro.series.SeriesSettingsBackup::withSettings)`, which also drops older
  builds' per-title keys), so it follows the App settings option; a value in a later format is left in the preferences
  for a later build, a setting's value its reader can't read is dropped (`SeriesSettingsImport.readStored`); Mihon
  restores it and writes it into its own backups like any preference, so it survives a round trip through Mihon. Restore
  needs no hook: `SeriesSettings` imports that preference, and the per-title keys of older builds and backups
  (`neiro_uploads_mode_`, `neiro_uploads_group_order_`, `neiro_uploads_order_`, `neiro_uploads_seeded_`,
  `neiro_chapter_thumbnails_` + `<source>_<url>`), whenever one appears and in the load at each start, then removes
  them. Rows whose series isn't in the database are dropped at the first load in a process with no restore running (a
  restore brings the settings before their series, and setup's own sweep doesn't run on a normal open). A change to many
  series at once is `SeriesSettings.update { db -> ... }` (queued after the pending writes; returns once committed, then
  the copy is read again, or dropped for the next read to load when that read fails), never a bare `NeiroDb.execute`:
  plain statements don't move the table's generation, so the copy wouldn't see them.
- **Downloads the source dropped, and migrated ones:** a downloaded chapter the source no longer lists keeps its row,
  marked "Not on source", and a migration brings the downloads that aren't exactly one of the new series' chapters as
  such rows, marked "From <old source>" (`neiro.downloads`; the rules are in the KDoc of `NotOnSource.refresh`,
  `KeptFiles`, `KeptChapters`, `MigratedRows` and `ChapterIdentity`). A kept row whose exact chapter the source lists
  without a download is renamed onto it on a refresh, and the row goes. The records are rows of `neiro_kept_chapter`
  (`NeiroTables.KeptChapter`), keyed by Mihon's `(source_id, remote_url)` and the chapter URL (a hidden record has no
  chapter row), so they go with their series and follow a source migrator's move; every change to them is written in
  one transaction with the chapter rows it goes with. Synchronous readers use `KeptChapters.shown`, a copy read again
  after each commit. Backups carry them per series in `BackupManga.neiroKeptChapters` (proto 9200, only with the
  chapters option): `MangaBackupCreator.backupMangas`' result gains
  `.also { if (options.chapters) neiro.downloads.KeptChapterBackup.fill(mangas, it) }`, and `MangaRestorer.restore`
  gains `val neiroKept = neiro.downloads.KeptChapterBackup.restoring(backupMangas)` after its `LegacyPreviewBackup`
  line (before Mihon's restore: the chapter URLs each series has now) and `neiroKept.restore()` as its last line (after
  the series and their chapters; only for chapters the restore brought, a current record wins, a hidden one isn't added
  where a chapter has its URL). Touch points:
  - `SyncChaptersWithSource`: `val neiroKept = neiro.downloads.NotOnSource.refresh(...)` right after the chapter
    numbers are recognised (before the uploads seeder, the loop and any database write); the loop's
    `if (shouldRenameChapter)` gains `&& !neiroKept.holdsBack(dbChapter, chapter)`; the `removedChapters` line is
    followed by `.let { neiroKept.removed(it, updatedChapters) }`; the `updateFromRemote` call is
    `neiroKept.writing(chapterRepository).updateFromRemote(` (the records in its transaction) and takes
    `removedIds = removedChapters.deletedIds`.
  - `DownloadCache`: `chapterDirNames` (a title's indexed names, null without its folder), `folders` (every indexed
    series folder's names, for the downloads explorer), `rootListed`, `awaitRead` and `awaitIndex` (the index read, or read or built), added
    before `getTotalDownloadCount`'s KDoc; `RootDirectory` gains
    `listed` (last field), set by the renewal job's root `listFiles()` (`.also { updatedRootDir.listed = it != null }`);
    the renewal job calls `NotOnSource.onIndexRebuilt(this@DownloadCache)` after `_isInitializing.emit(false)` (the one
    comparison with disk: kept rows whose file is gone are hidden, hidden ones whose file is back return). A refresh
    decides from the index alone, and deletes no removed row while the index wasn't built from a root listing. The
    init's disk-cache load sets `lastRenew` only `if (diskCache.listed)`, so an index read with `listed = false` (older,
    or built while the folder was missing) is rebuilt on first use.
  - `DownloadManager`: `downloadFromChapterId` skips a kept chapter (one line); `deleteChapters` follows
    `getChaptersToDelete` with `.let { NotOnSource.withMarked(...) }`, takes `NotOnSource.keptDeletes` before the
    delete, finds the files as `kept.dirs ?: provider.findChapterDirs(...)` and calls
    `NotOnSource.onDownloadsDeleted(..., cache::addChapter)` after the cache update; `deleteManga` takes
    `keptDeletes` before (only when `removeQueued`: not `deleteChapters`' cleanup of a folder it emptied) and
    `onDownloadsDeleted` after; `deletePendingChapters` passes
    `NotOnSource.withoutMarked(...)`.
  - `NotOnSource.withoutMarked` also in `Downloader.queueChapters` (after the downloaded filter),
    `DeleteDownload.awaitAll` and `NotificationReceiver.markAsRead` (the `deleteChapters` argument).
  - `ChapterLoader.getPageLoader`: a first `when` branch, a kept chapter reads through `NotOnSource.pageLoader`.
  - `ChapterSort`: the source branch's two lines call `compareSourceOrder` (end of the file), which breaks
    source-order ties by chapter number, then fetch date.
  - `MangaViewModel`: `runChapterDownloadActions`' delete asks first through `NotOnSource.asks` (one line);
    `toggleFavorite`'s snackbar message is `NotOnSource.deleteDownloadsMessage`. `UpdatesViewModel.downloadChapters`:
    the same `asks` line.
  - `ui/manga/MangaScreen`, `UpdatesTab`, `LibraryTab` draw `neiro.downloads.DeleteChaptersDialog`,
    `UpdatesDeleteConfirmationDialog` and `DeleteLibraryMangaDialog` (same arguments plus `manga`/`chapters`,
    `items`, `manga`; Mihon's imports go).
  - `presentation/manga/MangaScreen.kt`: both layouts read `val notOnSource = neiro.downloads.rememberNotOnSource(...)`
    next to `thumbnailsShown` and pass it to `SharedMangaBottomActionMenu` (Download hides and Delete shows for kept
    rows) and `sharedChapterItems` (`rememberChapterRow`'s third argument; the row's `downloadIndicatorEnabled` adds
    `&& neiro.downloads.downloadIndicatorEnabled(...)`). "N downloads hidden" (`neiro.downloads.rememberHiddenDownloads`)
    and the unmatched chips stand over the chapters (`neiro.story`).
  - Neiro files: `ChapterListFilter` (One per chapter prefers a listed upload), `ChapterListCounts` (unread migrated
    rows don't count), `MoveDownloadsToTarget` (a kept chapter's files through `NotOnSource.files`),
    `neiro.preview.ChapterNote` (the label).
  - Strings `neiro_not_on_source*`, `neiro_kept_from`; plurals `neiro_not_on_source_*` and `neiro_downloads_hidden`.
- **Chapter thumbnails:** on by default for every title, library or not; a chapter without one shows none and keeps the
  plain row (no cover fallback). `neiro.thumbnails.ChapterThumbnailPreferences` holds the default
  (`pref_neiro_chapter_thumbnails`, on, a switch on the Neiro settings screen) and each title's own choice (a series
  setting, `chapter_thumbnails` = `shown`/`hidden`, kept only while it differs from the default; older builds'
  `neiro_chapter_thumbnails_<source>_<url>` keys are imported). Mihon's `Manga.CHAPTER_THUMBNAIL_MASK` and
  `LibraryPreferences.displayChapterThumbnail` are no longer read or set. Hooks: `presentation/manga/MangaScreen.kt`'s
  Small and Large impls read `val thumbnailsShown = neiro.thumbnails.rememberChapterThumbnailsShown(state.manga)` once
  and pass it to `sharedChapterItems` (a `thumbnailsShown` parameter), whose chapter row passes `thumbnail =
  neiro.thumbnails.chapterThumbnail(manga, item.chapter, thumbnailsShown)` (one line for Mihon's block, its
  `ChapterThumbnailImage` and `asMangaCover` imports go); the chapter sheet (below) reads and sets the title's choice;
  `MangaViewModel.setCurrentSettingsAsDefault` also calls `neiro.series.setChapterSettingsAsDefault` and
  `resetToDefaultSettings` calls `neiro.series.resetChapterSettings` (thumbnails and chapter languages, below).
  "Set as default" keeps Mihon's meaning: the title's state becomes the default; unticked "apply to existing", library
  titles keep what they show (those without a choice get one pinning the old default), ticked, library titles' choices
  go; titles outside the library keep their choices either way; choices equal to the new default go. It is one
  `SeriesSettings.update` over the library whose last step writes the default with `SharedPreferences.commit()` (the
  same preferences Mihon's `PreferenceStore` reads, so its observers hear of it), so both change in one transaction: a
  failed commit throws and rolls the table back, and the default goes back when the transaction fails; a cancelled
  caller still waits for the outcome. Mihon's `chapterThumbnailRatio` (median of the chapters that have one) still sizes
  the image.
- **Chapter languages:** each title's chapter rows name their language as Name, Code or Hidden, and the title can hide
  languages' chapters (`neiro.preview.ChapterLanguagePreferences`: series settings `chapter_language_display` and
  `chapter_languages_hidden`, the display's default `pref_neiro_chapter_language_display`, set only by "Set as default",
  which works as for thumbnails through the shared `neiro.series.setChoiceAsDefault`). The chapter sheet (below) sets
  both. Hooks: `rememberChapterRow` takes `manga` for the display; `MangaViewModel`'s `filterActive` getter is also true when
  `neiro.uploads.ChapterListFilter.hidesLanguages`. The filter runs inside `neiro.uploads.ChapterListFilter` (before One per
  chapter), so it holds wherever that does, library counts included. The `neiro_chapter_language` string.
- **Chapter sheet:** the series page's chapter settings are one bottom sheet, `neiro.chapters.ChapterSettingsSheet`, in
  place of Mihon's tabbed `ChapterSettingsDialog` (unused; only its menu icons and the line below differ from Mihon):
  Groups, Show chips (Mihon's three filters), Languages, Sort, Display, and a footer with Reset and "Use for all
  series". Its Groups row opens the same sheet with only the Groups section (One per chapter, the group list with
  visibility and drag order), which replaces Mihon's `ScanlatorFilterDialog`. Changes apply at once. Each section is its
  own composable over `ChapterSheetState` and `ChapterSheetActions`; `ChapterSheet` takes the sections to show. Hooks:
  `ui/manga/MangaScreen`'s `Dialog.SettingsSheet` branch calls `ChapterSettingsSheet(viewModel, successState,
  onDismissRequest)`, which sets through `MangaViewModel`'s setters. `MangaViewModel`'s `mangaAndChapters` combines
  `neiro.uploads.ChapterListFilter.settings(mangaId)` too (one flow, one lambda parameter) and carries the snapshot as
  `listFilter`, a field of `MangaAndChapters` and `State.Success` (two lines each); `processedChapters`,
  `scanlatorFilterActive` and `languageFilterActive` filter by it, so a change to the title's languages, uploads mode
  or group order makes a new, unequal state (its `ChapterSettingsDialog` import goes; Mihon's
  `showScanlatorsDialog` and its `ScanlatorFilterDialog` stay as they are, never opened); `ChapterSettingsDialog`'s
  `SetAsDefaultDialog` is `internal` instead of `private`, for the footer. The `neiro_chapters_*`, `neiro_show_only`
  and `neiro_done` strings.
- **Quick chips:** a row of chips at the top of the chapter list (`neiro.chapters.QuickChips`): Language
  opens its section of the chapter sheet, the Show filters cycle in place. Which show, in what order, is
  app-wide (`HomePreferences.quickChips`), chosen in `QuickChipsSheet` from the sheet's Display section or Settings,
  Neiro, Layout. Out of the box only Language shows: the series page has the rest itself. They are drawn by
  `neiro.story` from the sheet's model. Hook: presentation's `MangaScreen` takes a `chapterSheet` (one parameter), which
  `ui/manga/MangaScreen` fills with `neiro.chapters.rememberChapterSheetModel(viewModel, successState)`. The
  `neiro_quick_chips*` strings and the `neiro_chapters_missing` plural.
- **Anime-Planet tracker:** `neiro.track.AnimePlanet` (id 1001, clear of Mihon's numbering) is one more constructor
  parameter and list item after Hikka's in `TrackerManager`, and one `TrackerPreference` after Hikka's in
  `SettingsTrackingScreen`, whose login starts `neiro.track.AnimePlanetLoginActivity` (the site's login page in Mihon's
  `WebViewScreenContent`; declared in `AndroidManifest.xml` after `WebViewActivity`, with the same `configChanges`). Also
  `brand_animeplanet` and the `neiro_animeplanet_*` strings.
- **Browse:** one screen, no tabs (`neiro.browse`). `BrowseTab.Content` starts with `if (neiro.browse.browseHome())
  return` (one line); `browseHome()` draws Neiro's screen and is always true, so Mihon's tabbed content after it is unused
  (`MigrateSourceTab` is drawn by Neiro's own page): port new actions of `SourcesTab` and `ExtensionsTab` into
  `neiro.browse`. `BrowseShowExtensionsEvent` isn't sent: the update notification only opens Browse. Reselecting the Browse tab puts the cursor in Browse's
  search box: `neiro.browse.BrowseHome` collects `TopLevelRoute.Browse.reselectEventKey` itself (no Mihon hook).
  Neiro's screens are Navigation 3 routes (`MigrateSourcesRoute`, `SearchAllRoute` in `neiro.browse.BrowseScreens`,
  and `NeiroSettingsScreen`), registered by one `neiroEntries()` line after `appEntries()` in `MainActivity`'s
  `entryProvider` (`neiro.navigation.NeiroEntries`); a new Neiro screen adds its `entry` there. The screen reads Mihon's
  `SourceRepository` (all installed sources), `ExtensionManager` (loaded, not loaded and the stores' listings, installs
  and uninstalls), `SourcePreferences` (enabled languages, hidden and pinned sources, content warnings) and
  `GetSourcesWithFavoriteCount`'s repository call for library counts (`neiro.browse.BrowseHomeViewModel`); the list
  logic is pure (`neiro.browse.BrowseModel`, tested). The language chips write `SourcePreferences.enabledLanguages`.
  Neiro keeps the pin order (`neiro.browse.BrowsePreferences`, app state), since Mihon keeps pins as a set. Title search
  goes to the first ten shown pins, or with none to the sources of the series read last (Mihon's `GetHistory`), and when
  those answered without a title to every shown source (the All filter; Mihon's search keeps the answers it has). It
  subclasses Mihon's `SearchViewModel` (`neiro.browse.TitleSearchViewModel`, overriding `getEnabledSources` and
  `sortComparator`); `SearchViewModel` has a `resetSearch()` (five lines) that stops the running search and clears its
  results, so a new query or source set searches again. It draws its rows with
  `GlobalSearchResultItem` and `GlobalSearchCardRow`; "Search all" opens `neiro.browse.SearchAllScreen`, which drives
  `GlobalSearchViewModel` and Mihon's `GlobalSearchScreen` composable with the All filter (Mihon's screen starts on
  pinned only). The menu's Migrate is `neiro.browse.MigrateSourcesScreen`, Mihon's `migrateSourceTab()` in a page of its
  own. Get sources is a page drawn by Browse itself (not a screen of its own), so installs started there carry on and
  show in Browse. The disabled extensions (Mihon's `NotLoaded`: untrusted, split by `Reason.Untrusted.isObsolete`, or not
  loadable; content-warning filtered ones aren't listed) count their library series through the source ids Browse saw
  while they loaded (`neiro_browse_extension_sources`, app state); never seen, the count is unknown, so they're not
  "unused" and their Uninstall asks. Pull to refresh is `neiro.preview.SeriesPullRefresh`, the store refresh shows as
  `neiro.ui.RefreshLine` under the search box. The stores menu of Get sources writes `BrowsePreferences.hiddenStores`
  (which stores' extensions are offered).
  Get sources leaves 18+ extensions out of its list unless its 18+ chip is on (`pref_neiro_browse_show_adult_offers`);
  Mihon's content-warning setting still decides whether they're offered at all, and search lists them tagged.
  Strings and plurals `neiro_browse_*`.
- **Automatic extension updates:** `neiro.extension.ExtensionAutoUpdates` updates loaded extensions through Mihon's
  `ExtensionManager.updateExtension` after each store refresh, only where Android won't ask: private copies, the
  private or Shizuku installer, or the package installer on Android 12+ for a package this app installed, while it may install apps (Mihon's
  `PackageInstallerInstaller` already sets `USER_ACTION_NOT_REQUIRED`). Each version is tried once per run, never one
  the installer already has. Hooks: `ExtensionManager.setAvailableExtensions` starts them (one line), `checkForUpdates`
  leaves the same packages out of the update notification (one changed filter line), `ExtensionManager.isInstalling`
  and `ExtensionInstaller.isActive` (one line each) tell whether the installer has a package; the switch is on
  the Neiro settings screen (`pref_neiro_auto_update_extensions`, default on). Browse shows "Updated N extensions".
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
  `SmartSourceSearchEngine` has a `neiroDefaults` property used in `makeSearchAction`; `MigrationListViewModel` copies
  its `appliedName` into `MigratingManga.SearchResult.Success.filteredBy` (one field), which `MigrationListItem` shows
  through `FilteredTitle`.
- **Migration, downloads:** `neiro.migration` takes the old entry's downloads along, without a question. One
  "Downloads" checkbox (`MigrateDownloadsPreferences.downloads`): selected, Migrate moves them and Copy copies them;
  not selected, nothing happens to them. Each download that is exactly one of the new entry's chapters
  (`neiro.downloads.ChapterIdentity`, the rule the chapter refresh's re-upload rename uses too) and has no download
  there goes onto it; every other one goes into the new entry's folder under the name only its own row gives and
  becomes a kept row there, labelled "From <old source>" (`neiro.downloads.MigratedRows`, `MigrationPlan`). The new
  series' group order is seeded from its downloads' groups when it has none (`ChapterUploads.orderFromDownloads`).
  `MigrateMangaDialog`'s flag loop draws `neiro.migration.DownloadsDialogRow(current)` for `REMOVE_DOWNLOAD` instead
  of its checkbox (Mihon's delete flag is no longer shown, and its stored value is ignored);
  `MigrationConfigScreenSheet`'s remove-downloads switch is gone and one `neiro.migration.DownloadsSheetItem()` line
  sits at the end of its data `FlowRow` (a chip next to Mihon's). `MigrateMangaUseCase` takes `MoveDownloadsToTarget`
  as a constructor parameter and has four lines: `val downloadMoves = moveDownloadsToTarget.plan(current, target,
  replace)` right after the target's chapters are fetched (no file work; it refuses a migration of an entry to itself,
  which Mihon's manual search allows, with a plain exception Mihon's catch-all swallows: "Same series, skipped"),
  `moveDownloadsToTarget(downloadMoves)` right before `// Delete downloaded` (a blank line between), and Mihon's
  delete condition changed to `if (downloadMoves.deleteOld && currentSource != null)` (`deleteOld` is always false:
  a file that can't move stays with the old entry), and Mihon's `currentMangaUpdate` taken only
  `.takeIf { replace && !downloadMoves.keepsOld }` (an old entry with downloads that couldn't move stays in the
  library, so they stay in sight). A Local source target gets no downloads (Local reads its own folder). Rows take
  read state, bookmark and progress only with Mihon's Chapters option (`MigrationFlag.CHAPTER`), and use the old URL
  with a `#<old source id>` suffix, a URL no source lists. While files move, the pill shows "Moving downloads ·
  120/400". What happened is said in one result pill ("148 downloads moved")
  when the migration's coroutine ends (a bulk run: one for the run, from its outermost coroutine, found through
  `Job.parent`; the run is marked by `+ neiro.migration.MigrationRun()` on the `launch` in
  `MigrationListViewModel.migrateMangas`), so a later step of Mihon's failing can't swallow it. Migrating also cancels
  the old entry's queued downloads. Two entries sharing one download folder rename the files in place. After the files,
  the move itself makes what Mihon's migration writes after them (`neiro.downloads.MigrationEnd`, made by
  `neiro.migration.MigrationEnds`: Mihon's `currentMangaUpdate` / `targetMangaUpdate` with the flags and notes, and the
  custom cover), carried in the batch's open-journal index entry and made in the transaction that clears it, so a
  cancel at Mihon's `updateManga.awaitAll` or the app stopping mid-move never leaves the moved files with an entry
  outside the library: the recovery after a restart finishes the migration and says "Finished moving N downloads".
  Mihon's own steps still run after it in the process. If Mihon changes what a migration writes after the downloads,
  change `MoveDownloadsToTarget.plan` (which fills `MigrationEnd`) and `MigrationEnds` with it. Every download file move
  goes through one journal per batch (`neiro.downloads.DownloadMoves`, storage in `neiro.migration.SafStorage`; the
  states and their recovery are in its KDoc); what 0.21.3.36 and older left (`.neiro-batch-`, `.neiro-moved-`,
  holders) is settled by `neiro.migration.LegacyLeftovers`. A move holds the folder locks of both series
  (`neiro.migration.DownloadFolders`), which Mihon's writers of a series folder take too: `Downloader.downloadChapter`
  wraps its `provider.getMangaDir(...)` call and its archive-or-rename plus `cache.addChapter` block in
  `DownloadFolders.series`; in `DownloadManager`, the `withContext(Dispatchers.IO)` that opens `deleteChapters`
  (`series`), `deleteManga` (`seriesIf(removeQueued, ...)`: `deleteChapters` calls it holding the lock),
  `renameSource` (`renamingSource`) and `renameManga` (`renamingSeries`: an open journal of the folder is settled first,
  and the index follows the rename) is replaced by that call, given `Dispatchers.IO` and labelled `withContext@`, so
  the bodies and their `return@withContext` stay Mihon's. One
  `neiro.migration.MigrationHost()` line in `MainActivity`'s `Navigator` block
  shows the result pill (lifted above bottom bars and floating buttons) over any screen and runs the recovery sweep
  on every app start (`DownloadFiles.sweepOnce`, once per process; a move waits for it: open journals first, then
  manga folders of the downloads and Local folders holding `.neiro-` leftovers, folders it empties removed). A
  migrated row is added once its file is placed, with its record, in the transaction that records it added in the open
  journals' index (`neiro_open_journal`, `NeiroTables.OpenJournal`, written before the journal file).
  Strings: `neiro_migration_*` (plus `neiro_migration_*` plurals).
- **Match tool:** `neiro.match` matches the downloads a migration brought as rows (unmatched: `isUnmatched`, a row
  with an origin and a download) to the chapters their series lists, on demand. Entry points: the migration pill's
  Review ("136 moved · 12 unmatched · Review", the series with the most unmatched rows of a bulk run); the series page's
  chip per old source, "12 unmatched from X", over the chapters, closable per series (`MatchDismissals`, series setting `unmatched_dismissed`: the newest row id when
  closed); a long press on an unmatched row while nothing is selected, a menu with Match to chapter… (a picker,
  likeliest first, `DownloadMatcher.ranked`) and Select. The sheet (`MatchSheet`, hosted by `MigrationHost`): a strip
  per old group, groups that fill gaps, Which chapter? cards (`DownloadMatcher`, `SeriesSheet`), Match N and Match all
  (`SeriesSheet.acceptAll`). A match renames each file onto its chapter's name through the move journal, one rename
  per file in one folder (`MoveFile.match` / `MoveEntry.match`, design §17), and merges each row right after its own
  rename (`neiro.downloads.MatchedRows`, a `MatchSink` beside the `RowSink`, in the transaction that marks the entry
  done): read state, bookmark, progress and history onto the chapter (`NotOnSource.carry`), then the row and its
  record go. A row whose chapter left the database first stays and owns the file (`KeptRow.file`, column `file` of
  `neiro_kept_chapter` since its version 2, backup field 17). The index rebuild's reconcile skips a series whose
  folder is locked or has an open journal (`DownloadFiles.ifIdle`, `FolderLocks.tryWithFolders`). Hook:
  `presentation/manga/MangaScreen.kt`'s `sharedChapterItems` passes `onLongClick = neiro.match.rowLongClick(item,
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
  them. `PreviewSourceHooks.onUpdate(manga, update)` after the update in `UpdateMangaFromRemote` (plus a constructor
  parameter) keeps each update's `related` in
  `neiro.related.RelatedTitlesStore`; without one, the related titles ask the source's `getMangaUpdate` for neither
  details nor chapters and take its `related`, then the extensions-lib reflection API. It also applies the source's
  reading mode (Mihon's `preferredReadingMode`, which Mihon stores but doesn't use) the first time the source names one,
  unless the user picked a mode.
  `SManga.getGenres()` became the `genres` property, so its callers in `Manga.kt`, `SManga.kt` (domain) and
  `UpdateMangaFromRemote` read `genres.ifEmpty { null }`. The app module gets `sqldelight.coroutines` in Neiro's
  dependency block for Neiro's own tables. UI: the series page is `neiro.story`'s, see below. Both layouts call
  `neiro.preview.SeriesPullRefresh` instead of Mihon's `PullRefresh` (same arguments; Mihon's import goes): its
  indicator only follows the finger and leaves once the refresh starts. The page and its About sheet read Mihon's `Manga` (the `shown*` helpers in
  `PreviewMeta.kt` leave out values that break the lib's contract). Each chapter's row takes a
  `preview` (`neiro.story.rememberRow`), which `neiro.story.ChapterLine` draws. The `preview_*`
  strings and plurals and the `star`, `lock`, `translate`, `link`, `open_in_new` icons (`link` and
  `open_in_new` for the About sheet's links), and `keyboard_arrow_right.svg` in `autoMirroredRounded`.
- **Source migrators:** tachiyomix 1.7's `SourceMigrator` and `SourceMigrators` in `source-api` (copied verbatim, keep
  rules appended to `source-api/consumer-proguard.pro`). One line in `ExtensionLoader.loadExtension` before it returns
  `Extension.Loaded`: `neiro.migrators.SourceMigratorRunner.loaded(pkgName, versionCode, metaData, classLoader)`. It
  reads `tachiyomix.migratorClass` and, once `ExtensionManager` lists that version as loaded, runs the migrators in the
  background (`neiro.migrators`): so at app start and after an install or update, not when a reload keeps the loaded
  instance. Versions per entry and extension package are in Neiro's own table (`neiro.migrators.MigratorStore`,
  `NeiroTables.SourceMigrator`, gone with its entry; not in backups: restored entries are offered again). Moves write
  `manga.source_id`/`remote_url` directly; merges follow `MigrateMangaUseCase`'s steps (`neiro.migrators.LibraryMerger`)
  without its network refresh and downloads, so check it when Mihon changes that use case. Details follow
  `UpdateMangaFromRemote.awaitUpdateFromSource`; the decisions are pure (`MigratorPlan.kt`, tested).
- **Neiro settings:** every Neiro setting is on `neiro.settings.NeiroSettingsScreen`: one `Item` at the top of
  `SettingsMainScreen`'s list and two lines in `SettingsSearchScreen`'s screen list (the other: its page `neiro.gestures.GesturesScreen`); its route entry is in
  `neiro.navigation.NeiroEntries`. Music's preferences stay in Mihon's
  `ReaderPreferences` and `DownloadPreferences`; the reader sheet keeps its own music switch.
  New settings get a dot until the screen has been opened (`neiro.settings.NewSettings`; none on a fresh install), and so
  do the More tab, Settings and Neiro on the way there: `BasePreferenceWidget`'s title `Text` modifier starts
  with `neiro.settings.newSettingDot(title)` instead of `Modifier` (matched by title, as Mihon's search highlight is). A release that adds a
  setting adds it to `NewSetting` with its version code.
- **Home, Library, Browse, More:** `HomeScreen` opens its tab navigator on `neiro.home.startTab()` (`rememberNavigator`'s
  root, so Back ends there), then returns when `neiro.home.neiroHome(tabNavigator)` is true, which it
  always is: Mihon's layout after it isn't used, nor its `TABS`. Since its `ResultEffect`s don't run either, `neiroHome`
  handles `TabEvent` and `ShowBottomNavEvent` itself (the result bus has one channel per key, so only one collector may
  run). After each Mihon merge diff `HomeScreen.kt` and port its changes into `neiro.home`.
  `neiro.home.HomeTabs` has what can stand in the bar: when Mihon adds or removes a home tab, update `all`, `id` and
  `title` (`title` copies each tab's title string). Updates and History are pages of Home under its words Reading, New
  and History (`neiro.home.HomeWords`) unless the user puts them in the bar; the tab navigator holds Mihon's own routes
  for them either way, so notifications, shortcuts and `isCurrentTab` need nothing special. All pages are in one pager,
  so one swipe goes through the words and on to the tabs. It composes the neighbouring page during a swipe, so effects
  that act on being shown check `neiro.home.isCurrentTab`: `UpdatesTab` wraps its `resetNewUpdatesCount`
  `DisposableEffect` in it (one line), and `neiro.browse.BrowseHome` its snackbar effect. Title bars: `UpdateScreen`'s and
  `HistoryScreen`'s `topBar` start with `neiro.home.newHeader(...)` and `historyHeader(...)`, which draw the actions beside
  the words on Home and return false in a tab, while selecting and while searching. An action Mihon adds to one of the
  bars goes there too; New's refresh is in the list's heading (`UpdatesHeader`). `DownloadQueueScreen`'s `navigateUp`
  goes through `neiro.home.upUnlessTab`; its menu and its empty screen have `neiro.explorer.manageDownloads`. The bar draws over the tabs; presentation-core's `Scaffold` adds
  `neiro.ui.LocalFloatingBarInsets` to its `contentWindowInsets` (one line) so lists, FABs and snackbars clear it. The
  library search event still goes to Library. The saved bar is `pref_neiro_tabs`; `HomePreferences.carryOldTabs` (at
  each start, for restored backups) turns the six tabs' `pref_neiro_tab_order` and `pref_neiro_hidden_tabs` into it.
  Strings `neiro_home_*`, `neiro_opens_on`, `neiro_swipe_tabs`, `neiro_tab*`, `neiro_settings*`.
- **Series page:** everything over and under the chapters is `neiro.story`'s, laid out once for phones, tablets and
  every look: the page the series was left at (`neiro.live.SeriesPlace`, the library's tray's too), its
  name, the facts, the foot with the main button, the About sheet. The scaffold, the lazy list, selection, swipes and
  what a row can do are Mihon's. Hooks in presentation's `MangaScreen.kt`: `MangaScreen` builds one `Story` from its own parameters and
  passes it to both layouts (one parameter each), which call `story.follow(chapterListState)`, `StoryBar` first in
  `topBar` (Mihon's toolbar follows only while selecting), `StoryFoot` first in `bottomBar`, `FOOT_READS` first in
  `floatingActionButton`, and in the list `storyItems` (in place of the info box, action row, description and
  `CHAPTER_HEADER` items) and `storyEnd`; the tablet's first column is `StoryPane`. The
  chapters: `sharedChapterItems` gets `story.list.items` (`StoryList`: from your place, those before it folded while `foldRead` is on; for
  display only, so whatever counts, marks or downloads keeps going by Mihon's `processedChapters`), `MissingLine` first
  for a gap, `UnderRow` after each row (its uploads, and chapters only hidden groups have), and `ChapterLine` first in `MangaChapterListItem`'s `SwipeableActionsBox` (a parameter Mihon adds to the
  row goes there too). The order is a series setting (`ChapterOrderPreferences`); a series with a sort of its own keeps
  that until someone picks. `ui/manga/MangaScreen` calls
  `neiro.story.storyOf(mangaId)` before it knows the series, so both load at once. What Mihon adds to the toolbar's menu
  goes into `StoryBar`'s, what it adds to the info box or action row into `StoryAbout` or the menu. Out: the phone
  `PullRefresh`'s `indicatorPadding` (the picture goes to the top), the tablet selection bar's half width.
- **Undo for read marks:** `neiro.undo.ReadMarks` marks and offers Undo (`offerUndo`, Home's Hide too). Deleting the
  downloads and telling the trackers waits until the bar is gone; what waited when the app was closed is finished by
  `NeiroStartup`. `UpdatesViewModel`, `LibraryViewModel` and `MangaViewModel` have a `readMarks` parameter in place of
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
- **Home's Reading** (no hook): `HomeTab` shows the up to twelve series of `HomeData` (`HomeChoice.inSince` is their one
  order, last read or a new chapter), then `TryNextRow`. A tap there opens the series under the row (`TryNextTray`) with
  the library's `TrayPanel`; `CoverTaps` tells single and double taps in both.
  `neiro.gestures` (`Gestures.kt`) has every gesture and its action, for the controls and the settings page: a gesture Mihon changes
  (holding a chapter, the title in the reader) changes there too. `TrayDetails` asks the source of a series
  that isn't in the library, once its tray has been open for 0.3 s. Pulling down calls `LibraryUpdateWorker.startNow`.
  The last few of the twelve may be read to their end with a chapter due within a week (`HomeChoice.isWaiting`).
  From 600dp the series stand side by side instead (`SideBySide`, sizes in `RowSizes`), with the parts the phone has, and
  under them `AlsoNew`: what `NewChapters.chapters` has of series not in the row, by Home's rules (`HomeData.alsoNew`).
- **The bar's motion** is `neiro.look.BarMotion`: one set of springs for the mark, the tabs' widths and the names, read
  while laying out and drawing. A tap, a swipe over the pages (`swipedTo`) and a finger along the bar only set its goal; a
  look draws the `BarSpots` it gets in `barTrack`. Mihon's icons for History, Browse and More ran on after it: their
  durations in `animated_history`, `animated_browse_enter`, `animated_browse_exit` and `animated_more_enter` are shorter
  here, and nothing else in them is changed.
- **The scroller of long lists** is `neiro.scroll.scroller` (presentation-core), in place of Mihon's thumb: `Scrub` has
  the finger's way (slower further from the side, no jump on the way back, the catch at the reader's place),
  `ScrollerState` the thumb, and each look draws the `ScrollSpots` it gets in `LookParts.scrollTrack`, and the label's
  ground in `scrollLabel`. It sits on the list's parent and sees a finger before the rows do, so it takes one only at a
  thumb that shows. In `VerticalFastScroller.kt` both scrollers return after one call to it, which is always true:
  `FastScrollerLayout` and `FastScrollerThumb` after that are unused. Its arithmetic is still Mihon's `ThumbPosition`:
  that is `internal` and its `scrollRange` readable, `startOf(index)` is added to it, to the list's one and to
  `MeasuredListScrollIndicatorState`, and both `scrollToItem` are `requestScrollToItem` (no other scroll can
  cancel that). After a Mihon merge, diff `FastScrollerThumb`. The four public functions there, in `LazyList.kt` and in
  `LazyGrid.kt` have a last parameter `labels` before `content`: what the list says beside the held thumb, one line each
  in `HistoryScreen`, `ExtensionsScreen` and twice in `MangaScreen` (`neiro.story.storyLabels`), the rest in Neiro's own
  lists (`neiro.scroll` in `app`). The labels go by the rows' keys: a key Mihon changes in History or Extensions changes
  there too (History's and Extensions' come from the models themselves), and the chapters' in `chapterLabels`.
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
  updates), picked in setup, in More's
  first row or by holding More in the bar (`neiro.gestures.rememberTabHolds`, what holding the other tabs does too;
  `neiro.look.LookPreferences`, app state, so not in backups). The shared parts
  are in presentation-core's `neiro.look` (`LookParts`, colours, type and shapes in `LookStyle`). Neiro's own screens are
  laid out once with the parts in `app`'s `neiro.look.Parts` (`appLook`): Home, the bar (`TabBar`), words over pages
  (`PlaceWords`), the library, the rows of Updates, History and the settings (`ListRows`). `AppLookParts` adds what each look still lays out itself, a screen at a time
  until that is empty; `MaterialParts` is Material's. Each look is in its own package (`line`, `cut`). A hook in Mihon's files
  draws its part and returns true, or returns false and Mihon's code goes on, so with Material every hook is false and the
  code below it is Mihon's. Hooks, one call each unless said otherwise:
  - `TachiyomiTheme`: `BaseTachiyomiTheme`'s `content` goes through `PickedLook` (always the same calls, so a change of
    look keeps every screen's state).
  - `AppBar.kt`: `lookHeader` first in the `AppBar` with `titleContent`, `lookTitle` first in `AppBarTitle`, `lookIcon`
    in `UpIcon`. `TabbedDialog` (in its `Row`, before the tab row, with the overflow menu repeated):
    `lookTabs`. `MangaCover`: `lookCoverShape` round the default `shape`.
  - `HistoryItem`, `ReaderAppBars` (all its parameters, in order; a parameter
    Mihon adds goes there too), `BasePreferenceWidget`, `PreferenceGroupHeader`: first line.
    `TextPreferenceWidget`: `lookRowIcon` round the default `iconTint`. `MoreScreen`:
    `HorizontalDivider` from `neiro.look`, there, in `LogoHeader` and in `BrowseSourceScreen`. `ChapterDownloadIndicator`: `lookIcon` round the
    downloaded mark; it and the downloading one have a `contentDescription`, as `HistoryItem`'s cover does.
  - `MainActivity.kt`: a cover's flight from the library into its series page (`neiro.look.CoverFlight.kt`): the three
    transition specs of `NavigatorDisplay` (`flightTransition(...) ?:` before Mihon's, `flightLeftByGesture` first in
    the predictive one) and `CoverFlightHost` after it.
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
  - The icons are SVGs in `icons/custom-material-symbols` (`line`, `cut`), two more nested packs in its build file, which
    presentation-core now depends on. Strings `neiro_look_*`. The looks' fonts (presentation-core's `res/font`) have
    their licences in `app/config`, which `aboutLibraries` in `app/build.gradle.kts` adds to the licences screen.
- **Library:** `LibraryRegularToolbar` starts with a `neiro.library.libraryChrome(...)` call and returns when that is
  true, which it always is: it draws no bar and hands the search query and the filter action to `neiro.library.LibraryChrome`, which the library's own controls read. The library shows one view at a time (`neiro.library.LibraryViews`): All, a category
  (its own series and its subcategories', each once) or a subcategory, no pages. The views are the view model's
  categories with All first as a category of its own (id `LibraryViews.ALL_ID`, sorted with the library's default sort
  `sortingMode`, or with per-category sort on its own `pref_neiro_library_all_sort` once set), so Mihon's "current category" code (select all, invert, range select, random, update) acts on the
  view. `LibraryViewModel` gains a `views: neiro.library.LibraryViews` constructor parameter; its two
  `getCategories.subscribe()` calls (`tracks`, `library`) are `views.of(getCategories)` (All and the nesting with
  them, `ViewCategories`); `applyGrouping(...)` is followed by
  `.let { views.build(it, data.categories) }` (merges a parent's children into its list, fills All); the state's
  `activeCategoryIndex` argument is `views.index(activeCategoryIndex, library?.groupedFavorites?.keys)` (the view shown,
  by id, the first view with a tile when it went, `LibraryViews.home`) and the `combine` feeding it takes `views.watch(activeCategoryIndex)`; the change-category
  dialog's filter is `it.id > 0L` (was `!= 0L`, keeps All out). `LibraryData.isLibraryEmpty` (set where it is built, read
  by `State.isLibraryEmpty`) goes by the library before search and filters, so erasing a search doesn't show the empty library
  for a moment. `LibraryContent` starts with
  `if (neiro.library.libraryViewContent(...)) { return }`: one grid or list keyed by series (`LibraryViewList`, the
  shuffle between views) under `PullRefresh`, with `LibraryHeader` over it: the search field with the filters (`neiro.ui.SearchField`,
  Browse's too), the views as words (`PlaceWords`), the shown view's subviews under them, the active filters as one chip.
  It goes and comes with the scrolling (`HeaderScroll`); while selecting Mihon's bar has the field's place. A series is
  one `LibraryCell` for every look and display mode: its cover opens the tray (`neiro.tray`, no hook: `TrayState` is the
  one open series, an item after its row; `TrayPanel` draws it, on its `SeriesPlace`), its name goes to its page (the cover too with
  `pref_neiro_library_cover_to_page`). Mihon's Continue button on
  the covers reads on where the tray would, not by the `onContinueReadingClicked` it gets, which only says whether it shows. It
  always returns true: Mihon's pager and tabs after it are unused.
  The view shown is kept in app state (`neiro_library_view`) and taken up at the next start once the locks are known; a locked,
  hidden or deleted one falls back to the first.
  All and the default category can go without a tile (`pref_neiro_library_all_tile`, `_default_tile`; a view without
  one still shows while it is open); without a category of the user's own neither has one (`LibraryViews.tiles`).
  `LibraryTab`'s change-category `onConfirm` ends with `sayMoved`. `DeleteLibraryMangaDialog` starts with its box ticked
  when it is the only one. Swiping between categories: `pref_neiro_library_swipe_views` (off;
  `Modifier.swipeViews` and `SwipePages`: the next view slides in on a page of its own, a tap on a word still shuffles, the words' mark goes along; a swipe past the last view goes on to the tabs). Neiro settings also has
  "Show hidden categories", the way to them without the All tile.
  `LibraryTab`'s refresh lambda maps the view to the category to update (`LibraryViews.updateCategory`: All = the
  whole library; two lines). `LibrarySettingsViewModel.setSort` starts with
  `if (neiro.library.LibraryViews.setSort(...)) return` (All's sort with per-category sort on goes to Neiro's preference; `sortingMode`, which new categories start with,
  stays).
  `LibraryUpdateWorker.startNow`'s `workDataOf` gets `LibraryViewUpdate.KEY to LibraryViewUpdate.ids(category)` (a
  parent's update covers its children in Neiro's layout) and `addMangaToQueue`'s one-category filter is
  `libraryManga.filter(LibraryViewUpdate.inCategories(inputData, categoryId))`. The filter sheet is Mihon's
  `LibrarySettingsDialog` without its "Show category tabs" row (four lines removed: the words are always there),
  opened by tapping Library again (Mihon's reselect) or the field's filter icon. Strings
  `neiro_library_*`. From 600dp of window width (no hook; `neiro.look.Widths`) the foot is
  split: the places at its start, and at its end a series page's foot. With
  `pref_neiro_tabs_at_side` the places stand at the window's side instead (`neiro.home.SideBar`; on trial, one of the two
  goes), the library's top-level views with them (`neiro.library.SideViews`, `pref_neiro_side_categories`), which its header then leaves out. From 820dp a
  series opens beside the places with `pref_neiro_series_beside` (on trial too; `neiro.home.BesideScene`): `MainActivity` puts `rememberBesideStrategy(navigator)`
  last in its `sceneStrategies`, `MangaScreen`'s `isTabletUi` is `neiro.look.hasColumns()` (a phone on its side too), and `Navigator` has
  `swapping`. In a wide window
  more than eight views get an arrow after their words, which opens all of them in a sheet (`neiro.library.AllViews`); holding Library in the bar opens it from any tab.
- **Setup:** `neiro.setup` takes the place of Mihon's onboarding, whose files stay and are never called
  (`ShowOnboarding` and `OnboardingRoute`; a merge must not bring a call back). `neiroHome` draws it: `SetupFirst`
  instead of the app until Start, with the choices about a library once there is one. `setupStage` decides from
  `__APP_STATE_neiro_setup_done`, Mihon's `onboarding_complete` (an update with an empty library never sees the first
  screen), the library and whether a restore runs. The picture is `SetupPage`, then `CoverWall`. A new install starts on the
  look Line, an update on Material (`Setup.onAppStart`); the installer is Mihon's default. `Restore` starts Mihon's
  worker with all options; `MissingSources` gets the library's sources from the stores, one Android question after the
  other; `InstallPermission` opens Android's page for installing apps the first time a source is got; `Needs` is what
  is left to do, said by `NeedLine` over the bar and in Browse, and by the row it is about in More. Hooks:
  - `BackupNotifier.kt`: `Restore.onProgress`, `onStopped` and `onEnd` first in `showRestoreProgress`,
    `showRestoreError` and `showRestoreComplete`.
  - `MainActivity.kt`: `CheckForUpdates()` waits for `neiro.setup.isSetUp()`; the `ShowOnboarding()` call is out.
  - `MoreScreen.kt`: `NeedRow` for `TextPreferenceWidget` on Data and storage and on Settings; `FittedScaffold` for `Scaffold`
    and `FittedLogo` for `LogoHeader`, so the list fits without scrolling; `BasePreferenceWidget`'s vertical padding goes through `neiro.more.rowPadding`.
  - `SettingsAdvancedScreen.kt`: the onboarding item is "Setup" and calls `Setup.again()`.
  - `PackageInstallerInstaller.kt`: `FLAG_ACTIVITY_CLEAR_TASK` on Android's question, one line, so one the user left
    doesn't come up again in place of the new one.
  - `LibraryTab.kt`: the empty library's actions are `emptyLibraryActions()`.
  Strings `neiro_setup*`, `neiro_restore_*`, `neiro_sources_*`, `neiro_store*`.
- **Menu icons:** one icon line per menu item (`icon = MaterialSymbols...`, plus its imports) in `AppBar.kt`
  (`OverflowAction` takes a required `icon`, drawn in the overflow menu), `DownloadDropdownMenu`, `LibraryToolbar`,
  `MangaToolbar`, `ReaderTopBar`, `WebViewScreenContent`, `ExtensionDetailsScreen`, `BrowseSourceToolbar`,
  `ExtensionsTab`, `DownloadQueueScreen`, `DownloadQueueList`, `MigrationConfigScreen`, `MigrationListScreenContent`,
  `TrackInfoDialogHome`, `TrackerSearch`, `MangaBottomActionMenu`, `ChapterDownloadIndicator`, `MangaInfoHeader`,
  `MangaCoverDialog` and `ChapterSettingsDialog`. Files that called Material's `DropdownMenuItem` (and
  `MigrationListScreenContent` its `DropdownMenu`) import the wrapper's instead. The wrapper,
  `presentation/components/DropdownMenu.kt`, is Neiro's: Material 3's rounded menu container and item shapes
  (`MenuDefaults`), 112 to 280 dp wide, in Material's `DropdownMenuPopup` so it keeps Material's 8 dp margin from the
  screen's sides; `DropdownMenuItem` takes a required `icon`; `RadioMenuItem`
  (`SelectableDropdownMenuItem`) highlights the selected option, with its `icon` or a check; `CheckMenuItem`
  (`CheckableDropdownMenuItem`), both in `neiro.ui.selectedMenuItemColors` (secondary container: Material's tertiary
  is the default theme's Downloaded green); `NestedMenuItem` takes an `icon`. presentation-core's `SettingsItems.SelectItem` styles
  its `ExposedDropdownMenu` the same way, lists options as `SelectableDropdownMenuItem`s (same colours) and pads the `ExposedDropdownMenuBox`
  instead of the field, so the menu lines up with the field instead of the screen's edges. `DownloadDropdownMenu`'s
  Bookmarked row uses the bookmark icon; `DownloadQueueList`'s item menu gives the series moves double arrows and
  Cancel all for series `playlist_remove`. A new Mihon menu item
  needs an icon to compile. Icons added for it (and for the quick chips' `arrow_drop_down`): `shuffle`, `drive_file_move`, `library_books`, `extension`,
  `checklist`, `check_box`, `toggle_on`, `toggle_off`, `cookie`, `saved_search`, `vertical_align_top`,
  `vertical_align_bottom`, `restart_alt`, `keyboard_double_arrow_up`, `keyboard_double_arrow_down`, `playlist_remove`.
- **Download folder:** `neiro.downloads.DownloadLocation` decides whether the storage location is one the app may
  write to: a folder picked in the system picker, or a file path (Mihon's default when none is set) only with
  all-files access (the storage permission before Android 11). Neiro's download code (the recovery sweep, the
  explorer's size index, migration moves, kept rows) reads the downloads folder through `DownloadLocation.root`, so it
  does nothing without one. `DownloadManager.startDownloads` gains one line after its `isRunning` check,
  `if (neiro.downloads.DownloadLocation.holdsBack()) return`: without a location the queue stays and
  `neiro.downloads.DownloadFolderHost` (composed by `MigrationHost`) asks for a folder with Mihon's
  `SettingsDataScreen.storageLocationPicker`, or, with no screen in front, a notification does (its tap opens the
  download queue and the prompt); a picked folder starts the queue, a cancel leaves it paused (chapters joining it ask again), a restart doesn't). It also asks
  after a restore (`Restore.onEnd`) whose settings download chapters by themselves, once the app is set up. `Downloader`'s four
  `createDirectory(...)!!`/`createFile(...)!!` (the chapter's temporary folder, a page's `.tmp` file in
  `downloadImage` and `copyImageFromCache`, `ComicInfo.xml`) call `neiro.downloads.StorageWrites.directory`/`file`,
  which throw an `IOException` naming the path instead of a bare null check. String
  `neiro_storage_failed_to_create_file`.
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
  categories by name; a category that already has a parent keeps it). Categories settings: `CategoryScreen.kt`'s `CategoryContent` starts
  with `if (neiro.category.categoryList(...)) return`: the list as the hierarchy (a parent and its children share one
  card, `neiro.category.NestedCategoryRow` in place of Mihon's `CategoryListItem`, so diff that file after a merge), the
  drag handle also dragging sideways to nest or un-nest, accessibility actions Nest / Un-nest. A drop is stored in one
  transaction (`CategoryParents.store`): nestings, then Mihon's category `order` arranged so each child follows its
  parent; `setParent`, `clearParent` and `restore` keep that order too, so Mihon's lists show the same order. Mihon's
  `onChangeOrder` goes unused. The drop rules are pure (`neiro.category.CategoryTree`, tested). Strings
  `neiro_category_nest`, `neiro_category_unnest`.
- **Library view menu:** long-pressing a view's word opens
  `neiro.library.ViewMenu`: Update category (All: library), Open random, Library updates (Default, Include, Exclude; not on All), Rename and Delete (Mihon's `RenameCategory`, `DeleteCategory` and their
  `CategoryRenameDialog`/`CategoryDeleteDialog`).
  Library updates writes Mihon's `updateCategories` / `updateCategoriesExclude`, the sets Mihon's Global update
  categories screen shows, and the worker reads them as Mihon does: a subcategory is a category like any other, no
  inheritance from its parent. The sheet of all views shows
  each view's unread sum (Mihon's unread badge setting); words show a ring while the library update has the view's series queued
  and a pause sign when Mihon's `updateCategories` / `updateCategoriesExclude` leave the view out (excluded, or others
  included and not it; `neiro.library.LibraryLooks`). Hooks in `LibraryUpdateWorker`: `doWork`'s
  `UpdateRuns.track` (Library updates below) runs `neiro.library.LibraryUpdateProgress.track`,
  `withUpdateNotification` ends with `neiro.library.LibraryUpdateProgress.done(manga.id)` after `completed += 1`, and
  `updateChapterList`'s "not in library" skip is `return@forEach neiro.library.LibraryUpdateProgress.done(manga.id)`.
  Strings `neiro_view_*`.
- **Library updates:** `neiro.updates` keeps what each library update did with each series: `neiro_update_run` (the
  last 10), `neiro_update_result` (a run's series) and `neiro_update_last` (each series' latest result and how often in
  a row it failed), written by `UpdateStore`, none of it in backups. `UpdateRuns` follows Mihon's job, publishes the
  running update and starts one for a retry or the rest of a stopped one (`neiro_run` in the job's input; such an
  update ignores the smart update restrictions). A job Android stopped goes on where it was when it runs again within
  12 hours, the series whose connection failed first put back in its queue. Failures offline and from a retry don't
  count towards "keeps failing". The two library filter settings (`pref_neiro_filter_update_*`) do go in backups.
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
  `UpdatesBottomBar` gives `neiro.updates.Unusable` for four of its actions where Mihon gives null, which
  `MangaBottomActionMenu`'s `Button` greys, so the others keep their place; `HistoryScreen`'s day headings are
  `neiro.browse.SectionHeader`, as New's;
  `UpdatesViewModel`'s `updateItems` goes through `UpdateGrouping.ordered`, so a range selects what is between on screen;
  `LibraryTab`'s "Updating library" message goes through `UpdateNotices`, with View; `SettingsLibraryScreen` gains
  `libraryUpdatesPreference()`, `MoreScreen` an `item { neiro.updates.LibraryUpdatesRow() }`; the library filter gains `UpdateFilterItems()` (`LibrarySettingsDialog`) and
  `updateFilter` (`LibraryViewModel`). The series page's notice is in Neiro's header; `PreviewSourceHooks` ends it when
  the page's own refresh works (`UpdateMangaFromRemote` passes it whether chapters were fetched). `SkipReason` matches Mihon's skip messages by their strings: check them when Mihon
  changes the worker's `when`. Strings `neiro_updates_*`.
- **Locked and hidden views:** a user category's lock is a row of `neiro_category_lock` (`NeiroTables.CategoryLock`,
  `Ref.Category`), set from the view menu's Lock and Hide (`neiro.library.ViewLocks`; Hide is a lock that also takes
  the view's tile away). A subcategory is closed while its own lock or its parent's is. Tapping or holding a locked
  tile or pill asks for the device's biometric or screen lock (`neiro.library.askDeviceLock`: Mihon's prompt and
  `AuthenticatorUtil.AuthenticationCallback`, closed when the asking screen goes) and opens it for the session; holding All does the same for the hidden views. Every view locks again at the process' ON_STOP
  (`neiro.app.NeiroStartup`'s existing observer, not while the prompt is up). Without a screen lock the items only say
  so. While closed, a view's series are out of sight everywhere: a series in any closed view stays hidden wherever else
  it is. `ViewLocks.publish` (started by `NeiroStartup`) writes the hidden series ids to `neiro.library.HiddenSeries`
  in `domain` (so the widgets reach it), whose flows wait for the first publish. Hooks, one each: `LibraryViewModel`'s
  favourites read `HiddenSeries.library(getLibraryManga.subscribe())` inside its existing `ChapterListCounts.library`
  hook (both layouts); `UpdatesViewModel`'s `getUpdates.subscribe(...)` gains `.let(HiddenSeries::updates)`; `WidgetManager` and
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
  shown goes back to All), the
  sheet of all views and its counts. A closed word has a padlock and no marks; an open one a small
  open padlock (an eye for a hidden one). Backups: `BackupCategory.neiroLock` (9302: 1 locked, 2 hidden), restored by
  name; a restore never takes a lock off. Strings `neiro_view_lock*`, `neiro_view_hide`, `neiro_view_hidden`,
  `neiro_view_reveal`; icon `lock_open` added.
  Every check waits up to 10 s for the locks and counts every series as hidden until they are read (`isHidden`
  and `isLocked` without waiting); a failed read of the locks or memberships keeps the last state, is logged and
  retried. Keeping locked views closed everywhere: `CategoryViewModel`'s `getCategories.subscribe()` is wrapped in
  `neiro.library.ViewLocks.instance.openCategories(...)` (More > Categories leaves closed views out; Neiro's
  `categoryList` puts their rows back in place on a save, `CategoryTree.withHidden`) and its `deleteCategory` starts
  with `ViewLocks.instance.carryLock(categoryId)`, as the view menu's Delete does: a deleted locked parent's lock moves
  to its children. `ChangeCategoryDialog`'s `remember { mutableStateOf(...) }` filters through
  `ViewLocks.openChoices(initialSelection)` (closed views aren't offered; a shown series has none, so
  `setMangaCategories` drops nothing). `UpcomingViewModel` and `MigrateMangaViewModel` gain
  `.let(HiddenSeries::manga)`; `MigrateSourceViewModel`'s `getSourcesWithFavoriteCount.subscribe()` gains
  `.let { HiddenSeries.sourceCounts(it) { s -> s.id } }` (Neiro's Browse home counts too). `DownloadQueueViewModel`'s
  `queueState` gains `.let(LockedDownloads::queue)` (also `MoreViewModel`'s, the More tab's "N remaining"), its
  `clearQueue` starts with `if (LockedDownloads.cancelShown(viewModelScope)) return` (Cancel all leaves hidden
  downloads queued) and `reorder` passes `LockedDownloads.inQueue(downloads)` (hidden downloads keep their slots);
  `StatsViewModel` reads `HiddenSeries.awaitVisible(getLibraryManga.await())` and wraps the read time and download
  count in `HiddenStats.readDuration(...)` / `HiddenStats.downloadCount(...)`; `CategoryScreen`'s create and rename
  dialogs get `categories = takenCategoryNames(...)` (a closed view's name is refused as taken, Mihon's message); `SettingsDataScreen`'s CSV export reads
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
  before). Unlocking refuses without a screen lock ("Set a screen lock first"); taking a lock off or weakening it asks
  for the device's lock; every unlock locks again at ON_STOP, even with Android's prompt up. Strings `neiro_series_unlock`.
- **Series by any name:** `neiro.names`. `SeriesName` compares and finds series by title, other names and tracker ids
  (Try next's duplicates too, no hook); `SearchByName` searches by the other names when nothing found by the title has a
  name of the series, three at most. Hooks: `QueryNodeExtensions`' `MangaField.TITLE` line gains
  `|| SeriesName.hasOther(manga, value)`, and its field query one line before the `return` (`title:`);
  `TrackerSearchViewModel` searches through `SearchByName.tracks(mangaId, query, tracker::search)`; `SearchViewModel`'s
  `getSearchManga` call is wrapped in `SearchByName.page(state.value.from, query) { ... }` (`from` is only set when
  migrating); `MigrationListViewModel.searchSource` picks its result in `SearchByName.one(manga) { name -> ... }`.
- **Tracking the entry the source names:** `neiro.track.SourceLink`. One line: `TrackInfoDialogHomeScreen`'s `onNewSearch`
  is `neiro.track.linkingFirst(mangaId) { ... }`. A tap on a tracker not linked yet looks the source's id up with the
  tracker's own `id:` search and registers what it gives; where it gives nothing, and for a tracker that is linked,
  Mihon's search opens. It knows trackers by Mihon's ids (`TRACKERS`): add new ones there.
- **Library by score, ages and original language:** `neiro.library.DetailFilter`. The sort is a `Score` in `LibrarySort`
  (flag `0b00111000`, the far end from Mihon's next free one, and `NEIRO_SCORE`; Mihon reads both as Alphabetical): five
  lines in `LibrarySortMode.kt`, its count in `LibraryFlagsTest`, one `when` branch in `LibraryViewModel.applySort` and
  three lines in `LibrarySettingsDialog`'s `SortPage`. If Mihon takes the flag, move it with a migration. The filters are
  one line at the end of `FilterPage`; they reach the view model through its `updateFilter`, and are one preference,
  `pref_neiro_filter_details`.
- **Reader renderer library:** `ca.mpreg:webgpuviewer` comes from `gradle/neiro-maven` (one repository line in
  `settings.gradle.kts`, `neiro.webgpuviewer` in the app's dependencies) as 60.5, which wins over Mihon's 60 and loses to
  61. When Mihon moves on: rebase the `neiro` branch of hazptr/webgpuviewer onto that version if it lacks the fixes,
  or drop the folder and both lines, plus `ReaderChromePages.ProgressPage`'s `contentBounds`, which only that build has.
- **Loading page in long strip:** `ReaderChromePages.ProgressPage` reports where its ring is (`contentBounds`), so the
  renderer captures only that.
- **Smooth long strip on slow devices (standard viewer):** `ImageDecoder.decodeStrips` makes hardware bitmaps
  (`toStrip`), at most 4096 rows each (`MAX_STRIP_SIDE`, Mihon's `MAX_STRIP_WIDTH`), so nothing uploads while a frame
  draws; `WebtoonViewer.extraLayoutSpace` lays pages out 1.5 screens ahead; `WebtoonPageHolder` and `PagerPageHolder`
  import `neiro.reader.LoadingRing as ReaderProgressIndicator`, a plain view (Mihon's keeps animating on every loaded
  page), with `themeColorScheme` in `TachiyomiTheme.kt` for its colours.
- **Download ahead:** `ReaderViewModel.downloadNextChapters` runs once per opened chapter (`downloadedAheadFor`).
