# Neiro

An Android manga reader built on Mihon, which it follows release by release.

- Neiro's code goes in its own files, with only short hooks in Mihon's. [PORTING.md](PORTING.md) has the rules and what
  to run before a commit.
- Keep it simple: one place for each rule, no old way next to the new one, no settings nobody asked for.
- People's downloads, reading progress and backups come first. When in doubt, keep the file.
- Add a test only for a fault a user would notice. One that fails by chance has a cause: find it, don't rerun it.
- Text in the app is short and plain. Never name a source or site anywhere in this repo.
- What users notice gets a short line in [NEIRO_CHANGES.md](NEIRO_CHANGES.md).
- Stay on the task, and say what you couldn't check.
- Commit, push, open pull requests or write to others only when the user asks for it.
