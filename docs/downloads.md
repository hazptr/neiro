# Downloads

Faults here delete people's files. A change to what is deleted, moved or renamed needs its tests and a review.

## Who does what

- `DownloadIndex.taken` says what of a folder may be taken. `SeriesFiles` is who to ask whether a chapter is downloaded (`of`,
  `counts`, `changes`, `find`) and who deletes. `StoredFolders` knows where the folders are and what lies in them, not whose it is.
- What the user picked in Manage downloads goes as `PickedFiles` to `SeriesFiles.delete`, `MovePicked` or `MoveToLocal`. What he
  is asked about is in `UnclearDownloads`. The page knows no folder.
- **Nothing is deleted or moved without a `Taken`.** It asks with what it wants (`Wanted`) and never works out by a name or a title
  whose a file is. `scripts/check-boundaries` refuses `DownloadProvider`, `DownloadCache`, `DownloadIndex`, `MoveFs` and their
  like outside `neiro.downloads`.

## Whose a file is

- **Ask with the series and the chapter** (`SeriesFiles`). Mihon's `isChapterDownloaded` with five arguments has only a title,
  and is good for showing something at most. Two series can share a folder, and two chapters a name.
- `DownloadIndex` says which file is which chapter, and how that is known (`Known`). What exists is for the storage and
  `DownloadCache` to say. So **nothing takes an entry out because a file is missing.**
- **Whatever writes, renames or moves a file enters it before, and takes the old entry out after.**
- A file that fits several chapters is unclear: shown for none of them. It is deleted only when the user picks it, or with all
  of a series when it can be no other's (`Wanted.All`).
- **"Nobody knows whose" never leads to a delete** of more than the file the user picked himself.
- Whose an unclear file may be is settled when it is first looked at: of those in the library, and only where none fits of those
  only browsed. A chapter that gets the file's name later has no claim on it.
- A series that comes to a folder gets no claim on what lay there and fitted nobody (`ChapterFiles.keepFrom`). What renames or
  joins folders calls it before. That note only ever takes claims away: it is no proof that a file is
  somebody's.
- A folder is named after the title the source gives, never the one the user gave: `sourceTitle`.
- Before a new title from the source is saved, `DownloadFolders.beforeRenaming` runs. After that nobody can tell whose the files
  in the folder of the new title were.
- Files keep Mihon's names and places. Two chapters with one name: the second gets the one with the hash, which Mihon reads too.
- "Reindex downloads" is the one place that takes an empty folder for an empty folder (`ChapterFiles.reindex`).

## Empty isn't "couldn't be read"

`UniFile.listFiles` gives an empty list when the listing failed. That once made an empty archive of a chapter and deleted its
pages.

- Whatever deletes or replaces by what a folder holds asks `listed()` or `MoveFs.list`, which say when they couldn't.
- `DownloadCache` keeps what it had of a folder that couldn't be listed, and builds itself anew when the root couldn't be.
- `ChapterFiles.isListed` tells a folder the user emptied from one that only reads as empty.

## Deleting

- All ways go through `SeriesFiles` (`delete`, `deleteAll`): queue, records, files, index and rows in one order. What Mihon
  changes in `DownloadManager.deleteChapters` or `deleteManga` goes there.
- Whose the files are is asked under the folder's lock and after `recover`, which ends a move that was cut short. An answer from
  before is out of date.
- A folder goes as a whole only when nothing is in it but what was listed.
- `stopAndRemove` waits until the downloader's job has ended, or it still writes where the files have just gone.
- What writes, renames, moves or deletes in a series' folder holds its lock (`DownloadFolders`). A migration holds both series'.
- Kept chapters aren't deleted along with read ones (`NotOnSource.withoutMarked`), and the user is asked first when one is
  picked to be deleted (`NotOnSource.asks`).

## Chapters the source dropped

A downloaded chapter its source no longer lists keeps its row, marked "Not on source". A migration brings downloads that are
none of the new series' chapters as such rows too. The comments of `NotOnSource.refresh`, `KeptChapters` and `ChapterIdentity`
have the rules.

- In `SyncChaptersWithSource` the order counts: `NotOnSource.refresh` right after the chapter numbers are known, before anything
  is written. `removed` keeps rows from being deleted, and the records are written in the transaction of the chapters
  (`writing`).
- A restore asks for the urls each series has before Mihon restores (`KeptChapterBackup.restoring`) and ends after its chapters
  are in (`restore`).
- Chapters handed to a source are `NotOnSource.listed`, without the kept ones. When only details were asked, `isAsGiven` tells
  that the source gave back what it was handed. Else that would count as all it lists, and chapters go.

## Where downloads are

- No folder is needed: the default is the app's own storage.
- **A folder that was picked and is gone is never replaced by the app's storage.** `DownloadLocation` tells, and the queue stays
  until it is back (`FolderRequest.holdsBack`). Read the folder through its `root`.
- The first folder picked gets all downloads (`MoveToFolder`): everything is copied, then the app switches, then its own is
  deleted. So every download is whole in the one place the app looks, at any moment.
- The picker refuses the app's own storage: a move there would delete them as those left behind.
- `StorageWrites` makes the downloader's files, and its error names the path.

## The queue

- `DownloadQueue` has the user's pause, why a chapter failed and what may use mobile data. A failed chapter stays until the user
  retries it.
- Pausing, clearing and adding wait until the queue is restored after a start (`awaitRestored`), or they change one that isn't
  there yet.
- `QueueWork` is what `DownloadWorker` runs. One that has to wait ends, and WorkManager starts it again.
- A change to the downloader's list goes through `editQueue`, or the downloader never ends, or goes on with a chapter that is
  gone.
- Chapters the source still holds back aren't queued (`LockedChapters`). `OpenedChapters` downloads them once a library update
  finds them open.
- What the app shows of the queue is in `QueueSights`, its two notifications in `QueueNotes`.
- `FolderRequest` takes the manager, the queue and `OwnDownloads` as `Lazy` and asks for them in its functions only, as they
  need it themselves. `DownloadGraphFlow` makes each of them first.
- The keys of the queue's list stay strings: Mihon's reordering goes by them.
