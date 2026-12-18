#!/usr/bin/env bash
# Runs BabelRTS on the checkout and turns the test classes it did NOT select into exclusions.
# Exclusions are additive in surefire and Gradle, so the project's own filters and the workflow's
# filters still apply: executed tests = BabelRTS selection AND project filters AND own filters.
#
# Usage: babelrts-select [dir...]   (default: .; e.g. only the tested modules)
#
# Writes (outside the checkout, Apache RAT fails on unknown files):
#   /tmp/babelrts-selected-files.txt    test files selected by BabelRTS
#   /tmp/babelrts-excluded-classes.txt  FQNs of the unselected test classes (babelrts-exclude.init.gradle)
#   /tmp/babelrts-excludes.txt          the same as patterns for -Dsurefire.excludesFile
#   BABELRTS_SELECTION=all|none|some    in $GITHUB_ENV
set -euo pipefail
: "${BABELRTS_STATE:?BABELRTS_STATE must point to the BabelRTS state file}"
T=/tmp/babelrts

# stdin: one Java file per line; stdout: "<file>\t<package>" for files with a package declaration.
packages() {
  tr '\n' '\0' | xargs -0 -r awk 'FNR == 1 { done = 0 }
    !done && match($0, /^[ \t]*package[ \t]+[A-Za-z0-9_.]+/) {
      p = substr($0, RSTART, RLENGTH); sub(/^[ \t]*package[ \t]+/, "", p)
      print FILENAME "\t" p; done = 1; nextfile }'
}
# stdin: packages() output; stdout: fully qualified class names.
fqns() { awk -F'\t' '{ c = $1; sub(/^.*\//, "", c); sub(/\.java$/, "", c); print $2 "." c }' | sort -u; }

find "${@:-.}" -regex '.*/\.[^/]*' -prune -o -regex '.*/src/[^/]*/resources[^/]*' -prune \
    -o \( -name target -o -name build \) -not -path '*/src/*' -prune -o -name '*.java' -print \
  | sed 's#^\./##' | packages > $T-packages.tsv

# BabelRTS maps files to classes via the literal -s/-t folders, so pass the
# concrete source roots: a file's directory minus its package path.
awk -F'\t' '{ d = $1; sub(/\/[^\/]*$/, "", d); p = $2; gsub(/\./, "/", p); n = length(d) - length(p)
    if (n > 1 && substr(d, n) == "/" p) print substr(d, 1, n - 1) }' $T-packages.tsv | sort -u > $T-roots.txt

# Source roots matching this are test roots. A project with tests elsewhere sets BABELRTS_TEST_ROOTS.
TEST_ROOT=${BABELRTS_TEST_ROOTS:-'(^|/)src/[^/]*[Tt]est[^/]*(/|$)'}
grep -E "$TEST_ROOT" $T-roots.txt > $T-test-roots.txt || true
grep -vE "$TEST_ROOT" $T-roots.txt > $T-source-roots.txt || true
mapfile -t SOURCES < $T-source-roots.txt
mapfile -t TESTS < $T-test-roots.txt
babelrts -l java -f "$BABELRTS_STATE" -s "${SOURCES[@]}" -t "${TESTS[@]}" > $T-selected-files.txt

# Excluded = all test classes minus the selected ones.
# Test files BabelRTS doesn't know (generated, other languages) are never excluded and always run.
awk -F'\t' -v re="$TEST_ROOT" '$1 ~ re' $T-packages.tsv | fqns > $T-test-classes.txt
packages < $T-selected-files.txt | fqns > $T-selected-classes.txt
comm -23 $T-test-classes.txt $T-selected-classes.txt > $T-excluded-classes.txt
# An empty excludes file keeps surefire's defaults. A non-empty one replaces the default **/*$*, so add it back.
: > $T-excludes.txt
if [ -s $T-excluded-classes.txt ]; then
  { echo '**/*$*'; tr . / < $T-excluded-classes.txt | awk '{ print $0 ".java"; print $0 "$*" }'; } > $T-excludes.txt
fi

SELECTED=$(wc -l < $T-selected-files.txt)
TOTAL=$(wc -l < $T-test-classes.txt)
EXCLUDED=$(wc -l < $T-excluded-classes.txt)
if [ "$SELECTED" -eq 0 ]; then MODE=none; elif [ "$EXCLUDED" -eq 0 ]; then MODE=all; else MODE=some; fi
echo "BABELRTS_SELECTION=$MODE" >> "${GITHUB_ENV:-/dev/null}"
echo "BabelRTS selected $SELECTED test files, excluded $EXCLUDED of $TOTAL test classes ($MODE)"
cat $T-selected-files.txt
