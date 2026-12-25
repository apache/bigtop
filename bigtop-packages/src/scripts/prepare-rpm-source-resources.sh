#!/usr/bin/env bash
# Licensed to the Apache Software Foundation (ASF) under one
# or more contributor license agreements. See the NOTICE file
# distributed with this work for additional information
# regarding copyright ownership. The ASF licenses this file
# to you under the Apache License, Version 2.0 (the
# "License"); you may not use this file except in compliance
# with the License. You may obtain a copy of the License at
#
#     http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing,
# software distributed under the License is distributed on an
# "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
# KIND, either express or implied. See the License for the
# specific language governing permissions and limitations
# under the License.

set -euo pipefail

if [ "$#" -ne 3 ]; then
  echo "Usage: $0 SOURCES_DIR SEED_ARCHIVE SPEC_FILE" >&2
  exit 2
fi

sources=$(cd "$1" && pwd -P)
seed=$(basename "$2")
spec=$3
archive=bigtop-packaging-resources.tar.gz
marker='# BIGTOP_PACKAGING_RESOURCES'
managed=0
if grep -Fxq "$marker" "$spec"; then managed=1; fi
if [ "$seed" = "$archive" ] || { [ -e "$sources/$archive" ] && [ "$managed" -eq 0 ]; }; then
  echo "Packaging-resource archive name is already in use" >&2
  exit 1
fi

# These directories are not packaging resources, even if left in a developer's
# staging inputs. Never follow a helper symlink outside the staged source tree.
while IFS= read -r -d '' link; do
  [ "$link" = "$sources/$seed" ] && continue
  resolved=$(readlink -m "$link")
  case "$resolved" in
    "$sources"|"$sources"/*) ;;
    *) echo "Packaging-resource symlink escapes SOURCES: $link" >&2; exit 1 ;;
  esac
done < <(find "$sources" \( -name .git -o -name .gradle -o -name .m2 -o -name .cache \
  -o -name __pycache__ -o -name node_modules -o -name target -o -name build \) -prune \
  -o -type l -print0)

# The seed archive is already a separate source; retain the complete helper
# tree, including files below directories that RPM Source tags do not recurse.
archive_tmp=$(mktemp "${sources%/*}/bigtop-packaging-resources.XXXXXX")
trap 'rm -f "$archive_tmp"' EXIT
tar -czf "$archive_tmp" -C "$sources" \
  --no-wildcards \
  --exclude="./$seed" --exclude="./$archive" --exclude="./$archive.tmp" \
  --wildcards \
  --exclude='*/.git' --exclude='*/.gradle' --exclude='*/.m2' --exclude='*/.cache' \
  --exclude='*/__pycache__' --exclude='*/node_modules' --exclude='*/target' \
  --exclude='*/build' --exclude='*.pyc' --exclude='*.pyo' .
chmod 0644 "$archive_tmp"
mv "$archive_tmp" "$sources/$archive"
if [ "$managed" -eq 1 ]; then exit 0; fi

source_no=$(awk '
  /^[[:space:]]*Source[0-9]*[[:space:]]*:/ {
    number = $0
    sub(/^[[:space:]]*Source/, "", number)
    sub(/[[:space:]]*:.*/, "", number)
    if (number + 0 > maximum) maximum = number + 0
  }
  END { print maximum + 1 }
' "$spec")
has_prep=$(awk '/^%prep([[:space:]]|$)/ { found = 1 } END { print found + 0 }' "$spec")

awk -v source_no="$source_no" -v archive="$archive" -v has_prep="$has_prep" -v marker="$marker" '
  function restore_resources() {
    printf "tar -xzf \"%%{SOURCE%d}\" -C \"%%{_sourcedir}\"\n", source_no
    restored = 1
  }
  {
    if (!declared && /^%(description|package|prep|build|install|check|clean|files|pre|post|changelog)([[:space:]]|$)/) {
      print marker
      printf "Source%d: %s\n\n", source_no, archive
      declared = 1
    }
    if (!has_prep && !restored && /^%(build|install)([[:space:]]|$)/) {
      print "%prep"
      restore_resources()
      print ""
    }
    print
    if (/^%prep([[:space:]]|$)/) restore_resources()
  }
  END { if (!declared || !restored) exit 1 }
' "$spec" > "$spec.resources.tmp"
mv "$spec.resources.tmp" "$spec"
