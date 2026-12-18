#!/usr/bin/env bash
# Runs the given HyRTS select command (Maven goal or Gradle -Dhyrts.mode=select) and turns the test
# classes HyRTS did NOT select into surefire exclusions, one file per module. Exclusions are additive
# in surefire, so the project's own filters and the workflow's filters still apply: executed tests =
# HyRTS selection AND project filters AND own filters. Gradle applies HyRTS's exclusions itself.
#
# Usage: hyrts-select <select command...>
#
# Reads the per-module state dirs under $HYRTS_STATE that the command wrote. Writes (outside the
# checkout, Apache RAT fails on unknown files):
#   /tmp/hyrts-excludes/<module>.txt  patterns for -Dsurefire.excludesFile, <module> being the state
#                                     dir relative to $HYRTS_STATE (Maven: <groupId>/<artifactId>)
#   HYRTS_SELECTION=all|none|some     in $GITHUB_ENV
set -euo pipefail
: "${HYRTS_STATE:?HYRTS_STATE must point to the HyRTS state root}"
OUT=/tmp/hyrts-excludes
rm -rf "$OUT" /tmp/hyrts-timing
mkdir -p "$OUT"
touch /tmp/hyrts-select-start
"$@"

count() { if [ -f "$1" ]; then awk 'NF { n++ } END { print n + 0 }' "$1"; else echo 0; fi; }
SELECTED=0 EXCLUDED=0 MODULES=0
# select rewrites excludes.txt in every state dir it ran for; older ones are stale modules.
while IFS= read -r -d '' f; do
  dir=$(dirname "$f") module=${f#"$HYRTS_STATE"/}
  module=${module%/excludes.txt}
  mkdir -p "$OUT/$(dirname "$module")"
  # An empty excludes file keeps surefire's defaults; a non-empty one replaces the default **/*$*,
  # so add it back (nested classes run through their outer class).
  : > "$OUT/$module.txt"
  if [ -s "$f" ]; then
    # Maven writes **/pkg/Cls.java, Gradle pkg.Cls.
    { echo '**/*$*'; sed -E 's#^\*\*/##; s#\.java$##' "$f" | tr . / | awk 'NF { print $0 ".java"; print $0 "$*" }'; } > "$OUT/$module.txt"
  fi
  MODULES=$((MODULES + 1))
  EXCLUDED=$((EXCLUDED + $(count "$f")))
  SELECTED=$((SELECTED + $(count "$dir/pending/coverage/selected-tests.txt")))
done < <(find "$HYRTS_STATE" -name excludes.txt -newer /tmp/hyrts-select-start -print0)

if [ "$SELECTED" -eq 0 ]; then MODE=none; elif [ "$EXCLUDED" -eq 0 ]; then MODE=all; else MODE=some; fi
echo "HYRTS_SELECTION=$MODE" >> "${GITHUB_ENV:-/dev/null}"
echo "HyRTS selected $SELECTED and excluded $EXCLUDED test classes in $MODULES modules ($MODE)"
