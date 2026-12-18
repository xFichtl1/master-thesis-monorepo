#!/usr/bin/env bash
# Shares the built workspace between all RTS workflows of one replay commit, so
# only the first job has to full build. Runs before the energy measurement starts, so it changes
# no measured value.
#
# Usage: rts-build-cache restore   right after actions/checkout, before any step edits files
#        rts-build-cache save      after the build, before the energy measurement starts
#
# One slot on the runner's cache volume, keyed by repository and commit. A save deletes the
# workspaces of older commits, so the disk holds one built workspace at a time (unlike actcache,
# which would keep one per commit). The volume root belongs to root on the runner.
# Create the directory once:
#   docker run --rm -u root -v forgejo-java-cache:/ci-cache --entrypoint bash ci-base-image \
#     -c 'mkdir -p /ci-cache/rts-build && chown ci:ci /ci-cache/rts-build'
# Without it (or on any cache error) the job warns and builds from scratch.

set -uo pipefail
DIR=${RTS_BUILD_CACHE_DIR:-/ci-cache/rts-build}
KEY=$(echo "${GITHUB_REPOSITORY:?}-${GITHUB_SHA:?}" | tr / _)
TAR=$DIR/$KEY.tar

case ${1:?usage: rts-build-cache restore|save} in
  restore)
    if [ ! -f "$TAR" ]; then
      echo "rts-build-cache: no built workspace for $KEY yet, this job builds it"
      exit 0
    fi
    # Another workflow's build may have edited tracked files (sed on pom.xml, ...) or left helper
    # files: reset them to the commit, keep only the ignored build outputs.
    if tar -xpf "$TAR" && git reset -q --hard HEAD && git clean -q -fd; then
      echo "RTS_BUILD_CACHE_HIT=true" >> "${GITHUB_ENV:-/dev/null}"
      echo "rts-build-cache: restored the built workspace of $KEY"
    else
      echo "::warning::rts-build-cache: restoring $TAR failed, back to the plain checkout"
      git clean -q -fdx && git reset -q --hard HEAD
    fi
    ;;
  save)
    if [ "${RTS_BUILD_CACHE_HIT:-}" = true ]; then
      echo "rts-build-cache: restored at the start, nothing to save"
      exit 0
    fi
    # .git stays out: the workflows check out with different depths.
    if mkdir -p "$DIR" && tar -cpf "$TAR.$$" --exclude=./.git . && mv "$TAR.$$" "$TAR"; then
      find "$DIR" -maxdepth 1 -name '*.tar*' ! -name "$KEY.tar*" -delete
      echo "rts-build-cache: saved $(du -h "$TAR" | cut -f1) for $KEY"
    else
      rm -f "$TAR.$$"
      echo "::warning::rts-build-cache: could not save the built workspace in $DIR, the next jobs build from scratch"
    fi
    ;;
  *)
    echo "usage: rts-build-cache restore|save" >&2
    exit 2
    ;;
esac
