# Neiro

An Android manga reader in Kotlin and Compose, built on Mihon.

| Read | When |
|---|---|
| this file | before you write any code |
| the file in [docs](docs/README.md) for your area | before you change that area. It has what you can break without noticing |
| [PORTING.md](PORTING.md) | before you touch a file of Mihon's, and when you merge a new Mihon version |
| [TESTING.md](TESTING.md) | to pick what to run |

## Layout

`eu.kanade.*`, `mihon.*` and `tachiyomi.*` are Mihon's packages, `neiro.*` are ours, one package for each feature.

- `app/`: the app: screens, reader, downloads, trackers, backups. Ours in `app/src/main/java/neiro/`
- `neiro/series/`: our rules for series, chapters and downloaded files, without Android's screens
- `neiro/tracking/`: our rules and stores for tracking series, which know no screen, worker or tracker of the app
- `neiro/testing/`: what our tests share
- `neiro/device/`: the checks on a phone, and the source they read
- `domain/`: models and use cases
- `data/`: the database, our tables in `neiro.data.db`
- `core/`, `core-metadata/`: network, storage, preferences, archives, navigation, ComicInfo
- `presentation-core/`, `presentation-widget/`: shared Compose parts, the home screen widgets
- `source-api/`, `source-local/`: what extensions build on, and local series
- `i18n/`, `icons/`: strings and icons
- `gradle/`: versions, ours in `neiro.versions.toml`
- `scripts/`, `strict/`: merging Mihon, and our checks
- `site/`: the website and privacy policy

## Who owns what

Before you write: which part owns this? If its answer is wrong, change it there. Don't work it out a second time.

| Question | Owner |
|---|---|
| Which chapters a series shows, and how many | `SeriesListFilter`. Its rule is `ChapterListFilter` in `:neiro:series`, `ShownUploads` and `ChapterListCounts` go by it |
| In which order, and what the reader goes through and downloads ahead | `SeriesChapters` in `:neiro:series`, for the page and the reader. `ReadingList` gathers the facts for the reader |
| What the reader skips, marks or deletes as the same chapter | `Duplicates` in `:neiro:series`: by `SameChapter`, as the list folds uploads, and stricter |
| Where the user is in a series, what comes next, and when that changes | `SeriesStand` in `:neiro:series`. `PlaceReader` gathers the facts for it |
| Whether a tracker has a series read further than it is here | `ReadOnList` in `:neiro:series`. `FurtherOnList` asks it for the page |
| Which series of the library may have something to read | `StandQueries` in `:neiro:series` |
| In which order chapters go by number | `NumberOrder`, in `domain` |
| Which chapters to download | `SeriesDownloads`. The next ones are `PlaceReader.ahead` |
| Whether a chapter is downloaded, deleting files | `SeriesFiles` |
| Whose a downloaded file is, and what may be deleted or moved | `DownloadIndex.taken` in `:neiro:series`. `StoredFolders` has where the files are |
| Moving what was picked in Manage downloads | `MovePicked`, and `MoveToLocal` |
| Files that fit several chapters | `UnclearDownloads` |
| Which folder downloads are in | `DownloadLocation`. `FolderRequest` asks the user for one |
| What the download queue waits for, and what failed | `DownloadQueue` |
| What the user changed of a series' details | `SeriesEditStore`, in `data` |
| A series' own settings | `SeriesSettings`; a class takes the smaller `SeriesSettingStore` |
| What a series takes along to another source | `TakesAlong` |
| Marking as read, with Undo | `ReadMarks` |
| Adding a series outside its page | `AddSeries` |
| Which series are locked or hidden | `ViewLocks`, which publishes them to `HiddenSeries` |
| The category above another | `CategoryParents` |
| The library scan, and what waits for the user's tick | `ScanStore` and `ReadyChoices` in `:neiro:tracking` |
| Who the user is logged in as, and which login is lost | `Logins` in `:neiro:tracking` |
| What he said about tracking, for all series | `TrackingAnswers` in `:neiro:tracking` |
| What he said about one series: kept off, private, asked, not this entry, a chapter waved off | `Wishes` in `:neiro:tracking` |
| Which entry a series is, and whether MangaBaka may be asked about it | `Identity` in `:neiro:tracking` |
| What a link was made by | `LinkProofs` in `:neiro:tracking` |
| Where a series may be tracked right now | `TrackFinder.open` |
| Links made without the user's search, new entries on a list, changes to one | `AutoTracking`, `ListEntry`, `ListChanges` |
| Which sources of the library are missing, and how each can be had | `MissingSources`. Where a series would fail stands its `GetSource` |
| What there is to do, and in which order it is said | `Needs` |
| A site that asks for a check | `SiteChecks`; `AsksUser` says which requests may ask |
| What is drawn in each look | `LookParts` and `AppLookParts` |

`:neiro:series` and `:neiro:tracking` know neither each other nor `app`. What one needs of the other, `app` hands on. Each of
our tables has one store, and SQL on it stands there.

## Mihon's files

Mihon's file gets a call of one line, and ours does the work. Don't tidy around it, don't rewrite Mihon's lines, don't delete
what we stopped using. Some areas are to become ours whole, and there it is the other way round: Mihon's files go and ours are
written our way. [PORTING.md](PORTING.md#areas) says which is which.

## How we write code

**A screen asks a question and shows the answer.** If it has to know a reason to work something out, the question is asked at
the wrong place. Home that takes a list of chapters and picks the new ones itself has to know about locks, hidden groups and
languages, and so has the next screen. Hand out answers, not material. About to write a second `if` for the same reason? Look
for who should have known.

Don't copy the way Mihon's code does these, nor older files of ours that still do:

| Instead of | Do | Look at |
|---|---|---|
| a class or composable that fetches what it needs (`metroGraph`, `.instance`) | the constructor gets it. A page makes its view model, a worker or receiver fetches once and hands on | `SeriesListFilter`, `Tracking` |
| one view model for everything | one per page. It holds what is shown, selected and open, and turns a tap into one call to the owner | `EditDetailsViewModel` with `EditSession` |
| a view model that hands out its stores | values and functions. A store is `private` in its owner | the same |
| deciding while drawing | a plain function: facts in, answer out, without `suspend`, clock, network, database or `Context` | `SeriesStand`, `TrackLists` |
| several writers of one fact | one owner with `change(id) { … }`, in one transaction | `SeriesEditStore` |
| objects anybody can change | a `data class` of `val`s. The owner makes the next one | `EditSession` |
| a base class with rules | an interface for what differs, a function for what is the same | `DetailsSite` |
| a use case class that passes one call on | ask the repository or the owner | `SeriesListFilter` |
| settings read on the way | read once, in one place, into one value that the rules get | `ChapterListFilter.Settings` |
| asking by title, group or file name | ask with the chapter or its id | `DownloadIndex` |
| "call this holding the lock" | the function takes its lock and does the whole thing | `SeriesEditStore.change` |
| an `internal var` that tests replace | a constructor parameter: a dispatcher, a clock, a `fun interface` | `TrackPageModel`, `StartFolder` |

- **State:** one immutable state in one `StateFlow`, worked out before it gets to the screen.
- **Nothing waits for data on the main thread.** No filter, sort or map in a composable, `remember` or `derivedStateOf` over
  what grows with the library, the chapters or the sources. Do it in the view model's flow, with `flowOn`. A page is there at
  once, and its data comes in. No `runBlocking`, but where Android or a library wants an answer on a thread of its own
  (`MusicDataSource`).
- **Errors:** what the user can act on is a type (`Refusal`, `QueueWait`) and becomes words in the screen. "I don't know" is
  never an empty list: where files are deleted or a tracker's list is written, it stops the work. Catch where something is done
  about it, else let it through. `CancellationException` always goes on, so no `runCatching` around what suspends.
- **Where code goes:** a new rule for series, chapters or files starts in `:neiro:series`, one for tracking in
  `:neiro:tracking`, a table in `data`. What needs the app is a thin file in `app`.
- An interface needs a second user, a test or a module's edge. No option or fallback for a case that doesn't exist.
- What Mihon's code knows is kept when you replace it: the order of its writes, its retries, what it does for single phones.
  List that first, each with a test or a reason why it can go.
- Different for its own sake is no goal. Constructor injection with Metro, flows from the database, repositories, WorkManager
  and Compose's `remember` for what is only on the screen are fine as Mihon has them. So is a long file with one job.
- Full words for names. If a workaround needs a paragraph to explain it, fix the code instead.

A file of ours that does it the old way is put right when a change has it open for that reason. New code doesn't add to it.

## Working

- A feature starts with what somebody wants to do. Walk it tap by tap, from there to having it, before you build and again when
  it's done.
- Read the code around a change first, and look for something to reuse.
- Do what was asked and nothing beside it. Mention other problems you see, don't fix them.
- If there is a simpler way, say so. If something is unclear, ask. Don't state what you haven't checked, and say what you
  couldn't test.
- If a fix needs more than three files with rules in them, the line between two parts is wrong. Say so.
- Never name a source, its site or a series from one: not in code, tests, strings, docs or commits.
- A new request, permission or stored value goes into the privacy policy (`site/privacy/index.html`) in the same change.

## Checks

| When | Run |
|---|---|
| While working | `./gradlew :app:compileDebugKotlin`, the closest tests, the flows and pictures of what you change |
| Once at the end | `./gradlew spotlessApply strict`, `scripts/check-boundaries`, `git diff --exit-code -- strict/baseline.txt` |
| Whoever merges | all tests, `./gradlew neiroLint`, the shrunk build and `scripts/check-backup-compat.sh` |
| After the merge | what only a phone can show |

What can lose files, the library or entries on a tracker's list needs its tests and a review before it is merged.
[docs/checks.md](docs/checks.md) says what each check refuses. A check is there to catch a slip: getting past it with a wrapper
or another name doesn't solve what it found.

## Comments

- Most code needs none. Write one only for a reason the code can't show, in a line or two.
- Write for someone who has only the code: no history of the change, nothing from the conversation.

## Tests

- Test what a user would notice, not how the code does it. A fix for that comes with a test that fails without it, unless
  another test covers it already.
- Test a rule in its module, as a table. If that needs `mockk` or a whole world, the rule is in the wrong place.
- No sleeping and no real clock. A test that fails by chance has a cause: find it, don't rerun it.

## Commits

- One change each, with a short subject that says what it does.
- A change of who owns what, of a rule, a check or a module changes this file, PORTING.md or `docs/` in the same branch.
- Commit, push, open pull requests or comment only when asked to.
