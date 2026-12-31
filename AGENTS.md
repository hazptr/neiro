# Neiro

An Android manga reader: Mihon with a Home of its own, series pages, library views, music in the reader, a high quality
reader and more. It follows every Mihon release, and that shapes how code is written here.

## Read first

- [PORTING.md](PORTING.md), up to "Where Neiro touches Mihon": the rules, the modules, the database and what to run
  when. Then search the rest of it for the files you are about to touch.
- [NEIRO_CHANGES.md](NEIRO_CHANGES.md): what users were told, newest first.

## Where code goes

- Neiro's code lives in its own files, in `neiro` packages. Mihon's files get a short hook at most: one call, one
  parameter, one line in a `when`. Each hook is listed in PORTING.md.
- Don't delete, move, reformat or clean up Mihon's code. What is no longer used stays, uncalled.
- Mihon's own stack holds: coroutines and `Flow`, Compose, Navigation 3, Metro, SQLDelight, OkHttp and
  kotlinx.serialization. Injekt and RxJava are only there for extensions.

## Design

- One part does one thing, and there is one place that decides each rule. Before adding a second way to do something,
  find the first one and use or change it.
- A class is handed what it needs through its constructor, the time included. It doesn't fetch it from the app.
- Shared looks know no feature, and rules know no screen.
- The point of a clean-up is that a part knows less of the others, not that there are fewer lines. Renaming a
  dependency or wrapping it is not a clean-up.
- `scripts/check-boundaries` and `strict` catch slips. Passing them doesn't make a design right, so never write code
  just to get past them, and don't add an exception to their lists to do so.
- No layer, setting or option for a case that doesn't exist yet. No old and new way side by side: replace the old one.
- No disk, network, database or work over the whole library on the main thread. A screen shows at once and fills in.

## What must not break

- People's files and reading progress. When it isn't certain whose a downloaded file is, keep it.
- Backups go both ways between Mihon and Neiro. Fields are never renumbered or retyped.
- An update from the last release, with a big library.
- Privacy: any new request, permission or stored data goes into `site/privacy/index.html` in the same change.

## Tests

- Add a test when it fails for a fault a user would notice and nothing else catches. No tests of wording, looks or what
  a mock returns.
- A test sets the order of events itself. It never sleeps or judges by how long something took.
- A test that fails by chance is telling of a fault, in the test or in the app. Find the order that breaks it. Don't
  rerun it, retry it or give it more time.

What to run is in PORTING.md, "What to run when". Something a user sees is done when it was seen working on a device or
emulator, so say what you ran, what you saw and what you couldn't check.

## Words

- Text in the app is short and plain, and explains itself. A series is a "series".
- Strings go into `i18n/src/commonMain/moko-resources/base/`, English only. The other languages are Mihon's.
- Never name a source, a site or a series from one, in code, tests, commits or notes. Say "a source that has music".
- A change users notice gets one line of at most 12 words in `NEIRO_CHANGES.md`, saying what they notice.
- Comments give a reason the code can't show, in a line or two. Code taken from elsewhere names its source, copyright
  holder and licence in the file's header.

## Commits

- One concern each, and each builds. A subject line in the style of the history (`Downloads: a stuck file is tried
  again`), and a body only when it is needed to understand the change.
- Stay on the task. Report what else you find instead of fixing it.
- Commit, push, open pull requests or write to others only when the user asks for it.
