#!/usr/bin/env bash
# Runs `llm-rts select` for the checked-out commit and turns the inventory tests it did NOT select
# into exclusions, like babelrts-select. Exclusions are additive in surefire and Gradle,
# so executed tests = LLM selection AND project filters AND own filters.
# Test classes outside the llm-rts inventory are never excluded and therefore always run.
#
# Usage: llm-rts-select <technique> <model>
#        technique: prune | ast | agent = approach A | B | C
#        model:     key in config/models.yaml (e.g. qwen3.8-27b)
# Env:   LLM_RTS_PROJECT   project key in config/projects.yaml (required)
#        LLM_RTS_RECORDS   directory that keeps every run-record (optional, e.g. on /ci-cache)
#
# Writes outside the checkout:
#   /tmp/llm-rts/                       selection.json, run-record.json, selected-tests.txt, inventory.txt
#   /tmp/llm-rts-excluded-classes.txt   FQNs of the unselected inventory tests (llm-rts-exclude.init.gradle)
#   /tmp/llm-rts-excludes.txt           the same as patterns for -Dsurefire.excludesFile
#   LLM_RTS_SELECTION=all|none|some|failed  in $GITHUB_ENV
# A failed selection (e.g. the model's answer hit max_tokens) prints an error and sets
# LLM_RTS_SELECTION=failed but exits 0, so the job goes on: the test step then runs nothing and
# fails, the run is reported RED, and the next commits are not affected.

set -euo pipefail
export LC_ALL=C  # one byte order for sort and comm
: "${LLM_RTS_PROJECT:?LLM_RTS_PROJECT must name the project in projects.yaml}"
TECHNIQUE=${1:?usage: llm-rts-select <prune|ast|agent> <model>}
MODEL=${2:?usage: llm-rts-select <prune|ast|agent> <model>}
T=/tmp/llm-rts
rm -rf "$T" "$T"-excluded-classes.txt "$T"-excludes.txt
mkdir -p "$T"
: > "$T"-excluded-classes.txt
: > "$T"-excludes.txt

keep_record() {
  if [ -n "${LLM_RTS_RECORDS:-}" ] && [ -f "$T/run-record.json" ]; then
    dir="$LLM_RTS_RECORDS/${GITHUB_REPOSITORY:-local}"
    mkdir -p "$dir" && cp "$T/run-record.json" "$dir/${GITHUB_RUN_ID:-0}-$TECHNIQUE.json" \
      || echo "warning: could not keep the run-record in $dir"
  fi
}
trap keep_record EXIT

if ! BASE=$(git rev-parse --verify -q HEAD^); then
  # The replay's seed commit has no parent => nothing to diff against => run everything.
  echo "LLM_RTS_SELECTION=all" >> "${GITHUB_ENV:-/dev/null}"
  echo "llm-rts: seed commit without parent, all tests run"
  exit 0
fi

if ! llm-rts select --technique "$TECHNIQUE" --model "$MODEL" --project "$LLM_RTS_PROJECT" --repo . \
  --base "$BASE" --head HEAD \
  --out "$T/selection.json" --record "$T/run-record.json" \
  --tests-out "$T/selected-tests.txt" --inventory-out "$T/inventory.txt"; then
  REASON=$(jq -r '.error // "no run-record"' "$T/run-record.json" 2>/dev/null || echo "no run-record")
  echo "LLM_RTS_SELECTION=failed" >> "${GITHUB_ENV:-/dev/null}"
  echo "::error title=llm-rts selection failed ($TECHNIQUE)::${REASON:0:500}"
  echo "LLM-RTS SELECTION FAILED ($TECHNIQUE): $REASON"
  exit 0
fi

TOTAL=$(wc -l < "$T/inventory.txt")
if [ "$(cat "$T/selected-tests.txt")" = '*' ]; then
  MODE=all SELECTED=$TOTAL EXCLUDED=0
else
  sort -u "$T/selected-tests.txt" > "$T/selected-sorted.txt"
  sort -u "$T/inventory.txt" | comm -23 - "$T/selected-sorted.txt" > "$T"-excluded-classes.txt
  # An empty excludes file keeps surefire's defaults. A non-empty one replaces the default **/*$*, so add it back.
  if [ -s "$T"-excluded-classes.txt ]; then
    { echo '**/*$*'; tr . / < "$T"-excluded-classes.txt | awk '{ print $0 ".java"; print $0 "$*" }'; } > "$T"-excludes.txt
  fi
  SELECTED=$(wc -l < "$T/selected-sorted.txt")
  EXCLUDED=$(wc -l < "$T"-excluded-classes.txt)
  if [ "$SELECTED" -eq 0 ]; then MODE=none; elif [ "$EXCLUDED" -eq 0 ]; then MODE=all; else MODE=some; fi
fi
echo "LLM_RTS_SELECTION=$MODE" >> "${GITHUB_ENV:-/dev/null}"
echo "llm-rts ($TECHNIQUE) selected $SELECTED, excluded $EXCLUDED of $TOTAL inventory test classes ($MODE)"
cat "$T/selected-tests.txt"
