# Tracking

What is written here is on people's lists at the trackers, and can't be taken back by an update. A change to what is sent needs
its tests and a review. What we put right in Mihon's own tracker files is in [PORTING.md](../PORTING.md#keep-ours).

## Writing to a list

- **Never add an entry by `Tracker.register` unless the user picked it.** Mihon's `bind` sets an entry that is there to Reading.
- `ListEntry` asks `Tracker.listed` first and only writes an entry that isn't there. `ListChanges` changes an entry as `listed`
  gives it, never as the app has it: a tracker gets status, progress, score and dates together.
- The selectors for a chapter, score or date send `asListed(tracker, track)`, as the entry stored here may be older than the
  list.
- How far a series is read is `ReadPlace`'s to say: up to the first chapter left out. Nothing sends more by itself.
- A server of one's own (Komga, Kavita, Suwayomi) marks its chapters read up to what it is sent, so a status never sends it more
  (`ListChanges.catchUp`).
- **A request that failed is never "not on the list".** `listed` throws when it can't read the list, and `FailedAnswers.check`
  finds GraphQL's failures.
- **Private entries hold adding back.** One private entry makes all new ones private. While a tracker with private entries can't
  be read, nothing is added but what the user picked by a tap. That goes for the lists a series is linked on too: what is
  stored here may be older than the site, so they are read before the first public entry is added (`ListEntry.keepPrivacy`).
- **Undo takes off only what was added by itself then,** on the same account, if the user neither read on in it nor changed it
  (`Added`). Else only the link goes.
- What was picked for one account isn't put on another's list (`Pick.account`).
- Adding many series at once must not call `onAdded` for each.

## Logins

- `Logins` alone says who the user is logged in as, which login is lost and which he ended himself. Ask it, not
  `Tracker.isLoggedIn`; only the trackers themselves, and what wraps them, know that.
- A login is lost where the library waits for it or its series are linked there, and nobody is logged in: the site turned it
  down, or a restore brought the links without it. Logging out by hand (`neiro.track.logOut`) is no loss.
- An answer the site didn't give, or one that only wants a check, is never a login turned down.
- More, Home, the Library, Restored and the settings name the lost ones from `Logins.lost`. "Not now" holds until one is lost
  anew.

## How far it goes by itself

- `TrackingAnswers` has what the user said for all series: the trackers new ones are added on, whether he is asked about the
  others, and MangaBaka. `askedAbout` is empty while nothing is added by itself: that was Ask first once, and is Off now.
- Off in the settings also takes out the trackers he is logged out of, or adding would begin again with the login.
- Automatic without asking is an older answer. It is kept and named, not offered.

## May it go there

`TrackFinder.open` alone says where a series may go right now: locked, incognito, left out, private. It is asked when something
is about to be written, never before, and never answered from what a row or the scan knew.

What the user said about a series is in its settings, and so in backups: trackers it is kept off (`TRACKERS_UNLINKED`), what was
asked (`TRACKING_ASKED`), the score the user picked (`TRACKING_SCORE`) and links found by the catalog (`TRACKERS_MATCHED`).

## Which entry it is

`SeriesIds` alone says which ids a series is known by: those its source names and those of the entries it is linked to. Either
leads to the other trackers by MangaBaka, in a scan, on the Track page and while reading.

- Where MangaBaka contradicts any of them (`SameSeries.differ`), nothing is added.
- Where the source names another entry than the series is linked to, the source's ids don't count, and nothing is added by
  itself. The link still leads on when the user tracks the series on its own page.
- On the trackers the library is tracked on, a started series also follows when its page is opened, by an id of its source or
  by a link, without a scan or a chapter read.
- An entry of MangaBaka's may have been merged into another: it is asked by its own id first, which follows that.
- A match by title alone is no id: it waits for the user's check, and counts once he linked it.

`PreviewSourceHooks.onDetails` tells of a new id a source names. An update without details still stores the source's ids
(`SourceLink.keepIds`), or the series loses them.

## The library scan

- `LibraryScan` goes through the series in three steps: ask their sources for ids, follow ids, look titles up in the catalog.
  What is found by title is only ever offered: nothing is tracked by it without a tick.
- `ScanStore` has where each series is, also outside a scan. It isn't in backups. There is one scan: a door opened while one
  runs goes first in it.
- What the user skipped or took off is listed, never gone through by itself. What the user does on a series' page is told to
  `ScanStore` at once.
- What was unticked in Ready and Check is in `ReadyChoices`. If that can't be read, everything is unticked and private.
- `SourceAsked` keeps series from being asked for an id again and again. A series that gets another source is taken out
  (`MigratorStore.move`).
- A source that answers 429 or fails three times in a row is left alone.

## The series page

- `TrackingOnPage` starts `SeriesTracking` once the page has opened, and is the only place that may. Until then the page keeps
  the row's room.
- A question comes by itself only on a page nobody touched.

## A new tracker

- An override of `Tracker.listed`, which writes nothing and throws when the list can't be read, and a case in `ListEntryTest`.
- Its id in `SourceLink.TRACKERS`, its site in `siteOf`, its words for a status in `ListStatus`, its `DetailsSite` in
  `TrackerDetails`.
- If its dates can be a year alone, or its update replaces the whole entry: see what the others do with `SiteDates`.
- A second login for details uses the tracker's own `interceptor`. Two of them renew the token behind each other's back, and the
  user is logged out.

Anime-Planet is ours (`neiro.track.AnimePlanet`, id 1001). Only a page of the site with an empty `TOKEN` logs out. A check by
Cloudflare leaves the login, and chapters wait in Mihon's `DelayedTrackingStore` until it is passed.
