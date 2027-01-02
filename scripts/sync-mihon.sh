#!/usr/bin/env bash
# Merge a Mihon release (or branch) into the current Neiro branch.
#
#   scripts/sync-mihon.sh v0.22.0      # a Mihon tag
#   scripts/sync-mihon.sh main         # Mihon's main branch
#   scripts/sync-mihon.sh --commit     # once the conflicts are resolved
#
# Merging rather than rebasing keeps Neiro's history and release tags intact, and each Mihon update's
# conflicts are resolved once. What is Neiro's own by now (scripts/owned-areas.txt) stays as it is: it doesn't start while
# Mihon changed something there that nobody has looked at, and doesn't commit while anything there differs from before.
# See PORTING.md for what to check afterwards.
set -euo pipefail

ref="${1:?usage: scripts/sync-mihon.sh <mihon tag or branch> | --commit}"
cd "$(git rev-parse --show-toplevel)"

mihon_version() { sed -n 's/^ *versionName = "\([0-9.]*\)"$/\1/p' | sed -n 1p; }

if [ "$ref" != --commit ]; then
    if [ -n "$(git status --porcelain)" ]; then
        echo "Working tree is not clean; commit or stash first." >&2
        exit 1
    fi

    git remote get-url mihon >/dev/null 2>&1 || git remote add mihon https://github.com/mihonapp/mihon.git
    git fetch --quiet --tags mihon
    target="mihon/$ref"
    git rev-parse --verify --quiet "$target" >/dev/null || target="$ref"
    target="$(git rev-parse --verify "$target^{commit}")"

    if ! scripts/owned-areas look "$target"; then
        echo
        echo "Look at each: copied with its test, or not needed with a word why, in commits of their own."
        echo "Then move that area's \"seen\" on to $(git rev-parse --short "$target") and start again (PORTING.md, \"Owned areas\")."
        exit 1
    fi

    # Files that are Neiro's own under a name Mihon has too stay as they are. One Mihon adds to a folder of its own stays
    # there, also when we moved that folder
    keep=(-c core.attributesFile="$PWD/scripts/keep-ours" -c merge.ours.driver=true -c merge.directoryRenames=false)
    # It ends the same for conflicts and for anything else that goes wrong, but then there is no merge
    git "${keep[@]}" merge --no-ff --no-commit -m "Merge Mihon $ref" "$target" || git rev-parse -q --verify MERGE_HEAD >/dev/null
    if ! git rev-parse -q --verify MERGE_HEAD >/dev/null; then
        echo "Nothing to merge: Mihon $ref is in already."
        exit 0
    fi
    scripts/owned-areas put-back
fi

if ! git rev-parse -q --verify MERGE_HEAD >/dev/null; then
    echo "No merge under way." >&2
    exit 1
fi
if [ -n "$(git diff --name-only --diff-filter=U)" ]; then
    echo
    echo "Conflicts to resolve:"
    git diff --name-only --diff-filter=U | sed 's/^/  /'
    echo
    echo "Resolve them keeping Neiro's hooks (see PORTING.md), then: git add <them> && scripts/sync-mihon.sh --commit"
    exit 1
fi
if ! scripts/owned-areas check; then
    echo
    echo "These are Neiro's own. What they need goes into a commit of its own; scripts/owned-areas put-back takes it out here."
    exit 1
fi
before="$(git show HEAD:app/build.gradle.kts | mihon_version)"
git commit --no-edit

after="$(mihon_version < app/build.gradle.kts)"
if [ "$before" != "$after" ]; then
    # A new Mihon version: the Neiro release on top of it starts again at 1
    sed -i 's/^release=.*/release=1/' neiro.properties
    git commit --quiet -m "Neiro release 1 on Mihon $after" neiro.properties
    echo "Mihon $before -> $after: neiro.properties reset to release=1"
fi

echo "Merged. Next: build, run the tests and the device checks in PORTING.md."
