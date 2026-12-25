#!/usr/bin/env bash
# Posts a published release to Discord: its notes and download links.
#   GH_REPO=hazptr/neiro DISCORD_WEBHOOK=<url> announce-release.sh <tag>
# Without DISCORD_WEBHOOK it prints the message instead. DISCORD_ROLE is pinged for full releases, not prereleases.
set -euo pipefail

tag="${1:?usage: announce-release.sh <tag>}"

message=$(gh release view "$tag" --json name,body,url,isDraft,isPrerelease,assets | jq --arg role "${DISCORD_ROLE:-}" '
  def link($label): if . then "- [\($label)](\(.url))" else empty end;
  # Whole lines only, up to what fits in an embed next to the downloads
  def fit($max; $url): reduce split("\n")[] as $line ({text: "", cut: false};
      if .cut or (.text + $line | length) > $max then .cut = true else .text += $line + "\n" end)
    | if .cut then .text + "\n[Full notes](\($url))" else .text end;

  if .isDraft then error("release is a draft") else . end
  | .url as $url
  | (if .isPrerelease or $role == "" then [] else [$role] end) as $ping
  | [.assets[] | select(.name | endswith(".apk"))] as $apks
  | def apk($abi): first($apks[] | select(.name | contains($abi))) // null;
    def universal: first($apks[] | select(.name | test("arm|x86") | not)) // null;
  # The part after the last <!--> is only for the release page
  (.body | gsub("\r"; "") | split("<!-->") | if length > 1 then .[:-1] else . end | join("<!-->")
    | gsub("^\\s+|\\s+$"; "")) as $notes
  | {
      content: (["**\(.name) is out**"] + ($ping | map("<@&\(.)>")) | join(" ")),
      allowed_mentions: {parse: [], roles: $ping},
      embeds: [{
        title: "Release page",
        url: $url,
        color: 35195,
        description: ([
          ($notes | fit(3000; $url)),
          "### Download",
          (apk("arm64-v8a") | link("Most phones (arm64-v8a)")),
          (apk("armeabi-v7a") | link("Older 32-bit phones (armeabi-v7a)")),
          (universal | link("Not sure? Works on everything"))
        ] | join("\n"))
      }]
    }')

if [ -z "${DISCORD_WEBHOOK:-}" ]; then
  if [ -n "${CI:-}" ]; then
    echo "DISCORD_RELEASES_WEBHOOK is not set" >&2
    exit 1
  fi
  echo "$message"
  exit
fi

curl --fail-with-body --silent --show-error --retry 3 --output /dev/null \
  --json "$message" "$DISCORD_WEBHOOK?wait=true"
echo "Announced $tag"
