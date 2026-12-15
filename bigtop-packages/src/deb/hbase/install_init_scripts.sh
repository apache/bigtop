#!/bin/bash
#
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

set -e

SRC_PKG=hbase@BIGTOP_PKG_SUFFIX@
for node in master regionserver rest thrift; do
    service_pkgdir=debian/$SRC_PKG-$node
    init_file=debian/$SRC_PKG-$node.init
    if [ "$node" == "regionserver" ] ; then
        # Region servers start from a different template that allows
        # them to run multiple concurrent instances of the daemon
        template=debian/regionserver-init.d.tpl
        sed -e "s|@INIT_DEFAULT_START@|2 3 4 5|" \
            -e "s|@INIT_DEFAULT_STOP@|0 1 6|" \
            -e "s|@HBASE_DAEMON@|$node|" \
            -e "s|@CHKCONFIG@|2345 87 13|" \
            -e 's|/usr/lib/hbase|@BIGTOP_LIB_DIR@/hbase|g' \
            -e 's|/etc/default|@BIGTOP_ETC_DEFAULT@|g' \
            $template > $init_file
    else
        sed -e "s|@HBASE_DAEMON@|$node|" \
            -e 's|/usr/lib/hbase|@BIGTOP_LIB_DIR@/hbase|g' \
            -e 's|/etc/default|@BIGTOP_ETC_DEFAULT@|g' \
            -e 's|/var/lib/hbase|@BIGTOP_PARENT_DIR@/var/lib/hbase|g' \
            debian/hbase.svc > debian/hbase-$node.svc
        bash debian/init.d.tmpl debian/hbase-$node.svc deb $init_file
    fi
    chmod 0755 $init_file

    mkdir -p $service_pkgdir/usr/share/lintian/overrides
    echo "$SRC_PKG-$node: new-package-should-close-itp-bug" > $service_pkgdir/usr/share/lintian/overrides/$SRC_PKG-$node

done

