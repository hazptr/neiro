# How the app looks

The app is drawn in a look (`neiro.look.Look`): Line for who is new, Material for who came from before there were looks.

- The shared parts are `LookParts` in `presentation-core`, the app's are `AppLookParts`. Each look is a package. A screen is
  laid out once with the parts.
- The looks know no feature (`scripts/check-boundaries`, `looks`).
- In a file of Mihon's our part comes first: it draws and returns true, or returns false and Mihon's code goes on. In Material
  it is false, but for what stands in place of Mihon's in every look: bars, lists, menus.
- Material's controls are imported from `neiro.look` and `neiro.ui`, see [PORTING.md](../PORTING.md#compare-after-a-merge).
- `PickedLook` always makes the same calls, so that a change of look keeps every screen's state.
- What is picked in Appearance is kept in `LookDraft` and stored when the screen has gone or the app is left. Stored at once,
  `BaseActivity` starts anew. New theme preferences go into it.

## Motion

- `LookMotion` has the times and curves of each look, the only place for them. Windows need them again in `res/anim` and
  `res/interpolator`, which `WindowMotionTest` compares.
- A sheet, menu or dialog takes `LookMotion.scheme`, without springs for what moves.
- What unfolds in a list goes through `ListUnfolds`: it has its room from the first frame, and the rows under it move by their
  own layer.
- `TabHeights` is in place of `animateContentSize` in a sheet with tabs, or the sheet waits for it before it rises.
- The status bar leaves once the reader is in (`OpeningBars`).

## Lists, bars, messages

- Long lists have `neiro.scroll.scroller`. Its labels go by the rows' keys.
- A page's bars leave as its list scrolls down (`BarScroll`).
- A `Toast` is a message of the app (`neiro.messages`), in a window over the one in front. It stays Android's while none of ours
  is seen.
- Numbers are in the locale's digits: `grouped`, `localDigits`.
- Covers fade in only when they were downloaded just now (`DownloadedFade`).
- A menu item needs an icon. The wrapper for all menus is `DropdownMenu.kt`.
- A sheet with a search field is a window of its own and needs its own `BackHidesKeyboard()`.

## Icon and splash

- Each icon is an `activity-alias` in `app/src/icons`. **Once released, an alias or a theme `Theme.Neiro.SplashScreen.*` is
  never renamed or dropped:** launchers and Android keep their names, and the icon would vanish from people's home screens.
- Only the manifest's own alias (Line, teal) is ever disabled, the others go back to their default: Android drops the recent
  apps opened through one that is disabled.
- `LauncherIconSwitch` changes it when the app goes to the background.
- On Android 11 and older, `letBrushFinish` gives Mihon's function null: a second exit listener leaves the splash up for good.
- A drawing of the splash takes its ink from the theme, so load it by `LauncherIcon.splash`.
- `LineRun` has the end of the logo's line and the pen's width as numbers. They change with the logo.
