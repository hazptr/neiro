# Series

## Which chapters show

- One upload for each chapter by default. What a series shows is `SeriesListFilter`'s to say: groups, languages, uploads, kept
  rows. **Don't read those settings yourself to work it out.** Our classes get `SeriesListFilter`, `ShownUploads` or
  `ChapterListCounts` by constructor, Mihon's files go through `SeriesLists`.
- What handles chapters outside the list goes by it too: new chapters of an update, marking as unread, downloads ahead,
  History's next chapter, the library's counts.
- Hidden languages are no filter: the line that says "filtered" doesn't count them, Clear leaves them, Reset shows them again.
- `SeriesChapters` is the one rule for the rows: the uploads the settings leave, then Mihon's filters and Locked, then the
  order. The page (`MangaViewModel`, `ChapterFilter.kt`) and the reader ask it. What is downloaded comes in as ids, which are all
  of them for a series on the device.
- `StoryList` orders and folds for the eye only. What counts, marks or downloads goes by Mihon's `processedChapters`.
- "Set as default" and Reset go through `ChapterSettings`, for ours and Mihon's. Mihon's change last, as the order of chapters
  goes by the old sort.
- Blocked groups are added to a series the first time it lists them (`ChapterUploadsSeeder`).

## Where the user is

`SeriesStand` is the one answer: Home, the tray, the library's Continue, History and "Download next" ask `PlaceReader` and show
it. `Place`, which works it out, is `internal`. **Don't look at a chapter's lock, group or language to find the next one.**

- **A locked chapter is never passed over.** With the next one locked there is nothing to go on with, whatever is open behind
  it. One that is downloaded or begun can be read, and another upload that is open stands for a locked one, but not for one the
  user picked.
- What a series' list is filtered to (read, downloaded, bookmarked, Locked) doesn't change where the user is. Hidden groups and
  languages and the choice of upload do.
- History asks for what comes after the chapter of its row (`PlaceReader.after`): that one until it's finished, then the one
  that follows it, read or not, so reading a series again goes on from there. If the following one is locked there is none.
- A chapter that is locked but begun can be gone on with, and still isn't downloaded or loaded ahead (`LockedChapters`,
  `SeriesStand.isSold`): its source sells it.
- A series counts as begun with three chapters read. Uploads of one chapter count once.
- Nothing is written when a chapter opens. Who stays on screen waits for `changesAt` (`waitUntil`) and asks again.
- A chapter that opened is new from then on, and so are those behind it: nobody could go on to them before. It isn't new if
  another of its uploads could be read before, unless the user picked the one that opened. One that was downloaded or begun while
  it was locked still counts as new when it opens.
- With Downloaded only in All uploads, a downloaded upload that is open stands for a locked one wherever its row is.

## Further on a tracker

"Read to 32 on Kitsu · Mark 4–32 read" stands on the page's button where a list is further than `SeriesStand` is here and reading
goes on after that. The button stays where it is until he marks them. `ReadOnList` decides, `FurtherOnList` gathers for it.

- It goes by what is stored of the links and asks no site. Only trackers he is logged in to count, and no server of his own, which
  marks its chapters here itself. Nothing for a series that is locked, Local or in incognito.
- **In doubt it says nothing:** the list's chapter isn't here, nothing that can be read follows it, the entry has far fewer
  chapters than the source or as many volumes as chapters, the source numbers its volumes as chapters, or the numbers start over
  here. Of several lists only the furthest is looked at: if that one makes no sense here, the others aren't asked.
- With a chapter read here at the list's number or above, the list isn't further, wherever his place is.
- Locked chapters up to there are marked too: he read them elsewhere. Skipped ones behind his place stay unread.
- `ReadMarks.markFromList` tells no tracker, and the mark itself has the series put on none. But the series counts as started from
  then on: the next time its page opens, or a scan comes, it goes on the other trackers his library is on, at the chapter it is
  read to here, and a server of his own hears of it at the next refresh.
- The chapters are read anew at the tap, so Undo leaves what he read since alone. Downloads go as with any mark, once Undo is gone.
- × keeps the number with the series (`Wishes.waveOff`). Nothing up to it is said again, whichever list has it, only what is further.

## What the reader goes through

`ReadingList` is what next, previous, "delete after reading" and the download ahead go by. It is the list of the page, always in
reading order, with the reader's own settings as `ReadingRules`:

- The chapter that is open is always in it, also one of a hidden group or language.
- Chapters that are read, filtered on the page or duplicates are skipped only if the user has it so. Hidden groups and languages
  and the choice of upload count without that.
- What is downloaded is asked as on the page: by the series' own address, so the files of another series in the same folder don't
  count, and all of a series on the device does. Right after a start the reader waits until the downloads are read from disk.
- What is downloaded ahead are the unread ones from the next chapter on, whatever the reader skips. If that one is read, they
  are the first unread ones of the series.

It shares list and order with `PlaceReader.after`, but isn't the same question:

| | The reader | `PlaceReader.after` |
|---|---|---|
| The next chapter is locked | goes there, and says why it doesn't open | nothing comes next, or its open upload |
| In All uploads | another upload of the same chapter comes next, unless duplicates are skipped | the next number |
| Unread ones a migration brought | are in it | aren't, they are still to match |

**The same chapter** in the reader is one of its `Duplicates`: what it skips, marks as read along with a chapter and deletes
along with one. Only what the list takes for uploads of one chapter (`SameChapter`) can be one, whatever the titles and groups and
also in a hidden group. A wrong answer costs a download here, so these are two chapters though the list may fold them:

- One name says another season than the other, or a season where the other says none.
- One is an extra whose name leaves the number out ("Extra: At the Beach", given as 12).
- The numbers aren't written the same (1.1 and 1.10, 19a and 19.1), or the volume fields differ.

If a group has a number twice under different names, the list can't tell which of the two another group's upload is. Then none of
them is the same as another here either.

## Numbers and order

- Mihon's `Chapter.volume` and `number` are `MangaOrdinal`, where 1.10 comes after 1.9 and 19a isn't 19.1. Ours reckon with a
  plain number, by `neiro.chapters.ChapterNumbers`: 1.10 is 1.1 there and 19a is 19.1. Our tables and backup fields keep them as
  text.
- An older version may have stored -2 for a chapter without a number: ask `isRecognizedNumber`, not whether `number` is null.
- `NumberOrder` alone says how chapters go by number. Volumes come first only where every chapter with a number has one, and that
  is asked of the whole list, not of what a filter left. So `getChapterSort` wants all chapters but the excluded groups'.
- Mihon's `Chapter.isDuplicateOf`, by which a refresh hands read marks, bookmarks and dates on, isn't `ChapterIdentity.same`,
  which moves downloads: that also wants the same groups, language and name, and with a volume on one side only it is another
  chapter.

## The page

- `neiro.story` draws all but the chapters' actions. `Story` is made once from `MangaScreen`'s parameters and handed to both
  layouts.
- `SeriesAhead` reads a series from the moment a finger is on its cover. `SeriesModels` makes its view models then too, if
  nothing has to be fetched.
- What takes longer with more chapters is in `ChapterWork`, off the main thread. The page draws from that alone.
- Each list in `MangaScreen` needs `story.listArrives`, `story.rows`, `storyEnd`, `storyTail` and `unfolding`, or what unfolds
  and the opening from the cover break.
- The opening finds its screen by `NavEntry.contentKey`, which starts with the route's name.

## Edited details

What the user changed is a row of `neiro_series_edit`, beside Mihon's columns, which keep what the source says. The repositories
put it on what they hand out, so all of the app shows, sorts and searches by it. `Manga.given` has the source's values.

**Whatever goes to a source, into Mihon's columns, into a backup's own fields or names a download folder takes the source's
values:** `sourceTitle` for the title, `asGiven()` for all of it.

- Taken off in `Manga.toSManga()`, `insertNetworkManga`, `RestoreRepositoryImpl.restore`, `MangaBackupCreator` and for the
  series `UpdateMangaFromRemote` hands to `SyncChaptersWithSource`. A new way out needs it too.
- `DownloadManager.downloadChapters` reads the series anew: the library update hands on the one from before, with an old title
  and so an old folder.
- A copy of a series under another title of its source's is `manga.asGiven().copy(title = …)`. With its edits on, `sourceTitle`
  stays the old one.
- `scripts/check-boundaries` names a folder that is asked for by the title that shows.
- Our own SQL on title, author, artist, description, genre, status or cover asks `SeriesEditStore` itself.
- The editor stores only the fields that changed, so two editors of one series keep each other's (`EditWriter`).

## Pictures

- A cover the user gave is Mihon's custom cover, and the edit has its link. **Whatever changes a custom cover goes through
  `seriesPictures.replace`,** or the link and the picture don't belong together any more, and a restore brings the wrong one.
- An address with a login, key or signature in it is never kept as a link (`isLinkToKeep`): it would be in the backup. The
  picture is kept as a file. A home server's banner is always a file.
- What an edit names may come out of anybody's backup. It loads through `asStranger()`: no cookies, no WebView, nothing in the
  user's own network.
- Banners from a file are in `banners/custom`. Those no edit names are deleted at the start.
- A source's covers that are `file://` are read from the decoded path.

## To another source

- **`TakesAlong` is the one list of what a series takes along. A new thing that is kept for each series goes into it,** and so
  does what Mihon adds to `MigrateMangaUseCase`. The source migrators (`LibraryMerger`) go by it too.
- A series isn't migrated to itself: `plan` refuses it, as Mihon's manual search allows it.
- **A file that can't move stays with the old entry, and the entry in the library.** `deleteOld` is always false.
- Marks, categories and links are written through `downloadMoves.first`, in the transaction that writes the move's journal: all
  or nothing. Use the repositories there, as Mihon's interactors keep a failure to themselves.
- `MigrationEnds` ends a migration, also after the app was ended in the middle of it. `MigrationHost` looks for one left half
  way at each start.
- A series' settings are stored by source and url. They follow a source migrator's move by themselves, a migration only by
  `TakesAlong`.
- A source migrator moves no files: they stay in the old source's folder, and the message says how many.

## Names

`SeriesName` compares series by title, other names and tracker ids, `SearchByName` searches by the other names when the title
finds nothing, three at most.
