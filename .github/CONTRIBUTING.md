Looking to report a bug or ask for a feature? Open an [issue](https://github.com/hazptr/neiro/issues).

---

# Code contributions

Pull requests are welcome.

Read [AGENTS.md](../AGENTS.md) first. It is short and meant for people too: which part owns what, how we write code and what to run. Then the file in
[docs](../docs/README.md) for the area you change, which has what you can break without noticing.

Neiro takes in Mihon's changes all the time. So in Mihon's files there is only the call that reaches ours, and the work is done in `neiro` packages.
[PORTING.md](../PORTING.md) has more on that.

[TESTING.md](../TESTING.md) says what to run before a pull request. Most of it needs no phone.

## Prerequisites

- Basic [Android development](https://developer.android.com/)
- [Kotlin](https://kotlinlang.org/)

### Tools

- [Android Studio](https://developer.android.com/studio)
- An emulator or a phone with developer options enabled for what can't be tested on a PC.

# Translations

Text that Neiro adds is in English only for now. Everything else comes with Mihon.

# Forks

Forks are allowed so long as they abide by [the project's LICENSE](../LICENSE).

When creating a fork, remember to:

- To avoid confusion with Neiro:
    - Change the app name
    - Change the app icon
    - Change or disable the app update checker, so it doesn't offer Neiro's releases
- To avoid installation conflicts:
    - Change the `applicationId` in the Neiro block at the end of [`app/build.gradle.kts`](../app/build.gradle.kts)
