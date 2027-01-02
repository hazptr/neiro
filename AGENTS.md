# Neiro

An Android manga reader in Kotlin and Compose, built on Mihon. Read [PORTING.md](PORTING.md) before changing code: it
says where code goes. [TESTING.md](TESTING.md) says what to run.

## Layout

`eu.kanade.*`, `mihon.*` and `tachiyomi.*` are Mihon's packages, `neiro.*` are ours, one package for each feature.

- `app/`: the app: screens, reader, downloads, trackers, backups. Ours in `app/src/main/java/neiro/`
- `neiro/series/`: our rules for series, chapters and downloaded files, without Android
- `neiro/tracking/`: our rules and stores for tracking series, which know no screen, worker or tracker of the app
- `neiro/testing/`: what our tests share
- `neiro/device/`: the checks on a phone, and the source they read
- `domain/`: models and use cases
- `data/`: the database, our tables in `neiro.data.db`
- `core/`, `core-metadata/`: network, storage, preferences, archives, navigation, ComicInfo
- `presentation-core/`, `presentation-widget/`: shared Compose parts, the home screen widgets
- `source-api/`, `source-local/`: what extensions build on, and local series
- `i18n/`, `icons/`: strings and icons
- `gradle/`: versions, ours in `neiro.versions.toml`
- `scripts/`, `strict/`: merging Mihon, and our checks
- `site/`: the website and privacy policy

## Working

- Read the code around a change first, and look for something to reuse before writing something new.
- Do what was asked and nothing beside it. Mention other problems you see, don't fix them.
- If there is a simpler way, say so. If something is unclear, ask.
- Don't state what you haven't checked. Say what you couldn't test.

## Code

- Correct and clear first, fast second.
- Match the code around it. Use full words for names.
- No abstraction for a single use, and no option or fallback for a case that doesn't exist.
- Never swallow an error. Show it to the user when they can do something about it, and rethrow `CancellationException`.
- If a workaround needs a paragraph to explain it, fix the code instead.

## Comments

- Most code needs none. Write one only for a reason the code can't show, in a line or two.
- Write for someone who has only the code: no history of the change, nothing from the conversation.

## Tests

- Test what a user would notice, not how the code does it. A fix for that comes with a test that fails without it, unless
  another test covers it already.
- No sleeping and no real clock. A test that fails by chance has a cause: find it, don't rerun it.
- Run the closest tests while working and everything before a commit.

## Commits

- One change each, with a short subject that says what it does.
- Commit, push, open pull requests or comment only when asked to.
