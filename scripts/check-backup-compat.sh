#!/usr/bin/env bash
# Neiro backups have to restore in Mihon, and Mihon's in Neiro. Against the last Mihon commit Neiro merged, the backup
# models may only gain fields numbered 9000 and up: Mihon's own fields stay as they are (nothing removed, renumbered or
# retyped), and Mihon's future fields, numbered below 9000, can't land on one of Neiro's.
#
#   scripts/check-backup-compat.sh [mihon ref]    # default mihon/main; run from the repo root
set -euo pipefail

mihon=${1:-mihon/main}
base=$(git merge-base HEAD "$mihon")
models=app/src/main/java/eu/kanade/tachiyomi/data/backup/models

problems=()
while IFS= read -r line; do
    case $line in
        '+++ '* | '--- '*) continue ;;
    esac
    code=${line:1}
    trimmed=${code#"${code%%[![:space:]]*}"}
    # Blank lines and comments carry no data
    [[ -z $trimmed || $trimmed == //* || $trimmed == \** || $trimmed == /\** ]] && continue
    case $line in
        -*) problems+=("changed or removed: $trimmed") ;;
        +*)
            if [[ $code =~ @ProtoNumber\(([0-9]+)\) ]] && ((BASH_REMATCH[1] < 9000)); then
                problems+=("Neiro field below 9000: $trimmed")
            fi
            ;;
    esac
done < <(git diff -U0 "$base" HEAD -- "$models")

if ((${#problems[@]})); then
    echo "Backup models differ from Mihon ($(git rev-parse --short "$base")) in ways Mihon can't read back:"
    printf '  %s\n' "${problems[@]}"
    exit 1
fi
echo "Backup models: Mihon's ($(git rev-parse --short "$base")) plus Neiro fields numbered 9000 and up."
