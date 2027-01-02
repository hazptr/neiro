# Library, Home and the other tabs

## Views

- The library shows one view at a time. All is a category of its own (`LibraryViews.ALL_ID`), so that Mihon's code for "the
  current category" acts on the view. Its id must not reach the database: the dialog for categories takes only ids above 0.
- The two queries of the library are `neiroLibrary.sq`'s, a faster `libraryView.sq`.
- `HeldOrder` keeps covers in place while some are selected or a tray is open.
- `LibraryData.isLibraryEmpty` goes by the library before search and filters.

## Categories under categories

- A nesting is a row of `neiro_category_parent`, one level deep, never the default category (`CategoryParents`).
- A drop stores nestings and Mihon's order in one transaction, each child after its parent. So Mihon's lists show the same
  order.
- A restore keeps a parent that is there.
- A subcategory is a category like any other for library updates. Updating a parent updates its children (`LibraryViewUpdate`).

## Locked and hidden views

While a view is closed, its series are out of sight everywhere, in any other view too. **Whatever shows, counts, names or
exports series asks `HiddenSeries`:** lists, search, duplicates, statistics, the download queue, a source's own lists.

- **Until the locks are read, every series counts as hidden.** If reading fails, the last state stays.
- Notifications, widgets and the export outlive the session: they leave out the series of every locked view, open or not
  (`awaitNotifiable`, `isLocked`).
- **A restore never takes a lock off.** Deleting a locked parent hands its lock to its children (`carryLock`).
- What the user can't see must not be changed along: Cancel all leaves hidden downloads in the queue (`LockedDownloads`), a
  saved order puts hidden categories back in their place (`CategoryTree.withHidden`), and the dialog for categories offers no
  closed view (`openChoices`), so none is dropped.
- A hidden name is refused as taken, without saying why. "Show hidden" is there whether any are or not.
- The reader closes for a hidden series, and a page of one goes when its view locks. While a view is open, the recent apps show
  no picture (Android 13 and later).

## Library updates

- `UpdateRuns` follows Mihon's worker and keeps what became of each series (`neiro_update_*`, not in backups).
- `SkipReason` matches the worker's reasons by their strings.
- `NewChapters` is the number at New. Mihon's own counts every upload, and only says whether there is anything to count.

## Tabs

- `neiro.home` draws the bar and the pages. Updates and History are pages of Home unless they are in the bar. The navigator
  holds Mihon's routes either way.
- The result bus has one channel for each key, so only one may collect: `neiroHome` handles `TabEvent` and `ShowBottomNavEvent`,
  not `HomeScreen`.
- Every page may be composed while another is shown. What should only happen when a page is seen goes in `WhileCurrentTab` or
  `TabSeenEffect`, not a `DisposableEffect`. Flows are read by `collectAsStateWithLifecycle`. A loop asks `rememberStill`, a
  request `LocalTabSeen`.
- **Nothing that grows with the library is worked out while a tab is drawn.** It comes with its state.
- A tab is built over several frames (`TabFill`, `ListFill`), and the page before stays until it is whole. What a tab waits for
  says `KeepsLastTab`.
- A list whose first rows can change has `StaysAtStart`, or it opens below what is new.
- A list that isn't read yet is null, not empty, or the page says there is nothing.
- A new list on a tab needs our scroller, or `rememberBarList()` as its state, or the bars don't know where it ends.
- Home knows nothing of chapters. `StandQueries` names the series that may have something to read, one too many rather than one
  too few, and only those are asked where the user is in them ([series.md](series.md#where-the-user-is)).
- A series left on its first page is on Home after those the user is in (`HomeCandidate.isOpened`): any of the library, and the
  one opened last.
- Without series and sources the app opens on Browse, whatever it is set to open on (`FirstToBrowse`).
- A suggestion on Home goes by the same checks as in `Discovery`: one added there goes into `KeptRow` too.

## Browse

- One screen without Mihon's tabs (`neiro.browse`). A new screen of ours is an entry in `NeiroEntries`.
- All languages: Mihon's setting holds every code, and the ones to go back to are kept beside it (`BrowseLanguages`).
- `HiddenListings` and `HiddenSearchResults` filter pages that are loaded already again when a lock changes, without fetching.
- The search of ours extends Mihon's `SearchViewModel`. `DefaultFilters` gives each source its default saved filters.
