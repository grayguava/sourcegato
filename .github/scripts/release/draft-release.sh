#!/usr/bin/env bash
# Creates the draft GitHub release for the tag in $1, notes copied from the
# rolling .github/RELEASE_TEMPLATE.md with <commit>, <previous> and <tag>
# substituted. Does nothing when the release already exists, so a re-run is
# safe. Publishing the draft creates the tag; JitPack builds from that tag.
set -euo pipefail

tag="${1:?tag required}"

if ! printf %s "$tag" | grep -Eq '^[0-9]+\.[0-9]+\.[0-9]+([-.+][0-9A-Za-z.-]+)?$'; then
  echo "::error::Not a valid version: $tag"
  exit 1
fi

if gh release view "$tag" >/dev/null 2>&1; then
  echo "Release $tag already exists, nothing to do."
  exit 0
fi

# The release before this one, for the changelog link. The draft for this
# release does not exist yet, so the newest published one is the last.
previous="$(gh release list --limit 1 --json tagName --jq '.[0].tagName' || true)"
if [ -z "$previous" ]; then previous="$tag"; fi

notes="$(sed -e "s|<commit>|$GITHUB_SHA|g" -e "s|<previous>|$previous|g" \
  -e "s|<tag>|$tag|g" .github/RELEASE_TEMPLATE.md)"
printf '%s\n' "$notes" > "$RUNNER_TEMP/release-notes.md"

gh release create "$tag" \
  --draft \
  --title "v$tag" \
  --target "$GITHUB_SHA" \
  --notes-file "$RUNNER_TEMP/release-notes.md"

echo "Draft release $tag created at $GITHUB_SHA. Review it, then publish: publishing creates the tag, and JitPack builds from that tag."
