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

service=hive-${1:?missing service name}
package=hive@BIGTOP_PKG_SUFFIX@-${1}
init_file=debian/${package}.${service}.init
defaults_dir=debian/tmp@BIGTOP_ETC_DEFAULT@

# Shared service files are copied after token rendering, so relocate them here.
relocate_paths() {
    sed -e 's|/usr/lib/hive|@BIGTOP_LIB_DIR@/hive|g' \
        -e 's|/usr/lib/hadoop|@BIGTOP_LIB_DIR@/hadoop|g' \
        -e 's|/var/lib/hive|@BIGTOP_PARENT_DIR@/var/lib/hive|g' \
        -e 's|/etc/default|@BIGTOP_ETC_DEFAULT@|g' \
        -e 's|HADOOP_PREFIX=/usr|HADOOP_PREFIX=@BIGTOP_PARENT_DIR@/usr|g' "$@"
}

bash debian/init.d.tmpl "debian/${service}.svc" deb "$init_file"
relocate_paths "$init_file" > "${init_file}.tmp"
mv "${init_file}.tmp" "$init_file"
chmod 0755 "$init_file"

install -d -m 0755 "$defaults_dir"
relocate_paths "debian/${service}.default" > "${defaults_dir}/${service}"
chmod 0644 "${defaults_dir}/${service}"
