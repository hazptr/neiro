# Checks on a phone

[TESTING.md](../../TESTING.md#checks-on-a-phone) says how to run them and how to write one.

`src/main/assets/library.tachibk` is what the app is filled with: four series of old books, one for each way of reading, in two
categories. In each the first chapter is read and the second one is at page 3, and one series has an edited title. It was made in the
app and has to be changed there, as the app's own backup is what people restore:

1. Build and install `:app:assembleBenchmark` and `:neiro:device:source:assembleDebug`.
2. Open the file on the phone with Neiro, restore it, and trust "A bookshelf" in Browse.
3. Change what you need. What asks the site, such as opening a chapter, only works while a check runs.
4. More, Data and storage, Create backup, with everything under "Settings" off. Put the new file in place of the old one.

Then add what is new to the list in `Update.kt`, for versions that know it, and see the check fail without it.

The series are also in `Site.kt`, which has their chapters. Use old books only, no real source or site.
