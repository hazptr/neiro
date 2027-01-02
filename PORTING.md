# Keeping Neiro on top of Mihon

How a new Mihon version comes in, which code is whose, and what to look at where Git says nothing. How we write our own code is
in [AGENTS.md](AGENTS.md), what you can break in each area in [docs](docs/README.md).

What we changed in a file of Mihon's, Git knows:

```sh
git diff $(git merge-base HEAD mihon/main) HEAD -- <file>
```

So this file doesn't list every call. It has what that diff can't tell.

## Updating to a new Mihon version

Any time is right for it, a release or Mihon's main branch. The longer it waits, the more there is to do.

```sh
scripts/sync-mihon.sh v0.22.0     # or: scripts/sync-mihon.sh main
```

The script merges Mihon into the current branch. Merging, not rebasing, so history and release tags stay. With conflicts it
stops before the commit: resolve them, then `scripts/sync-mihon.sh --commit`. When Mihon's version changed, it sets
`neiro.properties` back to `release=1`. The **Mihon drift** workflow tries the merge with Mihon's main branch every week and
lists the files that would conflict, and Mihon's commits in the areas that are ours.

Keep Mihon's change and put our call back. When you take a whole file of Mihon's, compare it with ours from before for lines of
ours that went. Then:

1. Go through [Compare after a merge](#compare-after-a-merge), [Keep ours](#keep-ours) and [Take Mihon's once it has its
   own](#take-mihons-once-it-has-its-own).
2. Look for migrations that rename or retype a column: our SQL isn't compiled, see [docs/data.md](docs/data.md#after-a-merge).
3. `./gradlew spotlessCheck testDebugUnitTest strict neiroLint assembleRelease -Pdist=github`, `scripts/check-boundaries` and
   `scripts/check-backup-compat.sh`.
4. Compare the APK's permissions with the last release (`aapt2 dump badging <apk> | grep uses-permission`). A new permission,
   request or stored value goes into the privacy policy (`site/privacy/index.html`).
5. On a phone: what [TESTING.md](TESTING.md#checks-on-a-phone) says for a new Mihon version. Also open a chapter with background
   music: it plays, the reader's menu has the mute button, a downloaded chapter plays offline, and the extension store shows the
   music badge.
6. For a release, add a section to `NEIRO_CHANGES.md` and tag `v<mihon version>.<release>`.

## Areas

Whose the code of an area is, and how we follow Mihon there. An area becomes ours when a coming feature goes through it, a
question is answered on both sides, and few of Mihon's changes there are of use to us.

| Area | Now | Planned |
|---|---|---|
| Downloads: queue, downloader, files on disk | Mihon's, with our calls. `DownloadQueue` and `SeriesFiles` are ours | ours whole |
| Tracking: what is sent when you read, refresh or change something, and its dialogs | Mihon's, with our calls. Finding, linking, the scan and the pages are ours | ours whole |
| The trackers' sites | Mihon's, with repairs of ours | Mihon's until Neiro has trackers of its own |
| Migrating a series (`MigrateMangaUseCase`) | Mihon's, with our calls | ours |
| Series page | Ours draws it. Chapters, selection and actions are Mihon's | ours whole |
| Library, library updates, Updates, History, Browse | Ours draws them. The view models and the worker are Mihon's | stays |
| Home's frame | ours (`neiro.home`), Mihon's `HomeScreen` only calls it | stays |
| Setup | ours (`neiro.setup`), Mihon's onboarding is never called | stays |
| Reader | Mihon's, with our calls. Which chapters it goes through is ours | stays |
| Updating a series from its source (`SyncChaptersWithSource`, `UpdateMangaFromRemote`) | Mihon's, with our calls | stays |
| Backup, database, network, extensions, the extension API | Mihon's, with our calls. Backups and extensions have to work in both apps | stays |

No area has had its files of Mihon's deleted yet. Once one is ours whole, they are, and ours are written the way AGENTS.md says.
Moving Mihon's file under our name is a first commit at most, never the end. Names that Android or a phone has stored stay:
workers' classes, preference files, keys.

### Mihon's changes in an area of ours

`scripts/owned-areas.txt` has each area that is or becomes ours: its paths at Mihon, where its code is now (both, as Git follows
a moved file and puts Mihon's lines into ours without a conflict), the commit of Mihon's looked at last, and what is still to
come. An area without paths isn't taken yet.

- `sync-mihon.sh` doesn't start while Mihon changed something there that nobody has looked at. Go through its commits: copied
  with its test, or not needed, with a word why in the message of the commit that moves `seen` on. What can only be copied
  after the merge, or belongs to a later step, gets an `open` line, which each merge shows again.
- In the merge all of it stays as it was: files Mihon changed, those it has where we deleted them, and new ones of its own.
  `--commit` refuses while anything there differs; `scripts/owned-areas put-back` takes that out.
- It also stops when a file moved to a place the list doesn't have, by us or by Mihon.

## Rules for Mihon's files

- **A call of a line, and ours does the work.** A constructor parameter, one call, a line in a `when`.
- **Put it beside a line that stays.** Git has a conflict when both sides change neighbouring lines, so not next to a version
  number or in a list Mihon adds to.
- **A line of its own rather than a changed one.** Our package name and version are one block at the end of
  `app/build.gradle.kts`, made from Mihon's `versionCode` and `versionName` and `neiro.properties`. Our libraries are in
  `gradle/neiro.versions.toml`.
- **Don't delete what we stopped calling.** A deleted file conflicts each time Mihon changes it. Gone for good are only files
  that would put Mihon's name on our repository or app: the funding file, issue templates, its Firebase settings, and
  `update_website.yml`, which updates its site.
- **Mihon's English strings** stay as they are. Eight on our screens say "series" in the value, as a series is never an entry, a
  title or a manga with us: `action_open_random_manga`, `action_show_manga`, `downloaded_only_summary`,
  `possible_duplicates_summary`, `manga_interval_expected_update_null`, `also_set_chapter_settings_for_library`,
  `dialog_with_checkbox_reset`, `information_no_entries_found`.
- **No Mihon name or donation in the app.** No `ShowDonationCampaign()`, no Support row, no link row in About.

Files both have:

| File | |
|---|---|
| `AGENTS.md` | ours, kept by `scripts/keep-ours` |
| README, CONTRIBUTING, CODE_OF_CONDUCT | ours are in `.github/`, which GitHub shows first. Those in the root are Mihon's |
| `fastlane/metadata/android/en-US`: title, texts, `images/` | ours. Its changelogs and the other languages are Mihon's and unused |
| `.github/workflows` | ours are `neiro-*.yml`, `mihon-drift.yml` and `pages.yml`. Mihon's `release.yml` only runs in its repository |
| `presentation/components/DropdownMenu.kt` | ours |

## Compare after a merge

Here ours stands in place of Mihon's code, which is still there but unused, or ours is a copy. Mihon's changes merge without a
word and do nothing. Diff the left side across the merge (`git diff <old mihon> <new mihon> -- <file>`) and carry over what is
new.

| Mihon's | Ours |
|---|---|
| `MangaInfoHeader.kt`, and the info box, action row, description and toolbar in presentation's `MangaScreen.kt` | `neiro.story` (`StoryBar`, `StoryAbout`), `SeriesAbout.kt`, `SeriesFacts.kt` |
| `MangaChapterListItem`, its parameters | `ChapterLine` |
| `ChapterRemoveDuplicates.kt`, `ChapterFilterDownloaded.kt`, `GetNextChapters` as the reader used it | `Duplicates`, `SeriesChapters` |
| `TwoPanelBox`, its widths | `TwoSides.kt` |
| `ChapterSettingsDialog`, `ScanlatorFilterDialog` | `neiro.chapters.ChapterSheet` |
| `MangaViewModel.toggleFavorite` | `neiro.library.AddSeries` |
| `MangaViewModel.markChaptersRead`, its part for trackers | `ReadMarks.track` |
| `HomeScreen.kt`; a new or removed tab | `neiro.home`; `HomeTabs` |
| The title bars of `UpdateScreen` and `HistoryScreen` | `newHeader`, `historyHeader` |
| `UpdatesUiItem.kt` | `updatesFeed` |
| `UpdatesViewModel`, its filters | `NewChapters` |
| `HistoryItem`'s row; the keys of History's and the chapters' rows | `historyRow`; `historyDays`, `chapterLabels` |
| `LibraryContent`'s pager and tabs, `LibraryToolbar` | `libraryViewContent`, `libraryChrome` |
| `libraryView.sq` | `neiroLibrary.sq` (`NeiroLibraryQueryTest` compares them), and the condition for unread in `neiroHistory.sq` |
| `LibrarySettingsDialog`, its row "Show category tabs" | stays out |
| `CategoryListItem` | `NestedCategoryRow` |
| `SourcesTab`, `ExtensionsTab` | `neiro.browse` |
| `SourceFilterDialog` | `neiro.filters` |
| `ExtensionStoreCreateDialog`, `ExtensionStoreConfirmDialog`; `ExtensionStoresViewModel.createRepo` | `neiro.browse.addStoreDialog` |
| `MangaBottomActionMenu`, `LibraryBottomActionMenu` | `chapterActions`, `seriesActions` |
| `ChapterDownloadIndicator` | `downloadIndicator` |
| `FastScrollerThumb` in `VerticalFastScroller.kt` | `neiro.scroll.scroller`. The sums are still Mihon's `ThumbPosition` |
| `ReaderAppBars`, its parameters | the reader's menu in each look (`AppLookParts`) |
| What holding a chapter or the reader's title does | `neiro.gestures`, which the settings page goes by |
| `HttpPageLoader.getPages` and `internalLoadPage` | `ChapterStart` |
| `HttpPageLoader.loadByRollingChunked`, `rollingChunked`, which are out | `loadAround`. See what Mihon fixed, keep ours if it isn't the same |
| `MigrateMangaUseCase` | `LibraryMerger`, and `TakesAlong` for what it adds after "Update custom cover" |
| `UpdateMangaFromRemote.awaitUpdateFromSource` | `neiro.migrators`, how details are changed |
| `DownloadManager.deleteChapters` and `deleteManga` | `SeriesFiles.delete` and `deleteAll` |
| The worker's reasons to skip a series | `SkipReason`, which goes by their strings |
| `TrackInfoDialogHome`, `TrackerSearch` and its screen | `neiro.track.TrackInfoDialogHome`, `MatchScreen` |
| `SearchableSettings.Content` | `TrackingSettings` |
| `SettingsTrackingScreen.getPreferences` | `trackingPreferences`. Mihon's own is `getMihonPreferences`: its trackers and their dialogs are on our page by themselves, a new setting of Mihon's there has to be added to `trackingRows` |
| `SettingsTrackingScreen.TrackingLogoutDialog`, its Log out | `neiro.track.logOut` |
| `SettingsTrackingScreen.TrackingLoginDialog`, what its fields begin with | `neiro.track.typedName`, and an empty password: it can open while a login is stored |
| `BaseTracker.refreshUser` and `updateRemote`, `TrackChapter.await`, where they catch | `neiro.track.reportLogin` |
| `SettingsAppearanceScreen.getThemeGroup`, theme preferences | `AppearanceScreen`, `LookDraft` |
| The name of a backup file in `BackupCreator` | `findBackups`, which reads the app and the time from it |
| `Theme.Tachiyomi.SplashScreen` in `themes.xml` | `Theme.Neiro.SplashScreen` in `neiro_splash.xml` |
| `MainActivity`'s launcher filter and shortcuts in `AndroidManifest.xml` | the aliases in `app/src/icons` |

What a merge brings in and must not stay as it is:

- A new use of Material's `Switch`, `Checkbox`, `RadioButton`, `FilterChip`, `SuggestionChip`, `ElevatedCard`, `OutlinedCard`,
  `LinearProgressIndicator`, `SmallExtendedFloatingActionButton`, `HorizontalDivider` (where the look has one), `AlertDialog` or
  `DropdownMenuPopup` is imported from `neiro.look`, and `SnackbarHost` from `neiro.ui`. They take the parameters used so far.
- A new menu item needs an `icon`, or it doesn't compile.
- A call of `ShowOnboarding()`: take it out.
- Text drawn or a folder named by `manga.title` where a folder is meant: `scripts/check-boundaries` names it. See
  [docs/series.md](docs/series.md#edited-details).
- A new way to remove history, to delete files or to write a tracker's list: see [Keep ours](#keep-ours).

Check also that these still stand where they were:

- `NeiroSchema.onOpen(this)` in the driver's `onOpen` in `DatabaseBindings.kt`, before `isMigrating`.
- `toMihonVersionCode` round both version codes given to the `Migrator` in `App`. Ours are Mihon's times 100. Without it Mihon's
  migrations run wrong, and the build doesn't notice.
- `NeiroSplash.letBrushFinish` inside Mihon's `setSplashScreenExitAnimation` in `MainActivity`.
- The `neiro://add-repo` check in `MainActivity`.
- The early returns of our lists, menus and headers: they are first in Mihon's function.

## Keep ours

Where a merge that takes Mihon's side loses or spoils something for users.

| Where | What ours does |
|---|---|
| `TrackChapter.await` | No check against the stored chapter before the request. A list that is at the chapter and the volume or further (`hasNewChapter`, `hasNewVolume`) is only taken over, or progress goes back and On hold becomes Reading |
| `TrackChapter.setReadingDates`, `BaseTracker.setRemoteLastChapterRead` | A finish date that is there isn't replaced |
| `AnilistApi`, `MyAnimeListApi`, `HikkaApi` | `SiteDates`: only a date changed here is sent, or a year alone is lost. So the dates in `AniListUpdateManga.graphql` aren't required |
| `AnilistUtils.toTrack` | A year alone is read as 1 January, not as no date |
| `HikkaApi.addUserManga` | Its PUT replaces the whole entry. Mihon sends note and volumes back as they were, ours the dates too. `SiteDates` is asked before `getRead`, which makes the site's dates the known ones |
| `Tracker.updateWithRefresh` | For trackers without volumes `asListed` reads the list first, and a check the user is told of anyway shows no toast |
| `TrackStatusSelectorViewModel.setStatus` | `catchUp` before `setRemoteStatus`: a status that keeps the chapters sends those read here. Not to Komga, Kavita and Suwayomi, which would mark them read |
| `getChapterSort` | By number it goes by `NumberOrder`, not by Mihon's `Chapter.naturalSort`, which puts a chapter without a volume behind the last volume, where Continue and the reader pass it over |
| `ReaderViewModel.loadChapterList` and `downloadNextChapters`, `MangaViewModel`'s `processedChapters`, `ChapterFilter.kt` | One call each to ours. A filter or reader setting Mihon adds there goes into `SeriesChapters` |
| `SyncChapterProgressWithTrack`, `MigrateMangaUseCase` | `isRecognizedNumber`, not only `number != null`: older versions stored -2 for none, which is below every chapter read |
| `Manga.getComicInfo` | The details as the user sees them, not the source's |
| `SmartSourceSearchEngine` | `neiroDefaults`, and a search for one name. Mihon's goes through all names by itself, ours by `SearchByName` |
| `MyAnimeList.refresh` | Throws for an entry taken off the list, instead of adding it again |
| `AddTracks.bind` | Sends the chapters read up to the first one left out (`ReadPlace`), and the volume those reach, not the highest: too few are put right by the next one read, too many never |
| `MUListItem.copyTo` | A wish-list entry has volume and chapter 0 only where the site says 1 or less, or the next update takes what was read there away |
| `MangaUpdates.bind` | Only a 404 means "not on the list". Any other failure stops it, or the entry there is overwritten |
| `MangaUpdatesApi.getSeriesRating` | Throws when the rating couldn't be read, or the next update deletes it |
| `BangumiApi.statusLibManga` | Keeps `private` |
| `ApolloExtensions.dataOrElse` | A request that failed is an error, not "not on the list". AniList's "Invalid token" is a login to be made again |
| `GetTracks.awaitOne` | Lets a cancellation through, or a worker that is replaced drops what waits |
| `HistoryRepositoryImpl`, `ClearDatabaseViewModel` | The deletes of the reading log. A new way to remove history needs them too |
| `LibraryViewModel.getNextUnreadChapter`, `HistoryViewModel` | `PlaceReader` in place of `GetNextChapters`, which goes by the list's filters and passes over locked chapters |
| `SyncChaptersWithSource` | The order round `NotOnSource.refresh`, see [docs/downloads.md](docs/downloads.md#chapters-the-source-dropped) |
| `DownloadCache`, `Downloader.archiveChapter` | Folders are listed with `listed()`: one that couldn't be read isn't an empty one |
| `Downloader.stopAndRemove` | Waits until the job has ended before files go |
| `DownloadManager`, `Downloader.downloadChapter` | The folder locks (`DownloadFolders`) round what writes, renames or deletes |
| `DownloadManager.startDownloads` | `folderRequest.holdsBack()`: nothing is downloaded elsewhere while the folder is gone |
| `MigrateMangaUseCase` | `deleteOld` is always false, and the writes in `downloadMoves.first` |
| `StorageManager`, `StoragePreferences` | Without a folder picked, downloads are in the app's own storage |
| `BackupCreateWorker` | The same for automatic backups, which go to Documents |
| `PredictiveBackNavEntryDecorator` | `isClosing()`: a Back while a page still opens left the one under it invisible |
| `ExtensionInstallService`, `PackageInstallerInstaller` | A question of Android's that is left open is no ANR, and doesn't come up again in place of a newer one |
| The extension API | The keep rules for `ResolvableSource$*`, `SChapter$*` and `SManga$*` in `source-api/consumer-proguard.pro` |
| `BuildConfig.kt` in `gradle/build-logic`, `WebViewUtil` | No telemetry, and a fixed name in place of a random package |
| `ReleaseServiceImpl`, `AppUpdateChecker` | Our repository, and the Next channel |

The trackers' rows are held by `ListEntryTest`, `ReadChapterTest`, `TrackChapterTest`, `BaseTrackerTest` and `AnilistApiTest`.

## Left out of Mihon

| Mihon's | Why |
|---|---|
| 63a691cc9, `ComicInfo.xml` in the series' folder: the write in `Downloader.createComicInfoFiles`, and in `DownloadManager.deleteChapters` a folder with only that file counting as empty | Comes with the code that reads it, once downloads are ours. Until then `scripts/owned-areas.txt` shows it at each merge |
| 7542439ae, the shared `applyFilters` of `ChapterFilter.kt` in `MangaViewModel` | Both go by `SeriesChapters`, through `PageRows`. With Mihon's call a row would lose its other uploads, and the list would go by the stored settings, not by those in the page's state (`LockedFilterPreferencesTest`) |

## Take Mihon's once it has its own

| Once Mihon has | Do |
|---|---|
| Music in ComicInfo (our open pull request, `ComicInfo.Music` in `core-metadata`) | Take its side |
| Background music of extension API 1.7 | Take its `ReaderActivity.onTransitionSelected` and how the page trackers call it |
| The Cloudflare check in a dialog, `mihonapp/mihon#4351` | Take its version of `CloudflareInterceptor`, `CloudflareChallengeQueue`, `CloudflareChallengeDialog`, the switch in `SettingsAdvancedScreen` and the `cloudflare_challenge_*` strings, and put back only ours, see [docs/app.md](docs/app.md#site-checks) |
| `mihonapp/mihon#4352` and `mihonapp/mihon#4353`, extensions without their store | Take its side in those two commits' files, but keep our lines in them: `ExtensionAutoUpdates` in `ExtensionManager`, `StoreIcons` in `NetworkExtensionStore`, `Extension.hasAudio`, `TrustedSigners` in `TrustExtension` |
| Saved searches | Move the values of `neiro_saved_filters_*` into its table once, then drop our calls |
| The reader's settings in the high quality reader, `mihonapp/mihon#4195` | Take it, keep the page colors |
| A fix for cropping a fit height page, for a strip's chapter marked read when only opened, for the first frame of an animation, for loading strips ahead, or for a swipe after a stop in the standard strip | Take its fix, drop ours in `WebGpuViewer`, `WebGpuViewerContinuous` or `WebtoonFrame` |
| webgpuviewer 62 | See [docs/reader.md](docs/reader.md#the-viewers-library) |
| The flag `0b00111000` in `LibrarySort` for a sort of its own | Move our Score sort to another with a migration |
| One of the backup numbers 602, 603, 800 to 805 | Ours goes, see [docs/data.md](docs/data.md#backups) |

## To be taken out

| What | When | With it |
|---|---|---|
| `neiro.preview.PreviewStoreMove` | first merge after 2027-01-31 | its five tables' names go into `NeiroTables.legacy`: `neiro_manga_meta`, `neiro_chapter_meta`, `neiro_preview_move_tries`, `neiro_manga_preview`, `neiro_chapter_preview`. Reading `BackupManga.neiroPreview` (9100) stays, for old backups |
| `neiro.oldmusic` | 2027 | `Need.OldMusic`, its strings (`neiro_old_music_lost` and `neiro_old_music_space` are used by the queue too), and `File(app.filesDir, "neiro_old_music.json").delete()` in `NeiroStartup`. `ChapterAudioSupport.isAudioFile` keeps the old names |

## Generated files

`ic_launcher*`, `ic_mihon`, `neiro_mark_*`, `neiro_splash_<mark>`, `neiro_splash_still`, `neiro_splash_themes.xml`,
`values*/neiro_icon.xml` and `app/src/icons` come from a generator outside this repository, as do the pictures in
`site/assets/app`, `.github/assets` and `fastlane`'s `images/`, and the website's drawings and fonts. A change by hand is lost
the next time: open an issue for it. [docs/looks.md](docs/looks.md#icon-and-splash) has what may not change in them.
