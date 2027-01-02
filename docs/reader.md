# Reader

## Chapters and marks

- Between chapters, the chapter only opened must not mark the one before as read (`StripReading` in the high quality strip).
- A swipe to the next chapter and the buttons start the reading time anew, or one chapter gets the time of the other.
- **The reading log** (`ReadingLog`) keeps every sitting for a year in review. Each way to remove history deletes there too.
- **Marks with Undo** go through `ReadMarks`. Deleting the downloads and telling the trackers wait until Undo is gone, and what
  waited when the app was closed is done at the next start. `SetReadStatus` deletes nothing of what it `holds`. A notification's
  button has no Undo and uses `markForGood`.
- Switching to another upload loads it before the open one is let go of.
- With "Downloaded only", the chapter that is open stays in the list, or Mihon's reader fails.
- Downloads ahead are started once for each chapter opened.

## Pages

- `HttpPageLoader.loadAround` loads five pages at once, and turning a page doesn't cancel those further on. The page a chapter
  opens on loads alone first.
- The next chapter's first ten pages are loaded once the open one is in, and stop while a page of it is missing. The first loads
  alone: a site's check is tried once, not ten times.
- Home can load ahead too, if switched on. Its page lists stay out of `ChapterCache`, which would hand out their image addresses
  for an hour (`AheadPages`).
- A chapter that is only loaded ahead may not ask for a site's check. It may once it is seen (`ReaderChapter`'s `asker`).

## Modes

- Automatic is a value of Mihon's default mode, with a preference of its own. **Whatever reads `defaultReadingMode` for a series
  asks `AutomaticMode` first.**
- It goes by the source's word, the shape of the pages, tags and language, in this order. `FirstOpening` holds a chapter that is
  measured for the first time until `loadChapter`'s coroutine has ended. So that has to go on until the chapter is in
  `viewerChapters`, or the reader stays empty.

## The high quality reader

- It is on where the device can do it (`HighQualityCheck`, once for each system and library version). What it found isn't stored
  in the setting.
- **It never changes to the other reader by itself.** When it fails, the page says so (`HighQualityFailure`), and history isn't
  written meanwhile.
- A driver that ends the app before the first page turns it off (`HighQualityTrial`).
- `HighQualityTest` makes it fail, in debug and benchmark builds.
- A page in a strip is as high as the screen until it is measured. With no height it takes no room, and the first frame loads
  the whole chapter (`LongStripAheadTest`).
- Pages wait for their bytes away from the one thread that decodes, or one would hold up the page being read.

### The viewer's library

`ca.mpreg:webgpuviewer` comes from `gradle/neiro-maven` as 61.5, a build of ours. It wins over Mihon's 61 and loses to 62. When
Mihon takes a newer one: put our fixes on that version if it lacks them, or drop the folder, its line in `settings.gradle.kts`
and the one in the app's dependencies. Only our build has `contentBounds`, `WebGpuOptions`, `isSoftware`, `onPagePresented` and
`onRenderUnavailable` without a reason.

## The standard reader

- `ImageDecoder.decodeStrips` makes hardware bitmaps of 4096 rows at most, so nothing is uploaded while a frame is drawn.
- `PageLoadingView` is a plain view: Mihon's goes on animating on every page that is loaded.
- Each look has one loading sign, drawn by the uptime clock, so one goes on where the other stopped.
- `ReaderActivity` keys its content by `rememberViewerScope`, not by Mihon's `key`: with something beside the page, Compose
  crashed now and then while the reader opened (`ReaderOpensFlow`).

## Music

- A source names a page's track by `Page.musicKey` and builds its request in `musicRequest`, whose address may not last: go by
  the key. Tracks are played through `BgmCache`, and loading pages ahead doesn't fetch one again.
- In the long strip the page for the music comes from `WebtoonViewer.onScrolled`, as the strip reports the page at its top.
- It stops between chapters.
- A download lists its music in ComicInfo.xml, and its pages carry the file in `ReaderPage.musicFile`.
- `neiro.oldmusic` converts downloads of 0.21.3.45 and older, once. `ChapterAudioSupport.isAudioFile` keeps knowing the old
  names, or the files show as pages.
