#!/usr/bin/env bash
# Neiro backups have to restore in Mihon, and Mihon's in Neiro. Against the last Mihon commit Neiro merged, the backup
# models may only gain fields numbered 9000 and up: Mihon's own fields stay as they are (nothing removed, renumbered or
# retyped), and Mihon's future fields, numbered below 9000, can't land on one of Neiro's. The only ones below are the
# edits of a series as TachiyomiSY and Komikku have them: exactly theirs, and never a number Mihon has taken since.
#
#   scripts/check-backup-compat.sh [mihon ref]    # default mihon/main; run from the repo root
set -euo pipefail

mihon=${1:-mihon/main}
base=$(git merge-base HEAD "$mihon")
models=app/src/main/java/eu/kanade/tachiyomi/data/backup/models

theirs=(
    '@ProtoNumber(602) var customStatus: Int = 0,'
    '@ProtoNumber(603) var customThumbnailUrl: String? = null,'
    '@ProtoNumber(800) var customTitle: String? = null,'
    '@ProtoNumber(801) var customArtist: String? = null,'
    '@ProtoNumber(802) var customAuthor: String? = null,'
    '@ProtoNumber(804) var customDescription: String? = null,'
    '@ProtoNumber(805) var customGenre: List<String>? = null,'
)

file=
problems=()
for field in "${theirs[@]}"; do
    number=${field%%' '*}
    count=$(git show "HEAD:$models/BackupManga.kt" | grep -cF "$number" || true)
    ((count == 1)) || problems+=("$count times in BackupManga, not once: $number")
done
while IFS= read -r line; do
    case $line in
        '+++ '*) file=$line && continue ;;
        '--- '*) continue ;;
    esac
    code=${line:1}
    trimmed=${code#"${code%%[![:space:]]*}"}
    # Blank lines and comments carry no data
    [[ -z $trimmed || $trimmed == //* || $trimmed == \** || $trimmed == /\** ]] && continue
    case $line in
        -*) problems+=("changed or removed: $trimmed") ;;
        +*)
            [[ $file == */BackupManga.kt ]] && printf '%s\n' "${theirs[@]}" | grep -qxF -- "$trimmed" && continue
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
echo "Backup models: Mihon's ($(git rev-parse --short "$base")) plus Neiro fields numbered 9000 and up, and TachiyomiSY's edits."
