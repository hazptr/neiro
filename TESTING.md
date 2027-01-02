# Testing Neiro

Nearly everything can be tested on a PC, without a phone or an emulator. You need what the [build](.github/README.md#build) needs: the JDK in
[.github/.java-version](.github/.java-version) and the Android SDK, found through `ANDROID_HOME` or `sdk.dir` in `local.properties`.
Commands are for Linux and macOS; on Windows it is `gradlew.bat`.

## What to run when

Times are with Gradle already running, on a machine with 16 threads that also does other things.

| When | What | Time |
|---|---|---|
| While working | `./gradlew :app:testDebugUnitTest --tests '*SomeTest'` | 20 s after a change in `app`, 6 s after one in the test only |
| The same in a module | `./gradlew :neiro:series:testDebugUnitTest --tests '*SomeTest'` | 3 s, so a rule that needs nothing of `app` is better off there |
| Before a commit | `scripts/check-boundaries` and `./gradlew spotlessApply testDebugUnitTest` | 1 min |
| Before a merge | the same, then `./gradlew strict neiroLint` and `git diff --exit-code -- strict/baseline.txt` | 2 to 3 min more |
| A screen looks different | `./gradlew neiroPictures --args="home series"`, see [Pictures](#pictures) | 1 min for two screens, 20 to 40 min for all |
| What the app does over several screens, requests or restarts | `./gradlew neiroFlows`, see [Flows](#flows) | 5 min for all, about 15 s for one |
| Before a release, on the merged build | `scripts/check-device` and what [its table](#checks-on-a-phone) says | 2 min, and 3 more for each old version the first time |

`scripts/check-boundaries` needs Python 3. The first build downloads about 1 GB and takes 6 min or more.

## Unit tests

- The tests of a module run in up to four processes, each with 1 GB. Within one they run after each other, as they change
  the app's objects and statics.
- What a test mocks of those is taken back once its class is over (`neiro.UnmockAfterClass`). Don't do it after each
  test: that took longer than most tests.
- A test that sets the main dispatcher ends all it started before it resets it. What still runs fails whichever test
  comes next.
- Don't wait in real time: `runTest`, or a time handed in as in `DownloadQueue.lookTime`. A test that waits for more than a
  minute fails.

## Flows

The whole app, started on your PC, with a finger that taps and reads its screens. The sites it talks to are stand-ins, and its clock runs
ahead by itself, so ten minutes pass in a moment. Each start of the app is a process of its own, and a flow can kill it and start it again.

```sh
./gradlew neiroFlows                                        # all
./gradlew neiroFlows --args="UnclearFlow LoggedOutFlow"     # some, by the names of their classes
./gradlew neiroFlows --args="UnclearFlow --times 50"        # again and again, for one that fails by chance
./gradlew neiroFlows --args="UnclearFlow --animated"        # with animations, which flows else skip
```

The build fails when a flow does. It prints what the flow waited for, what the screen said, what was asked of the sites and
what the app logged. The files of a flow that failed stay in the folder it names; delete them once you are done.

**A new one** is a class whose name ends in `Flow`, in `app/src/flows/java/neiro/flows`. Copy `KilledBetweenListsFlow`, the shortest:

- `comics` is what the sites know, `fill` what is on the phone before, `parts` what happens, each part a start of the app.
- `tap`, `see`, `seeNo` and `back` go by the words TalkBack would read. They wait by themselves. For anything else `until("what is missing") { … }`.
- `clock.pass(10.minutes)` lets time pass. Never sleep.
- `sites` can be slow, refuse or be out of reach, and knows what it was asked and sent.
- Undo the fix once and see the flow fail.

## Pictures

The app's screens in every look, light and dark, on phones and tablets, left to right and right to left, at three font sizes.

```sh
./gradlew neiroPictures                                     # all screens
./gradlew neiroPictures --args="home series"                # some, by their names in Screens.kt
./gradlew neiroPictures --args="home --only phone-ltr"      # and only pictures with this in their name
```

They are in `app/build/neiro/pictures`, about 30 MB for a screen and 6.5 GB for all. Look at `sheets` there, which has all of a screen in one size and direction on one page. What is
printed are words that are cut off, over each other or off the screen, and buttons that are too small or have no name. It is there to
help you look and doesn't fail the build; some of it was there before you.

To see what a change does, keep the pictures from before it and compare:

```sh
./gradlew neiroPictures --args="home"
mv app/build/neiro/pictures app/build/before
# your change
./gradlew neiroPictures --args="home --against app/build/before"
```

It counts what changed for each screen, and puts the largest changes next to how it was in `changes`. Compare pictures of the
same day, as dates in them go by today.

**A new one** is a line in `screens` in `app/src/pictures/java/neiro/pictures/Screens.kt`: a name, and the screen with what it shows from `Shelf.kt`.

## Good to know about both

- Write the whole name of the task: Gradle's short forms don't find it, as it is only there when asked for. To have Android Studio read
  the code of both, put `neiro.flows=true` and `neiro.pictures=true` in `gradle.properties` in your home's `.gradle` folder, and
  take them out after, as every build of the tests has them then.
- They run three processes at once, beside Gradle and Kotlin's compiler, which keep up to 4 GB each. A flow takes about 1 GB, pictures up to 2 GB.
  With less than 16 GB of memory add `--jobs 1` to `--args`. "Gradle build daemon disappeared" means it ran out, most likely right after
  the first build: run the same command again, what was built is kept.
- They need a PC with an x86-64 processor, or a Mac. On Windows also Developer Mode, as flows link folders. So far they have only run on Linux.
- No real series, source or site of one in either. Use old books, or make something up.

## Checks on a phone

A few things only show on a real phone, with the app minified as a release is. One command builds it, installs it, fills it with a small
library and taps through it:

```sh
scripts/check-device                                  # Update, from the last stable version and from the last Next
scripts/check-device Downloads                        # what you name, here without Update
scripts/check-device all                              # all there are, 4 to 6 min once everything is built
scripts/check-device Update --times 20                # again and again until it fails, while working on a check
scripts/check-device --apk new.apk --old old.apk      # versions of the app that are there already; --old takes a tag too
```

It needs Python 3, the Android SDK, and one phone or emulator with Android 10 or later: USB debugging on and this PC allowed, unlocked, in English, on
a cable or charging, and on Wi-Fi with internet that isn't metered, flight mode off. With several, say which in `ANDROID_SERIAL`. No root, no account
and no site: the series come from a source of ours, which asks a server on the phone itself. It checks the benchmark build, `app.neiro.benchmark`, and
takes it off the phone after. Neiro itself isn't touched.

Leave the phone alone while it runs. It stays awake, without animations, notifications that pop up, or Android's check of apps that come from the PC,
and Downloads turns Wi-Fi and mobile data off for a while. All of that is put back after. If the cable came out, Wi-Fi and mobile data may be off:
turn them on, or run it again, which puts everything back. One run at a time on each phone.

Update takes 20 to 30 s for each old version, up to a minute on a busy PC, and installing everything about as long again. The old versions are
built from their tags once and kept in `build/device`. What is left of a check that failed is there too: a picture of the screen, its words,
what the site was asked, and the log of our apps and of crashes. Look through them before you
share them: the picture may show notifications, and the log names the extensions on the phone.

| Check | |
|---|---|
| Update | The new version is installed over an old one. The series, categories, read marks, the place in a chapter, the edited title, a download, the paused queue and the trusted source are still there |
| Swipes | The high quality reader's long strip, flung, stopped with a short touch and swiped on, up and down: it scrolls on, keeps its size and opens no menu |
| Readers | The long strip and the pages, in the standard and the high quality reader: pages come in order, a pinch zooms in and out to its limits, a double tap zooms in and back, and swipes lead into the next chapter and mark the one before as read |
| Downloads | Three chapters come whole and no page twice, though the site hangs up, the connection goes and the app is ended. A tap on "Waiting for a connection" opens the queue |

Swipes takes 20 s, Readers 25 s for each of the four, Downloads a minute. The high quality reader needs a real phone: on an emulator Swipes
isn't run, and Readers takes the two standard ones. With `adb` by Wi-Fi, Downloads leaves the connection alone. The script says what it didn't
run. If a check "couldn't be played", the phone was too busy: run it again.

Run what this says, once for all that goes into a release, and write down what you chose:

| Changed | Checks | By hand |
|---|---|---|
| Anything | Update | |
| What is stored, or moved on an update | Update, and the new data joins it once a released version has it ([docs/data.md](docs/data.md#backups)) | |
| The reader, how pages load, the image decoder | Readers | |
| The HQ reader or its viewer library | Readers, Swipes, and on the PC: `./gradlew neiroFlows --args="ReaderTouchFlow"` | Thumb |
| Downloads, their queue, its notifications | Downloads | |
| Where files are kept, the folder picked | Downloads | Folder |
| The network client, WebView, the Cloudflare check | Downloads | Cloudflare |
| A screen or its controls | none: flows and pictures | TalkBack, on that screen |
| A new Mihon version, a large library update | `all` | all four |

- **Thumb:** scroll fast through a long chapter with one thumb, stop and go on, near the edge too. It never zooms and never opens the menu.
- **Folder:** pick a folder, download a chapter, restart, read it offline.
- **Cloudflare:** open a site that asks, tick the box, and the page loads.
- **TalkBack:** go through the screen from top to bottom and back. Every button has a name and nothing is read twice.

Once a Next is out, run Update on the published APKs too, by `--apk` and `--old`: only those have the release key and the updater. Use an
emulator or a phone without `app.neiro.next`, as the check takes it off. The old one
asks GitHub for a new version, so GitHub has to answer the phone. It allows 60 requests an hour for one address; after that the check
fails at "New version available!", with `HTTP error 403` in the log.

**A new one** is a class that extends `Check`, in `neiro/device/src/main/java/neiro/device`. Copy `Update`. Only for what flows and pictures can't show.

- `tap`, `see` and `seeNo` go by the words on the screen and wait by themselves. Never sleep.
- `fill()` is the library to start from. What is in it is in the [README](neiro/device/README.md) there.
- `site` is the server. It can be gone, stop in the middle of a page, and knows what it was asked. Its pages are rulers: `seen()` tells from the screen which one is there, how far down and at what size,
  and `rest()` once it stands still.
- `play` is for touches that need exact times, and says if it was too late. Anything else can do with `tap`.
- Break the app once and see the check fail. Then it has to pass twenty times in a row. One that fails by chance has a cause: find it, or delete the check.

## What still needs a phone

- The reader's pages, zoom and scrolling: what draws them is only built for phones.
- How notifications look. Flows only press their buttons.
- TalkBack itself, and anything that moves.
- Frame times. Take a release build for that, `./gradlew assembleBenchmark`.
