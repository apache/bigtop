#!/bin/bash
# Licensed to the Apache Software Foundation (ASF) under one or more
# contributor license agreements.  See the NOTICE file distributed with
# this work for additional information regarding copyright ownership.
# The ASF licenses this file to You under the Apache License, Version 2.0
# (the "License"); you may not use this file except in compliance with
# the License.  You may obtain a copy of the License at
#
#     http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.

set -euo pipefail
shopt -s nullglob

# Keep files assigned to another binary package out of the main package.
excludes=()
for package in hive@BIGTOP_PKG_SUFFIX@-jdbc hive@BIGTOP_PKG_SUFFIX@-hbase; do
    while IFS= read -r pattern; do
        excludes+=("${pattern#/}")
    done < "debian/${package}.install"
done

for entry in debian/tmp@BIGTOP_LIB_DIR@/hive/* debian/tmp@BIGTOP_LIB_DIR@/hive/lib/*; do
    case "$entry" in
        debian/tmp@BIGTOP_LIB_DIR@/hive/lib|debian/tmp@BIGTOP_LIB_DIR@/hive/jdbc)
            continue
            ;;
    esac
    path=${entry#debian/tmp/}
    excluded=false
    for pattern in "${excludes[@]}"; do
        if [[ "$path" == $pattern ]]; then
            excluded=true
            break
        fi
    done
    if [[ "$excluded" == false ]]; then
        printf '%s\n' "$path"
    fi
done

cat debian/hive.install.include
