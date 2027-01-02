# What is stored

People restore backups of years ago and never clear the app. What is stored once is there for good.

## Our tables

Declare each in `NeiroTables` and use it through `NeiroDb`. The comments of `NeiroSchema` and `NeiroTables` have the reasons.

- **No foreign keys.** After a migration Mihon's driver checks the whole database for broken ones and doesn't open it if there
  is any, and a migration that deletes series leaves one.
- **A column that points at a series, chapter or category is a `Ref`.** Mihon gives the highest id again once it is deleted, so
  a row that outlives its series belongs to the next one. `NeiroSchema` makes a trigger of the `Ref`, and sweeps what points at
  nothing.
- **The triggers are `TEMP`,** made at each open and never stored. One in the file would name a column that a migration of
  Mihon's drops, and the app couldn't open its database any more.
- **Never drop or rename a declared table yourself.** The triggers name it, so deleting any series would fail until the next
  start. Retire it through `NeiroTables.legacy`. Its `Migrate` may rebuild it.
- **A table that is a `Parent` is never written with `REPLACE`.** What that deletes fires no trigger, so the rows below it stay.
  Use `ON CONFLICT … DO UPDATE`. `NeiroDb` refuses the other.
- SQL on Mihon's tables goes through `NeiroDb` too, with `mihonChanged` after a write, or Mihon's lists don't hear of it.
- **`NeiroSchema.onOpen(this)` stays in the driver's `onOpen`** (`DatabaseBindings.kt`), before `isMigrating`. Later, a series
  could be deleted before the triggers are there. It never throws: if our setup fails, Mihon's database opens all the same.
- `reading log`: `ReadSitting` and `ReadSeries` have no refs on purpose, as they outlive Mihon's rows.

### After a merge

The compiler doesn't check SQL in `NeiroDb.query`. When a migration of Mihon's renames or retypes a column, look for its name in
`neiro`:

- `neiro_series_setting` and the kept chapters go by `manga.source_id` and `manga.remote_url`. With a renamed column, tables
  that name it are skipped.
- `ScanStore` names `remote_number` of `chapter`, and columns of `manga` and `manga_track` (`ScanStoreTest`), `HomeData` reads `state_chapter_next_update` as an
  epoch day. `StandQueries` names columns of `chapter`, and the number of `ContentAccess.Scheduled` (`StandQueriesTest`).
- `DatabaseBindingsTest` opens databases of older Mihon versions through the real binding.

## Backups

A backup of ours has to restore in Mihon and one of Mihon's in Neiro. `scripts/check-backup-compat.sh` compares the models.

- **Mihon's fields are never removed, renumbered or given another type.**
- **Ours have numbers from 9000 up,** a block of 100 for each feature. A number that was used once is never used for something
  else.
- **Edited details are also written the way TachiyomiSY and Komikku do,** with their numbers and types, so backups go both ways.
  Should Mihon take one of those numbers, ours goes.
- **Whatever a backup holds of a series is the source's,** not the user's edit: see [series.md](series.md#edited-details).

| Number | Field |
|---|---|
| 9100 | `BackupManga.neiroPreview`, only read, for old backups |
| 9200 | `BackupManga.neiroKeptChapters` |
| 9300, 9302 | `BackupCategory.neiroParent`, `neiroLock` (1 locked, 2 hidden) |
| 9301 | was a category's picture. Not to be used again |
| 9400 | `BackupManga.neiroUploadPicks` |
| 9500 | `Backup.neiroReadingLog` |
| 9600 | `BackupManga.neiroFiles` |
| 9700 | `BackupManga.neiroEdits` |
| 602, 603, 800, 801, 802, 804, 805 | `BackupManga`: status, cover link, title, artist, author, description and genres as other apps write them |

- A new kind of data joins the phone check once a released version keeps it, in `library.tachibk` or what fills the app, and in
  the list of `Update.kt`. Else that check stays green and says nothing about it. **The backup in there is never made anew
  because it doesn't restore any more:** every backup has to restore for good.

## Settings

- Ours are ordinary preferences named `pref_neiro_*`, so backups carry them. What belongs to this device alone is app state.
- **A series' own settings** are rows of `neiro_series_setting`, by source and url (`SeriesSettings`). They go with the series.
  In a backup they are one preference, `pref_neiro_series_settings`, which `SeriesSettings` takes in whenever it appears.
- **Never a new bit in `chapterFlags`.** They go through backups to Mihon and its forks, and Mihon's "Set as default" clears
  bits it doesn't know. The Locked filter is a series setting for that reason.
- `LibrarySort` has one flag of ours, Score, `0b00111000` and `NEIRO_SCORE`. Mihon reads both as Alphabetical.
- The reader's modes: Automatic has a preference of its own, and what `HighQualityCheck` found isn't stored in Mihon's, so that
  Mihon reads the backup as its own.
- Saved filters are `neiro_saved_filters_<source id>`, in backups with the settings.
- A setting that replaces an older one carries its value over at the start and after a restore, as an old backup brings the old
  one back (`HomePreferences.carryOldTabs`, `TrackingAnswers.carryOld`, `NeiroStartup.carryContentRatingLimit`).
- What a class is called can be stored: a saved scan names `TrackScope`'s classes, WorkManager the workers. Keep their packages
  when they move.
- A new setting gets a `NewSetting` entry with the version code of its release, for the dot that shows it.

`PreviewStoreMove` moves values of older versions into Mihon's columns, one series in a transaction. Its tables aren't declared
on purpose, or the setup would make or drop them while it runs.
