# The checks

What to run and when is in [AGENTS.md](../AGENTS.md#checks) and [TESTING.md](../TESTING.md). This is what they refuse, and how
their lists are kept.

## Boundaries

`scripts/check-boundaries` takes a second and needs no Gradle. It names the rule, the line and what to do instead. It looks at
what the last commit doesn't have, or the one you name.

| Rule | |
|---|---|
| `draws` | A file that doesn't draw (no Compose) imports none that does. A setting, word or helper both need gets a file of its own |
| `looks` | The looks (`look`, `gestures`, `scroll`, `selection`, `ui`) use no feature |
| `fetches` | What a class needs comes through its constructor: no `Injekt`, `metroGraph`, `appGraph`, `.instance`, `…Graph()` or object that keeps what it fetched. A page may, to make its view model |
| `tables` | SQL on a `neiro_` table stands in its store |
| `files` | Who touches download files or asks Mihon's classes about them, outside `neiro.downloads`. Others ask `SeriesFiles` |
| `folders` | A series' folder is named after its source's title |

- `scripts/boundaries.txt` has today's faults. A run takes out those that are gone and adds none. **A line there is a debt:**
  one added by hand needs its reason after a `#`, and the review names it.
- `scripts/boundaries-owners.txt` has what is right for good, by name, each with a reason that is true of it. Who is called from
  outside (a file of Mihon's, Android) may fetch for itself, and the line names who calls it. Called by ours only, it is a
  fault.
- A step that closes a door adds a line to `DOORS` in the script.

The script only reads names. **Getting past it with a wrapper, another name or a reason that says nothing makes it worse, not
better.** What counts is what a part no longer knows. What can be held by the compiler (a module, `internal`, a constructor) is
held by that.

## Modules

- `:neiro:series` and `:neiro:tracking` name no Metro, Injekt or WorkManager and nothing of `app` in their build files, and of
  Compose only the annotations. They don't know each other.
- `Tracking` makes its parts once. `TrackingBindings` in `app` hands it what it needs.
- Packages are named as in `app`, and stay when a class moves, see [data.md](data.md#settings).
- A new module is a line in `settings.gradle.kts`, one in the dependencies of our block in `app/build.gradle.kts`, and its
  folder in the `strict` task's list there. Not one for each feature: a module is for what the compiler should refuse.
- `:neiro:device` can't name a class of the app. A source's classes are loaded from the app before its own, so its APK has no
  library in it, not even Kotlin's.
- The checks on a phone go by the words on the screen, those of the last versions too. When a button in `Filling.kt` or
  `Update.kt` gets another word, take both until no last version has the old one.

## Strict

- `./gradlew strict` holds our packages, not Mihon's files, to `strict/detekt.yml`.
- What was there before is in `strict/baseline.txt`. A run takes fixed lines out and never adds one. `neiro.trackers` can't have
  any. Don't delete the file to have it written anew, unless a merge or a new detekt makes the old lines useless.
- A hit that is wrong gets a `@Suppress` with the reason.
- detekt is built for one Kotlin version: when Mihon raises Kotlin, raise `detekt` in `gradle/neiro.versions.toml`.
- The release workflow doesn't run it. Run it before a tag.

## The others

- `./gradlew neiroLint`: calls in our code that older Androids don't have. It goes over the whole app and takes minutes.
- The format is in the last section of `.editorconfig`. Gradle keeps the file as it was read first: `./gradlew --stop` after a
  change to it.
- `git config blame.ignoreRevsFile .git-blame-ignore-revs` has blame skip the commit that formatted everything.
- `scripts/check-backup-compat.sh` compares the backup models with Mihon's, see [data.md](data.md#backups).
- JUnit's warnings at discovery fail the build: a `@Test` that returns a value is otherwise left out without a word.
