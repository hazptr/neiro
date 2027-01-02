# Neiro changes

What changed in each Neiro release, on top of the Mihon version it is built on. The release
workflow publishes the section for the tagged version as the release notes, which is also what the
in-app update screen shows. Group bullets under `### Added`, `### Changed` and `### Fixed`, each saying what a user notices in at most 12 words.
A Next has at most 8 bullets, a stable 12.
Keep each bullet on one line: the update screen renders a wrapped line's indent as extra spaces.

## Next 26
Back up first: an older Neiro can't open your library after this.

### Added
- Trackers that keep volumes get the volume you read
- Library search finds a series by its other titles

### Changed
- Settings > Tracking: clearer, and its choices only affect new series
- Home, More and Settings say when a tracker has logged you out
- History and Continue stop at a locked chapter

### Fixed
- Reader: a page could keep loading until you turned away
- Home notices by itself when a locked chapter opens

## Next 25
### Changed
- Home hides a series whose next chapter is locked, until it opens
- Automatic tracking: series you linked yourself go on your other trackers
- Download next stops at a locked chapter

### Fixed
- Track: novels no longer show among the matches
- An upload you picked stays picked while it is locked

## Next 24
### Added
- Cloudflare checks show in the page itself: tap the box, it loads
- Covers and library updates that need a check say so, with Verify

### Fixed
- Long strips no longer zoom when you stop and swipe on
- HQ long strip: keeps its place when you pinch far out
- Track page: counts of tracked series were sometimes off

## 0.21.3.50
### Added
- Edit details: change a series' title, cover, summary and more
- Scan library: tracks the series you have, in Settings > Tracking
- Track page: see what was tracked, and fix what wasn't
- Ask to track: a series you open asks once
- Backups keep picked covers, and edits from Komikku and TachiyomiSY

### Changed
- Downloads: the app remembers which chapter each file is
- Manage downloads: pick the chapter when a file could be several
- The next chapter's pages load sooner

### Fixed
- Downloads of chapters or series with the same name got mixed up
- Downloads that got stuck or retried forever
- Anime-Planet no longer logs you out
- HQ reader: random zooming, and whole chapters loading on mobile data

## Next 23
### Added
- Backups keep the covers you picked
- Backups keep edits from Komikku and TachiyomiSY

### Changed
- The next chapter's pages load sooner

### Fixed
- Anime-Planet no longer logs you out
- Downloads that got stuck or retried forever
- Downloaded chapters that showed as missing after a series was renamed
- HQ reader: random zooming, and the long press menu when switching apps

## Next 22
### Added
- Scan library, in Settings > Tracking: tracks your series on the trackers you said yes for. Leave the app, it goes on. Refresh metadata is part of it now.
- Track page: every series by title, what was tracked and where, and what wasn't and why, with Undo, Choose, Search or Retry.
- Check: matches MangaBaka found by title, your cover beside theirs. Nothing is tracked before you tap Track.
- Track a category (hold it) or selected series (⋮). You see what goes on your lists first, and pick the series and trackers.
- Ask to track: a series you open asks once if it should be tracked. Skip, or turn it off in Settings > Tracking.
- Edit details: change a series' title, author, tags, summary, status, cover, banner and more, from the series' menu or About. Undo, or reset to the source's.
- Edit details: Load details fills in what is blank from the trackers a series is on and MangaBaka, and offers the rest under each field.
- Edit details: pick a cover or banner from all there are, with their sizes.
- Edit details: select several series in the library to go through them one after another.
- Manage downloads: a file that could be several chapters is under Unclear, which shows its pages beside theirs. Tap the right one, leave it or delete it.

### Changed
- After a login: Ask first in place of Not now, or choose the series yourself.
- Cover menu: Delete is Reset now.
- Downloads: the app remembers which chapter each file is, and no longer goes by its name alone. A file that could be several chapters shows for none.

### Fixed
- Tracking: the bar over the tabs came and went with each series MangaBaka was asked about. It stays for the whole scan, and only for one.
- Tracking: Undo no longer deletes an entry you read on in or changed since.
- Downloads: a chapter downloaded right after another could stay queued.
- Downloads: chapters or series with the same name no longer show, replace or delete each other's files.
- Downloads: a chapter the source renames keeps its download, also when another one has its old name.
- Downloads: a folder that wrongly reads as empty no longer costs chapters the source dropped, or their read marks.
- Migrating: when the library couldn't be changed after the downloads moved, the next start finishes it.
- Material look, light: a series opened from a link, shortcut or notification has a light clock over its dark banner.

## 0.21.3.49
### Fixed
- Reader: the status bar stayed over the page on Android 17 until you opened and closed the menu.

## 0.21.3.48
### Added
- Track automatically: after you log in to a tracker, Neiro asks once if it should track your library there. Also in Settings > Tracking.
- Look up series on MangaBaka, for series whose source has no tracker links. It shows you the match before anything is tracked, and one link is enough to fill in your other trackers.
- Refresh metadata, for series added before their source had tracker links. Neiro recommends it once when it helps, also in Settings > Tracking.
- Hold Track to track privately, on trackers that have private entries.
- Trackers that keep times: pick the time of a start or finish date, not only the day.
- Locked filter in the chapter list.
- Download queue: "Use mobile data" when it waits for Wi-Fi.

### Changed
- Line look: a new logo, and its line runs out to both edges of the screen when the app opens.
- Each look has its own animations for pages, sheets, menus, tabs and lists. Switching tabs and opening the library's filters is smoother.
- Series page: tracking is one row under the cover, with your trackers, status and score.
- "Match other trackers" is now "Look up series on MangaBaka", in Settings > Tracking.
- Menus and the messages at the bottom are in the app's own look.
- Download queue: shows what it waits for, and continues after a lost connection or a full disk.
- Failed downloads are in their own group with the reason. Retry all or Remove all, Resume leaves them alone.
- A paused download queue stays paused after a library update or a restart.
- High quality reader: shaders can measure a whole page first, for example its brightness.
- New translations from Mihon.

### Fixed
- Library: covers jumped when you selected one or had a tray open.
- Library: empty after going back while a series was still opening.
- What didn't load without a connection loads by itself once it's back.
- "Next chapter around" on series that are on hiatus, cancelled or finished.
- One per chapter: a number written in two ways, like 5 and 5.0 or 19a and 19.1, counts once in the unread badge and in Updates.
- Series page: every chapter you started says its page, none a percentage.
- Reader: animated pages kept using battery after you left the app or turned the screen off.
- Reading a chapter set your tracker back when you were further along there.
- Trackers: start and finish dates are set when you begin and finish, the ones you picked stay, and they no longer move by a day in another time zone.
- Trackers: chapters read offline get the day you read them, not the day you were back online.
- AniList and MyAnimeList: dates you changed on the site were overwritten. MyAnimeList: series you removed from your list came back.
- MangaUpdates, Hikka and Anime-Planet: some updates lost your progress, note or volumes there.
- Mark as read on a notification didn't update your trackers.
- Deleting a download could take the whole series or source when the storage failed to answer for a moment.
- Downloads you deleted could download again, or leave unfinished and empty folders behind.
- Migrating: read marks, categories and trackers move together or not at all, and it says so when it doesn't work.
- After a series moved to another source, its queued chapters still came from the old one.
- The app could hang at the start after it was closed during a migration.
- Local source: some EPUB files showed the date of the file, not their own.
- WebView: sites that need a computer or a tablet no longer see a phone.
- The back gesture's animation works on ColorOS 17.

## Next 21
### Changed
- Line look: a new logo with a smoother line, in the app icon, the launch, About and notifications.
- Line look: when the app opens, the logo's line runs out to both edges of the screen.
- Material look: menus are lighter in most dark themes, so they stand out from the page or sheet under them.

### Fixed
- Deleting a download no longer takes the whole series or source when the storage fails to answer for a moment.
- Downloaded chapters no longer show as not downloaded when the storage fails to answer for a moment.
- Migrating: read marks, categories and trackers move together or not at all.
- Migrating: if the app closes while downloads move, it says what is left, and migrating again finishes it.
- Migrating: when it doesn't work, it says so.
- Migrating: a series you kept off a tracker or private stays so.
- Extensions that move your series to a new source: your tracking choices come along, and one series that fails no longer holds up the rest.
- One per chapter: a number written in two ways, like 5 and 5.0 or 19a and 19.1, counts once in the unread badge and in Updates.
- What didn't load because the connection dropped loads by itself, also when it dropped more than once.
- Series page: the chapter you are at says its page like the others, not a percentage.
- Deleting downloads: when the storage goes away meanwhile, what is still there stays in the list.
- Deleting downloads: chapters still downloading leave no unfinished folder behind.
- Migrating: no empty source folder stays when the app was closed half way.
- Library: in a grid the open tray stays in its place when you come back to new chapters.

## Next 20
### Added
- Trackers that keep times: pick the time of a start or finish date, not only the day.

### Changed
- New translations from Mihon.
- High quality reader: shaders can measure a whole page first, for example its brightness.

### Fixed
- Library: covers stay where they are while you select some or have a tray open, also when an update finds new chapters.
- Library: the number in the search field was wrong after a filter or an update.
- What said Offline loads by itself once the connection is back.
- Material look: Not now was hard to read in light colours.
- Black theme: menus stand out from the tracking sheet under them.
- Series page: with TalkBack a double tap on the status opens it, not About.
- The tracker sheet opens without a delay.
- Trackers: the start date is set at whichever chapter you begin with, also when you set the chapter by hand, and one you picked stays.
- Trackers: a series set to Completed gets its finish date, and one you picked stays.
- Trackers: a series you had finished here is Completed when you add a tracker, with the day you last read it.
- Trackers: chapters read offline get the day you read them, not the day you were back online.
- Trackers: dates no longer move by a day in another time zone, and the date picker always offers today.
- The next expected update no longer moves by a day in another time zone, and its days are counted right.
- Reading time and the app lock's delay were off when the device's clock changed.
- Local source: some EPUB files showed the date of the file, not their own.
- WebView: sites that need a computer or a tablet no longer see a phone.
- The back gesture's animation works on ColorOS 17.
- The app could hang at the start after it was closed during a migration.
- A download that couldn't be deleted looked as if it was gone.
- Manage downloads: deleted chapters that were queued downloaded again, and an empty folder could stay.
- After a series moved to another source, its queued chapters still came from the old one.

## Next 19
### Changed
- Menus have no outline and a lighter background.
- Track library is now called Track automatically. After a login it shows the covers of the series it would track.
- Series page: Status, Score and a match also close with a tap beside them, Status and Score with a tap on their title too.
- Series page: Status and Score are smaller.

### Fixed
- Switching tabs is smoother, most of all the first time.
- Menus open with their animation again. Sheets no longer vanish or jump.
- Dragging along the nav bar goes on when your finger leaves it.
- One message per library update, and messages in the reader are small again.
- Mark as read on a notification didn't update your trackers.
- Refresh metadata was recommended for series it couldn't help with your trackers.
- Series page: while a series isn't on your lists yet it says Tracking or Queued, not Reading, and those trackers are dimmed.
- Home: Try next went back to its start when you came back.
- Browse: opening the filters of a search says when some couldn't be applied.
- Series page: could stall for a moment when you deleted downloads.
- Opened without a connection, the app checks for extension and app updates once it's back.
- Downloads: a pause you had forgotten could hold up new downloads when only failed ones were left.
- Reader: animated pages kept playing and using battery after you left the app or turned the screen off.

## Next 18
### Added
- Track library: after you log in to a tracker, Neiro asks once if it should track your library there. Also in Settings > Tracking.
- Track library also gets series whose source adds tracker links later.
- Refresh metadata, for series added before their source had tracker links. Neiro recommends it once, also in Settings > Tracking.
- Look up series on MangaBaka, for series whose source has no tracker links. It shows you the match before anything is tracked.
- One tracker link from the source is enough, MangaBaka fills in the others.
- Hold Track to track privately, on trackers that have private entries.
- Locked filter in the chapter list.
- Download queue: "Use mobile data" when it waits for Wi-Fi.

### Changed
- Series page: tracking is one row under the cover again, with your trackers, status and score.
- "Match other trackers" is now "Look up series on MangaBaka", in Settings > Tracking.
- Each look has its own animations for pages, sheets, menus, tabs and lists.
- Messages at the bottom are in the app's own look.
- Download queue: shows what it waits for, and continues after a lost connection or a full disk.
- Failed downloads are in their own group with the reason. Retry all or Remove all, Resume leaves them alone.
- A paused download queue stays paused after a library update or a restart.

### Fixed
- Reading a chapter set your tracker back when you were further along there.
- MangaUpdates: progress on the wish list was lost.
- AniList and MyAnimeList: start and finish dates you changed on the site were overwritten.
- MyAnimeList: series you removed from your list came back.
- Hikka: every chapter you read deleted your note and volumes there.
- Anime-Planet: switching to Plan to read and back to Reading lost your chapters.
- Anime-Planet: closing the app right after logging in logged you out.
- Tapping a download notification opened the wrong page.
- Empty library after going back while a series was still opening.
- Material look: TalkBack didn't say what the buttons over the lists do, as Resume in the download queue.
- "Next chapter around" on series that are on hiatus, cancelled or finished.

## 0.21.3.47
Needs Android 10 or newer.

### Added
- Default reading mode can be Automatic: each series opens as a long strip or as pages, the way it was made. On unless you picked a mode.
- Tracking: add or open a series and Neiro asks to put it on your trackers, if its source links to them. Neiro settings can make it automatic or turn it off.
- Match other trackers in Neiro settings finds the series on your other trackers too, through MangaBaka. Off by default.
- Tracker search: track on several trackers at once.
- Series page: a row under the cover shows your trackers and where you are on them.
- Series page: hold the description to copy the title, link, text or cover.
- A cover from a link: open the cover, Edit cover, Link.
- Restoring a backup has its own page with progress, and finds the backups and downloads of Mihon and apps like it.
- Browse: Updates shows the extensions waiting for you, with Update all.
- Search in Browse lets you pick the stores. Get sources can show all languages at once.
- One screen for look, colors and app icon, with a preview.
- The bars hide while you scroll down. Neiro settings can turn it off.
- Tablets: the series can be on the left or the right of its chapters.
- No download folder needed. Pick one later and your downloads move there.
- The setup asks about notifications.
- "Show hidden" under Filter > Display shows hidden categories. Tap the open padlock or eye to close a category again.

### Changed
- Series open much faster and move out of their cover, in the way of each look. The library, tabs and Try next are faster too.
- Updating Neiro takes one tap, starting with the next update. Android 11 and older still ask.
- Series page: the cover sits at the top, over the banner, and the buttons are at the bottom.
- The line over the chapters says how many are unread, next to search, Sort and Filter.
- The high quality reader is on for phones that can run it, unless you turned it off. It says so when it can't run.
- Home fits the screen without scrolling. Tap a cover under Try next to see why it is there.
- Locked chapters are left out of downloads. If new chapters download by themselves, they do once they open.
- Lock and Hide in a category's menu are one choice.
- One loading animation in the reader, that of your look.
- The scroll bar is easier to grab, and messages at the bottom can be swiped away.

### Fixed
- "Neiro isn't responding" after leaving the app with an extension's install question open.
- High quality reader: black lines between pages, animated pages staying black, slow pages, and holding a page picking the wrong one.
- High quality reader: opening a chapter marked the previous one as read, in the long strip.
- High quality reader: grayscale, inverted colors, tap zones, padding, wide pages, zoom and fit settings.
- Some series' banners missing.
- Back closes the keyboard before it clears a search.
- Dates hidden by long group names in the chapter list.
- Cut off text with a large font, and mixed up lines in right to left languages.
- Missing covers of local series in folders with a space in the name.

## Next 17
### Changed
- Opening a series and going back start moving sooner after your tap.

## Next 16
### Fixed
- Opening a series no longer hitches halfway.

## Next 15
### Changed
- Updating takes one tap: it downloads and installs by itself. Android 11 and older still ask. Starts with the update after this one.

## Next 14
### Changed
- Opening a series is much faster: the page is there while its cover is still on the way, with all its chapters.

## Next 13
### Fixed
- Chapters came in a few at a time on slow devices when opening a series: the page now appears at once.

## Next 12
### Changed
- Neiro runs smoothly right after an update, starting with the one after this. Android closes it for that; tap the notification to open it again.
- The series page and the tabs run smoother in the first days after an install.

## Next 11
### Added
- Get sources: all languages at once.
- Series page: copy the cover from the menu on holding the description.
- A cover from a link: open the cover, Edit cover, Link.

### Changed
- Appearance says what is behind Display.
- The tracking popup asks once about every series you open, for each tracker you log in to.
- Library: the pull to update starts right under the search, as in Browse.
- Holding the series page's header highlights all of it.
- Tabs open at once, also with a large library or many extensions, and fill in from the top.
- A series opens at once and fills in as its text and chapters are ready.

### Fixed
- The opening of a series stuttering, most of all on tablets.
- Back during that opening going to Home.
- Line: the series page's pull to refresh is the size of the other ones.
- The filter sheet staying tall after closing one of its groups.
- Some series' banners missing.
- The cover viewer showing the old cover after a change.
- Back clearing a search instead of closing the keyboard.
- Get sources: the first language written downwards next to long store names.

## Next 10
Needs Android 10 or newer.

### Added
- Hold the description to copy the title, the link or the text.
- A line that tells when a library update is running.
- Restoring a backup has its own page, with how far it is and the time left. You can cancel it and restore again.
- Restore backup finds the backups of Mihon and apps like it once you choose their folder. You can also share a backup to Neiro.
- After a restore from another app, Neiro can use the same folder and find your downloads there.
- The setup asks about notifications. Neiro settings can turn them on later.
- Swipe messages at the bottom away.
- Tablets: the series can be on the left or the right of its chapters.
- Browse: Updates shows the extensions waiting for you, with Update all.
- Search in Browse lets you pick the stores, and says when other stores or languages have more.
- One screen for look, colors and app icon, with a preview of the app.
- The bars hide while you scroll down. Neiro settings can turn it off.
- No download folder needed. Pick one later and your downloads move there.
- Add or open a series and Neiro asks to put it on your trackers, if its source links to them. Neiro settings can make it automatic or turn it off.
- Match other trackers in Neiro settings finds the series on your other trackers too, through MangaBaka. Off by default.
- Series page: a row under the cover shows your trackers and where you are on them, or lets you track the series.
- Tracker search: pick entries on several trackers and track them at once. A sure match is already selected.
- Default reading mode can be Automatic: each series opens as a long strip or as pages, the way it was made. On unless you picked a mode.
- The library shows how far you are on the covers themselves, in Line and Cut.
- "Show hidden" under Filter > Display and in the list of categories shows hidden categories again.
- Tap the open padlock or the eye after a category to close it again, the one after All to close every one.

### Changed
- The high quality reader is on for phones that can run it, unless you turned it off.
- The high quality reader says so when it can't run or stops, with a button for the standard one.
- Series page: the cover sits at the top, over the banner, and there is no button row anymore.
- Tablets: the banner goes over the whole series page, and Continue sits under the series.
- The line over the chapters says how many are unread, next to search, Sort and Filter.
- Opening a series moves from its cover into the page, in the way of each look.
- The library and Try next open much faster.
- Covers load by themselves after a restore.
- Home fits the screen without scrolling. Tap a cover under Try next to see why it is there.
- Messages at the bottom are drawn in your look.
- Library: unread chapters have a dot and a number, like in Updates.
- A missing cover shows the series' name.
- Search in History looks like the one in the library and Browse.
- Material: the tab bar follows the theme's color.
- The scroll bar is easier to grab.
- Gestures that can't be changed show as disabled.
- One loading animation in the reader, that of your look, from opening a chapter to its pages.
- Locked chapters are left out of downloads. If new chapters download by themselves, they do once they open.
- Lock and Hide in a category's menu are one choice: only one can be on.
- An empty library keeps the search field and the filter button.
- Tracking is drawn in your look, and the trackers you use are no longer listed again on the series page.

### Fixed
- "Neiro isn't responding" after leaving the app with an extension's install question open.
- Black lines between pages, in the high quality long strip.
- Animated pages staying black until they were fully loaded, in the high quality reader.
- Online pages showing late while another page loads, in the high quality reader.
- Opening a chapter marking the previous one as read, in the high quality long strip.
- Holding a page picking the wrong one, in the high quality long strip.
- Grayscale, inverted colors, tap zones, side padding, and splitting or rotating wide pages, in the high quality reader.
- Stretch, Smart fit, page transitions off and double tap to zoom, in the high quality reader.
- Settings > Reader listing settings the high quality reader ignores.
- The note about missing chapters not showing, in the high quality reader.
- Crop borders in the reader's sheet not changing the long strip, in the high quality reader.
- Home missing the page you stopped at from the high quality reader, before Android 14.
- Dates hidden by long group names in the chapter list.
- Cut off text with a large font, and mixed up lines in right to left languages.
- Two kinds of digits next to each other, in Arabic and other languages with their own.
- Hiding an unlocked category leaving it in sight until you leave the app.
- Missing covers of local series in folders with a space in the name.

## Next 9
The same as 0.21.3.46. From here on Next updates itself.

### Changed
- Coming from Next 1 to 8: make a backup, uninstall Next, install this one and restore. Only this once.

## 0.21.3.46
A new Neiro. Your library, history, downloads and settings stay.

### Added
- Home: what you're reading, new chapters, your history and what to try next.
- Three looks: Line, Cut and Material. A short setup asks once, "As before" keeps Material.
- App icon and its color, or let it follow the look.
- Try next: series related to what you read, from sources that offer them.
- New series page, with each chapter's uploads together.
- Scores, banners, other names, volumes and links, from sources that have them.
- Tap a cover in the library to open the series right there and read on.
- Library sort by score, and filters for age rating and original language.
- A scroll bar you can scrub with. Slide away from the edge to go slower.
- Gestures on tabs, Continue and the reader's title. All listed in Settings, Neiro, Gestures.
- Find and filter in History.
- Undo after marking chapters read or unread.
- Tablet layout, with the tabs at the bottom or down the side.
- Convert the music of old downloads so it plays offline. Later in More if you skip it.
- An F-Droid repo.
### Changed
- History and Updates are on Home, or stay as tabs if you keep the library first in the setup.
- Quick chips are gone: unread, downloaded and bookmarked are in Filter, languages have their own line.
- Music stops at the end of a chapter.
- Downloads keep their music in ComicInfo.xml.
- Permissions are asked for when they are first needed.
### Removed
- The Classic library and Browse, category pictures, and the repeat setting for music.
### Fixed
- The high quality reader freezing for 4 seconds now and then, and when closed while scrolling, on Android 13 and older.
- Going back a chapter when moving a little after a chapter button, in the high quality long strip.
- A chapter that fails to open has Retry instead of closing the reader.
- Downloaded only continues with a downloaded chapter.

## 0.21.3.45
### Fixed
- Pages jumping on the first scroll with crop borders and fit height, in the high quality reader.

## 0.21.3.44
### Fixed
- Stutter at the end of each chapter in long strip, in the high quality reader.
- Thin black line next to animated pages in long strip, in the high quality reader.

## 0.21.3.43
### Changed
- Much smoother long strip on slow devices, in the high quality reader and the normal one.
- Less memory used in long strip.
### Fixed
- The high quality reader going blank until a restart after rotating or closing it.

## 0.21.3.42
### Fixed
- Stutter in long strip between pages, and when an animated page comes on screen.
### Changed
- Smoother scrolling and page turns in the high quality reader, most of all on Android 14 and later.
- Download ahead no longer rechecks on every page.

## 0.21.3.41
### Added
- Library updates screen: failed and skipped series with the reason, retry for one, a source or all.
- See the running library update in the app, and cancel it there.
- Continue an update that stopped, without checking everything again.
- A series that failed or was skipped says so on its page, with Retry.
- Migrate the series that keep failing, together.
- Library filters for failed and skipped updates.
- The last 10 updates and their results.
- When the next automatic update is, and what it waits for.
### Changed
- New Updates tab: a card per series that opens to its chapters, with filter chips on top. Grouping can be turned off.
- The update error notification opens the new screen instead of a text file.

## 0.21.3.40
### Added
- A dot marks new settings until you have opened Neiro settings.
### Changed
- Swiping between categories slides them side by side.
- Subcategories ease in and out as you change category.

## 0.21.3.39
### Added
- Hide the All and Default categories.
- A setting to swipe between categories.
- Show hidden categories from Neiro settings.
### Changed
- Neiro settings are grouped by tabs, library, chapter list, Browse, music and downloads.
### Fixed
- Continue reading no longer offers a series you have finished.

## 0.21.3.38
### Added
- The library shows one view at a time: All, a category or a subcategory, picked from a strip of tiles.
- Subcategories: drag a category to the right in Categories to nest it.
- Hold a view to set its cover, library updates, name, or to lock or hide it.
- A view's cover can be a mosaic of its series, one series' cover or a picture from your device.
- Locked and hidden views open with your screen lock, and their series stay out of sight everywhere until then.
- Views show new chapter badges and a ring while the library updates.
- A Continue reading button in the library, which you can turn off in Neiro settings.
- A setting to put the library's search bar at the top.
- Quick chips above the chapter list.
- A chapter language filter, and rows can show their language.
### Changed
- Library search sits next to the tab bar; tap Library again for filters, sort and display.
- On tablets the side rail holds Search, your views and Continue reading.
- Tablets with swiping between tabs off now get Neiro's layout too.
- The chapter settings sheet is one page, with groups in it. Hold a group or language to show only it.
- Genres sit in the series header, and the chapter count under the filters.
- Chapter languages only show where they tell rows apart.
- Deleting downloads shows its progress.

## 0.21.3.37
### Added
- Manage downloads: every download with its size, to match, move, send to Local or delete.
- Downloaded chapters the source removes stay in the chapter list.
- Match downloads a migration couldn't place onto the right chapters.
- Asks for a download folder when none is set.
- Anime-Planet tracker.
- A setting to turn off title search while typing in Browse.
- Tapping the series page's top bar scrolls the chapter list to the top.
### Changed
- Migrating with downloads no longer asks questions: unmatched downloads come across as their own chapters.
- Moving downloads during migration is faster.
- Rounded menus with icons.
- Chapter music loads alongside the pages.
### Fixed
- Downloads failing when no storage location was set.
- Installed extensions with no sources missing from Browse.
- Chapter music from some extensions sent without its request headers.
- The first music track of a chapter downloading twice.
- Restore now says why a backup file can't be read.

## 0.21.3.36
### Added
- Neiro has a Discord server, linked in About.
- Migrating with downloads asks which group downloads from another group belong to.
### Changed
- New brush icon.
- The splash screen writes the icon as the app starts (Android 12 and newer).
- Downloads move to the new entry much faster when migrating.

## 0.21.3.35
### Changed
- Built on Mihon's latest development version, with its new reader.
- Chapter thumbnails show by default, only on chapters that have one.
- Preferred and blocked groups are lists you can add to, remove from and reorder.
- The content rating limit moved to Settings, Browse.
### Fixed
- Scanlator filter showing no scanlators with some extensions.
- One per chapter and blocked groups for chapters with several groups.

## 0.21.3.34
### Added
- Tab bar size and label settings.
- Reorder and hide tabs, in Neiro settings.

## 0.21.3.33
### Fixed
- The tour's Next and Skip buttons.
- The library and other tabs now scroll under the floating tab bar.

## 0.21.3.32
### Added
- A floating tab bar.
- Swiping between tabs.
- Category chips in the library.
- A Neiro page in Settings with all of Neiro's settings.
- Classic library and Browse layouts, in Neiro settings.
- A short tour of new features.
### Changed
- The library search bar spans the screen, with the filter and menu inside.
- Searching the library hides categories without matches.

## 0.21.3.31
### Changed
- More like this loads instantly and is refreshed on the series' update schedule.

## 0.21.3.30
### Fixed
- The language search in Browse jumping around as you type.

## 0.21.3.29
### Fixed
- The keyboard covering the language search in Browse.

## 0.21.3.28
### Fixed
- Browse search finding installed sources by their extension's name.

## 0.21.3.27
### Fixed
- Related titles failing on some sources.

## 0.21.3.26
### Added
- Extra details from sources on the About sheet.
- Dropped and Upcoming statuses.
- Content rating limit setting.
- Sources can open their links and move library entries to new sources.

### Changed
- Background music needs the latest extensions: update them.
- Larger search text in Browse.

## 0.21.3.25
### Added
- 18+ and Mixed tags on sources in Browse.

## 0.21.3.24
### Fixed
- Chapter thumbnails missing on the first series opened.
- Chapter views and likes hidden next to long scanlator names.

## 0.21.3.23
### Added
- Extensions update automatically.

### Changed
- Redesigned Browse.
- Orphaned extensions stay disabled until you trust them again.

## 0.21.3.22
### Changed
- Series pages load their chapters and details at the same time.

## 0.21.3.21
### Fixed
- Pulling down on a series page shows the refresh indicator again.

## 0.21.3.20
### Added
- Series pages show a progress line while refreshing.

### Changed
- More like this opens a sheet with a cover grid.

### Fixed
- Series covers no longer flicker when refreshing.

## 0.21.3.19
### Added
- Related titles from the source on the series page.

### Changed
- Redesigned the series page.

### Fixed
- Chapter thumbnails missing the first time a series opens.

## 0.21.3.18
- Background music streams as it plays, so long tracks start right away and downloaded tracks play straight from the chapter file.

## 0.21.3.17
- Chapters with background music show a music note next to the download button, instead of a mark in their name.

## 0.21.3.16
- Series pages show the source's age rating instead of the sexual content level.
- Series and chapters show views, likes and followers when the source has them.
- The extension API now matches tachiyomix: the old preview extras and the Dropped and Upcoming statuses are gone.

## 0.21.3.15
- Migrating keeps your downloads: with Downloads selected, they move onto the new entry's matching chapters, from the same group by default.
- A review screen shows where each download goes before anything moves: move, skip, replace a download already there, or pick another chapter.
- Downloads that don't move stay with the old entry, are deleted, or go to Local source; when Local already has the chapter, keep its copy, the new one, or both.
- Bulk migration stops at each entry that needs a look; Skip all leaves that entry's downloads where they are.
- Copy copies the downloads as well and leaves the old ones alone.
- A move cut short by a crash or a closed app is put right the next time Neiro starts.
- Fixed stray title separators and doubled language badges.

## 0.21.3.14
- Supports the upcoming extension API (tachiyomix 1.7 and keiyoushi's preview): sources can now give Neiro much more about a series and its chapters.
- Series: rating with stars and votes, other titles, sexual content level, original language, genres, links, tracker pages and a banner behind the header.
- Chapters: volume and number, scanlator groups, language, a note, a thumbnail, and a lock on chapters that are locked or unlock later.
- A series opens in the reading mode its source suggests, unless you picked one yourself.
- Background music now comes with each page, and it is on by default; turn it off in the reader settings.
- Music extensions need their update from the Neiro store to keep playing; chapters you already downloaded keep their music.

## 0.21.3.13
- Search the source filter sheet: it updates as you type, ignores case and accents, and a Changed toggle shows only the filters you set.
- Saved filters: save the sheet's filters under a name, then tap its chip next to Popular and Latest to apply it, or long-press it to edit it.
- Saved filters in the top bar menu: reorder them along with Popular and Latest, rename in place, hide, delete with undo, and star a default.
- A source's default saved filters apply when it opens, to searches that start fresh, and in global and migration search, which mark the sources they filtered.
- Saved filters are matched by name, so they keep working when a source reorders or grows its filter list, and a chip warns when some filters no longer fit.
- The filter sheet loads off the main thread, lays out long lists lazily, picks up filters a source fetched in the background, and stays above the keyboard.
- TalkBack reads the state of check box, tri-state and sort filters.
- Saved filters are stored with the app settings, so backups include them.

## 0.21.3.10
- Store icons are read from the index field proposed to Mihon's index format, so stores using that field show their icon.

## 0.21.3.9
- The chapter uploads dialog is one list: hide a group with its eye icon, and with One per chapter on, drag groups into the order you prefer.

## 0.21.3.8
- Store icons and music badges come from the store's index in the format Keiyoushi publishes, so the Keiyoushi store can show its icon too.

## 0.21.3.7
- Extension stores can show their own icon, next to the store's name in the store list, the Extensions tab and its filter.

## 0.21.3.6
- The default user agent uses the installed WebView's Chrome version when it is newer, and WebView client hints report its exact version, as Chrome does.

## 0.21.3.5
- With one upload per chapter on, the series filter icon shows a filter is active and the library unread badge counts only the chapters the list shows.

## 0.21.3.4
- Filter the Extensions tab by store: Browse, Extensions, Filter has a switch for each store you added.

## 0.21.3.3
- Chapter upload settings under Appearance: all uploads or one per chapter, plus preferred and blocked scanlator groups that new titles start from.
- The scanlator filter on a series can show one upload per chapter and set the order of the groups it prefers.

## 0.21.3.2
- Related titles in the series menu, for sources that suggest them: the site's own picks, or searches for words from the title.

## 0.21.3.1
- Built on Mihon 0.21.3: a time format setting, faster backup restores, and the Shizuku installer now works with Sui.

## 0.21.2.16
- Extensions from the Keiyoushi and Neiro extension stores are trusted without asking, even if their store has not been added.

## 0.21.2.15
- Mute now pauses the music, and unmute picks it up where it stopped.
- Muting while one track fades into the next stops both, and nothing starts again until you unmute.
- The music controls follow the reader's top bar exactly as it opens and closes.
- The music controls are easier to see on light and dark pages.
- Screen readers now announce the loading spinner, and the mute and repeat buttons say whether they are on.

## 0.21.2.14
- The music loading spinner now slides in below mute and repeat instead of replacing them, so both stay usable while a track loads.

## 0.21.2.13
- While a chapter's music is loading, a small spinner with a music note shows where the music controls sit, even with the reader menu hidden.

## 0.21.2.12
- Reorganised Neiro's changes to stay out of Mihon's files, so new Mihon versions can be pulled in faster.

## 0.21.2.11
- The update check now really runs at most every six hours, instead of again on every restart or screen rotation.
- Removed the leftover Firebase setup from the build, and analytics and crash reporting now default to off, so they can never be switched on by accident.
- When the browser check needs an app name to show sites, Neiro no longer picks a random installed app.

## 0.21.2.10
- Privacy policy in About now opens Neiro's own policy instead of Mihon's.

## 0.21.2.9
- The Add to Neiro buttons on the website now open Neiro directly, instead of asking which reader app to use.

## 0.21.2.8
- Removed Mihon's website and social links from the About screen.

## 0.21.2.7
- Redrew the icon's 音 in a font with taller proportions, so it no longer looks squashed on the launch and About screens.

## 0.21.2.6
- The mute and repeat buttons now only appear with the reader menu, stacked vertically, instead of staying on screen while reading.

## 0.21.2.5
- Extensions that play background music now show a small music note on their icon, in the extension list and in the extension store.

## 0.21.2.4
- Floating mute and repeat buttons in the top right corner of the reader while a chapter has music. Mute lasts for the current reading session. The repeat setting moved here from the reader settings.
- Removed the "Support us" menu, which pointed at Mihon's donation pages.

## 0.21.2.3
- Fixed background music not playing for chapters first opened in 0.21.2.1 or 0.21.2.2. Those chapters' cached page lists are cleared once on update.
- Each track is now downloaded once instead of again for every page that loads.

## 0.21.2.2
- Fixed background music never playing in release builds.

## 0.21.2.1
- First Neiro release: Mihon 0.21.2 with background music for sources that provide it.
