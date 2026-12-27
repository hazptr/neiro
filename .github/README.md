<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="assets/wordmark-dark.svg">
  <img src="assets/wordmark-light.svg" width="300" alt="Neiro">
</picture>

Manga reader for Android

[**Download**](https://github.com/hazptr/neiro/releases/latest) · [F-Droid](https://fdroid.link/#https://hazptr.github.io/neiro/fdroid/repo?fingerprint=71C1BD1851EC6CA6848389F410A9AF008B7E3B880FED5E25EDB0949548E110AA) · [Website](https://hazptr.github.io/neiro/) · [Discord](https://discord.gg/rxsk7k2S3s)

Android 8.0 or newer

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="assets/screens-dark.webp">
  <img src="assets/screens-light.webp" alt="Neiro's Home, library and series page">
</picture>

</div>

Neiro reads manga, webtoons and comics. You add what it reads from as extensions, or open files on your device.

## What it does

**Home**
- Opens on the page you stopped on
- New chapters and history
- Suggestions from the series you read

**Chapters**
- One row per chapter, or every upload
- Switch to another group's upload while reading
- Preferred groups and blocked groups
- Missing chapters are marked
- Music, for sources that have it

**Library**
- Categories inside categories, with a lock
- Filter by score, age rating or original language
- Failed updates with the reason, and a retry

**Sources and downloads**
- Saved filters, and search inside long filter lists
- Moving a series to another source keeps its downloads
- Downloads by series, with sizes
- Extensions update themselves

**Looks**
- Line, Cut and Material, each with its own icon
- Pick the icon and its color
- Light, dark and black
- Phones and tablets

**Also**
- Offline reading
- 10+ trackers
- Scheduled updates
- Local files and backups

No analytics and no crash reports.

## Screenshots

| Home | Library | Series |
|---|---|---|
| ![Home](assets/home.webp) | ![Library](assets/library.webp) | ![Series page](assets/series.webp) |

| A cover, tapped | Chapters | About |
|---|---|---|
| ![Library with a series open](assets/open.webp) | ![Chapters](assets/chapters.webp) | ![About a series](assets/about.webp) |

| Line | Cut | Material |
|---|---|---|
| ![Line](assets/look-line.webp) | ![Cut](assets/look-cut.webp) | ![Material](assets/look-material.webp) |

![Home on a tablet](assets/tablet.webp)

## Install

**GitHub:** get the APK from [Releases](https://github.com/hazptr/neiro/releases/latest) and open it. Neiro checks for new versions.

**F-Droid:** add the repo, then install Neiro from there. Updates come through F-Droid.

    https://hazptr.github.io/neiro/fdroid/repo

To move a library from Mihon, make a backup there and restore it in Neiro. It works the other way round too.

## Extensions

Neiro comes without any sources. Extensions made for Mihon work as they are.

The [Neiro store](https://hazptr.github.io/neiro-extensions/) has some that play music with a chapter, marked with a note on their icon.

## Build

You need a JDK (the version is in [.java-version](.java-version)) and the Android SDK.

    git clone https://github.com/hazptr/neiro
    cd neiro
    ./gradlew assembleDebug

[CONTRIBUTING](CONTRIBUTING.md) has the rest, and [PORTING](../PORTING.md) shows how the code is laid out.

Something broken? Open an [issue](https://github.com/hazptr/neiro/issues).

## Credit

Neiro is based on [Mihon](https://github.com/mihonapp/mihon), which carries on from Tachiyomi. Most of the code is theirs.

Neiro has nothing to do with the sites that extensions read from, and hosts no content.

Comics in the pictures: [Pepper&Carrot](https://www.peppercarrot.com) by David Revoy ([CC BY 4.0](https://creativecommons.org/licenses/by/4.0/), cropped).
[Wuffle](https://archive.org/details/piti-yindee-comics) by Piti Yindee ([CC0](https://creativecommons.org/publicdomain/zero/1.0/)). Little Nemo and Rarebit Fiend by Winsor McCay, Krazy Kat by George Herriman,
prints and books by Hokusai, Kuniyoshi and Yoshitoshi, Tokyo Puck by Kitazawa Rakuten, Kodomo no Kuni by Takehisa Yumeji: public domain.

## License

    Copyright © 2015 Javier Tomás
    Copyright © 2024 Mihon Open Source Project
    Copyright © 2026 hazptr

    Licensed under the Apache License, Version 2.0 (the "License");
    you may not use this file except in compliance with the License.
    You may obtain a copy of the License at

    http://www.apache.org/licenses/LICENSE-2.0

    Unless required by applicable law or agreed to in writing, software
    distributed under the License is distributed on an "AS IS" BASIS,
    WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
    See the License for the specific language governing permissions and
    limitations under the License.
