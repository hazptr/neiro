# Setup, sites, extensions, releases

## Privacy

`site/privacy/index.html` says what the app asks, sends and stores. A new request, permission, stored value or library that asks
for something changes it in the same change. It also says when the app asks a source, a tracker or the catalog by itself.

## Setup and restore

- Mihon's onboarding isn't called. `neiroHome` draws ours: `SetupFirst` for a new install, `SetupWays` once after an update from
  before there were looks.
- **While a backup is restored, nothing else of the app is open.** `RestoreHost` covers everything until the end was seen,
  `RestoreIntents` keeps a link or shortcut until then, and a notification opens no chapter.
- A restore is Mihon's worker, started by `neiro.setup.Restore` alone.
- A backup's app and time are read from its file's name (`findBackups`). `Restore` keeps the time, as a copy has another name.
- While the restore's page is before the user, no notification says how it ended (`Restore.isSeen`).
- Automatic backups without a folder go to Documents/Neiro (`DocumentsBackups`), where they stay when the app is uninstalled.
- A missing source is got in place of reading wherever its series would open: Home, the library's card, the series' page and
  both pages of the reader that say a chapter failed. Never in front of a chapter that is on the phone: it goes by the one the
  button opens (`SeriesStand.opens`) and follows the index of downloads.
- Whether there is any source to read from is asked of `MissingSources.hasSources`: a disabled extension is installed and has none.
- A source the user leaves out by its content warning isn't missing, and nothing offers to get it.
- The reader keeps the source it was opened with, so it opens again, once, when that is there and the user is at the chapter
  that failed (`ReaderReopens`). Between two chapters the high quality reader says that one
  failed only while its source is missing (`GetsSourceBetweenChapters`).
- A series is only offered to migrate once every store answered (`Listed.isAll`).
- Over the tabs of Home and the Library the sources come after what is under way and before a login that is lost. "Not now"
  holds until another source is missing; Browse says it all the same.
- Android 11 ends the app once it may install. What was wanted goes on at the next start (`MissingSources.goOn`), also under
  the restore's page.
- `NeiroStartup` is called from `App`. Its work in the background never holds up the start.

## Site checks

Cloudflare asks in a dialog of ours (`checkDialog`), or in the page that needs the site. The code under it is
`mihonapp/mihon#4351`, taken over ahead of Mihon. When Mihon has it, these stay ours:

- `checkDialog()` first in `CloudflareChallengeDialog`. `SiteChecks` alone knows the queue.
- `AsksUser`: only what the user is waiting for may ask, and nothing of the same action asks twice. Library updates, covers and
  downloads ask by a line (`inBackground`), what isn't marked doesn't ask. `followAsker()` in `NetworkHelper` ties it to the
  requests, `canAsk` and `turnDown` in the queue go by it.
- Pages that show a check themselves: `SourceLoading`, `ReaderCheck`, `searchChecks`. A page that was left asks nothing more
  (`AskingPage`).
- In `CloudflareInterceptor`: `CheckLock` in place of its lock, whose time limits stand still while someone waits; `awaitUser`,
  which ends when nothing wants the answer any more; nothing shown for a cancelled request or a WebView without isolated worlds;
  `turnDown` when a check wasn't passed or didn't help; a check that was passed counts though the address answers with an error;
  the check ends when the site's page starts.
- No toast about an old WebView for a check the user was shown.
- The setting is called "Cloudflare checks", without a line under it.

A device that is offline says so, whatever a source made of the error (`OfflineErrors`).

## Extensions

- **Every class an extension may make needs a keep rule** in `source-api/consumer-proguard.pro`, or the shrunk app changes its
  constructor and the extension fails. Debug builds don't show it.
- `ExtensionAutoUpdates` only updates where Android won't ask. Those are left out of the notification.
- A store is added in one dialog wherever that is (`AddStoreDialog`), which says why it couldn't be in our words
  (`storeProblem`). After one from a link Browse opens with the sources to get.
- Source migrators (`SourceMigratorRunner`) run once an extension's new version is loaded.
- Related titles are asked for by reflection (`RelatedTitlesSupport`), so `source-api` stays Mihon's.
- `TrustedSigners` has the keys of the stores that are trusted from the start.

## Releases

- The version is Mihon's and `release` in `neiro.properties`. The version code is Mihon's times 100, plus that.
- `v<version>` is a release, `next-<number>` one for the test channel (`next` in `neiro.properties`, its own build type and
  package). Both are built and signed on GitHub.
- **A file of a release that isn't an APK has no ABI in its name.** Every version out there looks for its update by that
  (`ReleaseServiceImpl.getDownloadLink`) and would take it for the app.
- `SelfUpdate` installs an update with its profile. Installed by F-Droid or another store, the app doesn't look for any
  (`isFromStore`).
- **The F-Droid repository has a signing key of its own,** apart from the app's. With another one, everybody who uses it has to
  add it anew. `pages.yml` builds it from the last three releases.
- `neiro-prof.txt` lists the code of our screens that phones compile at install, without what Mihon's `baseline-prof.txt` has.
  To make it again, drive `:app:assembleNonMinifiedFoss` through its screens in each look and take what `pm dump-profiles
  --dump-classes-and-methods` names.
- When a feature changes, its line is in `.github/README.md`, the store's `full_description.txt` and `site/index.html`.
