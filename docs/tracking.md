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
- What was picked for one account isn't put on another's list (`Pick.account`), nor what was picked for one series on for
  another that has its library id since (`Pick.series`). What moves series to another address in place does so in
  `AutoTracking.whileMoving`, or their picks are dropped.
- Adding many series at once must not call `onAdded` for each.

## Logins

- `Logins` alone says who the user is logged in as, which login is lost and which he ended himself. Ask it, not
  `Tracker.isLoggedIn`. Only what has the tracker in hand does: `Refusal`, which judges one error, `TrackerDetails`, which needs
  the site's session, and Mihon's own files.
- It keeps two facts apart. **Turned down:** the site doesn't take this login. Only another login, or the site taking it after
  all (`taken`), ends that, never a setting. **Awaited:** the library or a pick waits for a login there, whatever became of it.
- A login is lost where it is turned down or awaited, or where series of the library are linked and nobody is logged in, as
  after a restore. Logging out by hand (`neiro.track.logOut`) is no loss.
- `reportLogin` tells it of a login that is turned down while he reads, edits or opens the settings. No connection, or a site
  that only wants a check, is never that.
- More, Home, the Library, Restored and the settings name the lost ones from `Logins.lost`. "Not now" holds until one is lost
  anew.
- What is stored as a password is a token or an id: no field shows it.

## How far it goes by itself

- `TrackingAnswers` has what the user said for all series: the trackers new ones are added on, whether he is asked about the
  others, and MangaBaka. `askedAbout` is empty while nothing is added by itself: that was Ask first once, and is Off now.
- **A setting never looks through the library.** It is for new series. Only what says so does: Add, Scan, Track, the question
  after a login, and a new login where new series are on.
- Off in the settings also takes out the trackers he is logged out of, or adding would begin again with the login.
- Automatic without asking is an older answer. It is kept and named, not offered.

## May it go there

`TrackFinder.open` alone says where a series may go right now: locked, incognito, left out, private. It is asked when something
is about to be written, never before, and never answered from what a row or the scan knew.

What the user said about a series is in its settings, and so in backups. `Wishes` alone writes them: the trackers it is kept off
(`TRACKERS_UNLINKED`), what was asked and which entries it isn't (`TRACKING_ASKED`), the score he picked
(`TRACKING_SCORE`), and the chapter of a list he waved off on the page (`TRACKING_WAVED_OFF`).
**What can't be read keeps the series off all trackers,** and is never read as "nothing said".

## Which entry it is

`Identity` alone says which entry a series is, by its ids (`ids`) or by its name (`byName`), and how that is known. Nobody else
asks MangaBaka for what the app does by itself, and it asks for no series that is locked, Local or in incognito. Then it answers
null, which is no "there is none", and a page says "no match" only once MangaBaka was asked. His own tap on Track for such a
series is his word: then its ids are asked (`isHisWord`). Ids are those the source names and those of the entries the series is linked to.

- Where MangaBaka contradicts any of them (`SameSeries.differ`), nothing is added.
- Where the source names another entry than the series is linked to, the source's ids don't count, and nothing is added by
  itself. The link still leads on when the user tracks the series on its own page.
- On the trackers the library is tracked on, a started series also follows when its page is opened, by an id of its source or
  by a link, without a scan or a chapter read.
- An entry of MangaBaka's may have been merged into another: it is asked by its own id first, which follows that.
- **How it is known goes along (`Proof`):** the user's own pick, an id of its source, title and author, or the title alone. What
  is found by an entry is never known better than that entry. Only the first two lead to another tracker by themselves. Behind
  the others the series is in Ready without a tick, as "Title only".
- `LinkProofs` has that for each link, in `TRACKERS_MATCHED`. A link an older version named there counts as by title only.
- **By its name** MangaBaka is asked for the title, then the source's own title, and for up to five other names only when it has
  nothing by those. `MangaBakaCatalog.called` uses an address that is still a beta, and searches instead once that is gone or
  says something unreadable.
- `SameSeries.judged` says what speaks against an entry (`Doubt`): a novel, another author, another season, color version or
  edition, far more or fewer chapters, an entry on another tracker. Title and author are only enough with nothing against it
  and both numbers of chapters known. Measured over 1,195 series with their ids hidden: one in a thousand ticks is wrong where
  MangaBaka has the series. Where it lacks it, 1.1% get a tick at another entry, mostly a sequel or an older version by the same
  author. So nothing is tracked by it without his Track.
- `SeasonName` has the ways a season or part is written. Only the titles count for it: looking through the other names too cost
  6 right ticks and saved no wrong one. The genre "Full Color" says nothing either, most webtoons have it.
- A match by name is no id: it waits for the user's check, and counts once he linked it.

`PreviewSourceHooks.onDetails` tells of a new id a source names. An update without details still stores the source's ids
(`SourceLink.keepIds`), or the series loses them.

## The library scan

- `LibraryScan` goes through the series in three steps: ask their sources for ids, follow ids, look titles up in the catalog.
  What is found by title is only ever offered: nothing is tracked by it without a tick and his Track.
- Check says for each why it may be the series, or what speaks against it. A tick is set only for title and author. **What he
  only saw isn't answered:** it stays in Check. Only a tick he took off himself is "it isn't this one", and then that entry isn't
  offered for the series again.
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
