#!/bin/sh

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

set -ex

if [ $# != 1 ]; then
  echo "Creates bigtop/slaves image"
  echo
  echo "Usage: build.sh <PREFIX-OS-VERSION>"
  echo
  echo "Example: build.sh trunk-ubuntu-22.04"
  echo "       : build.sh 1.0.0-ubuntu-22.04"
  exit 1
fi

PREFIX=$(echo "$1" | cut -d '-' -f 1)
OS=$(echo "$1" | cut -d '-' -f 2)
VERSION=$(echo "$1" | cut -d '-' -f 3-)
ARCH=$(uname -m)
case "$ARCH" in
    aarch64|arm64)   ARCH="aarch64" ;;
    *)               ARCH="$ARCH" ;;
esac

## Workaround for docker defect on linaros cloud
if [ "${ARCH}" = "aarch64" ];then
  NETWORK="--network=host"
fi

# Decimals are not supported. Either use integers only
# e.g. 16.04 -> 16
VERSION_INT=$(echo "$VERSION" | cut -d '.' -f 1)

# setup puppet/modules path and update cmds
case ${OS} in
    ubuntu)
        if [ "${VERSION_INT}" -gt "16" ]; then
            PUPPET_MODULES="/usr/share/puppet/modules/bigtop_toolchain"
        else
            PUPPET_MODULES="/etc/puppet/modules/bigtop_toolchain"
        fi
        UPDATE_SOURCE="apt-get clean \&\& apt-get update"
        ;;
    debian)
        PUPPET_MODULES="/usr/share/puppet/modules/bigtop_toolchain"
        UPDATE_SOURCE="apt-get clean \&\& apt-get update"
        ;;
    fedora)
        PUPPET_MODULES="/etc/puppet/code/modules/bigtop_toolchain"
        UPDATE_SOURCE="dnf clean all \&\& dnf updateinfo"
        ;;
    centos)
        if [ "${VERSION_INT}" -gt "7" ]; then
            PUPPET_MODULES="/etc/puppetlabs/code/environments/production/modules/bigtop_toolchain"
            UPDATE_SOURCE="dnf clean all \&\& dnf updateinfo"
        else
            PUPPET_MODULES="/etc/puppet/modules/bigtop_toolchain"
            UPDATE_SOURCE="yum clean all \&\& yum updateinfo"
        fi
        ;;
    rockylinux)
        if [ "${VERSION_INT}" -ge "9" ]; then
           PUPPET_MODULES="/etc/puppet/code/environments/production/modules/bigtop_toolchain"
           UPDATE_SOURCE="dnf clean all \&\& dnf updateinfo"
        else
           PUPPET_MODULES="/etc/puppetlabs/code/environments/production/modules/bigtop_toolchain"
           UPDATE_SOURCE="dnf clean all \&\& dnf updateinfo"
        fi
        ;;
    opensuse)
        PUPPET_MODULES="/etc/puppet/modules/bigtop_toolchain"
        UPDATE_SOURCE="zypper clean \&\& zypper refresh"
        ;;
    openeuler)
        PUPPET_MODULES="/etc/puppet/modules/bigtop_toolchain"
        UPDATE_SOURCE="yum clean all \&\& yum updateinfo"
        ;;
    *)
        echo "[ERROR] Specified distro [${OS}] is not supported!"
        exit 1
esac

if [ "${ARCH}" != "x86_64" ];then
  VERSION="${VERSION}-${ARCH}"
fi

# generate Dockerfile for build
sed -e "s|PREFIX|${PREFIX}|;s|OS|${OS}|;s|VERSION|${VERSION}|" Dockerfile.template | \
  sed -e "s|PUPPET_MODULES|${PUPPET_MODULES}|;s|UPDATE_SOURCE|${UPDATE_SOURCE}|" > Dockerfile

if [ "$OS" = "openeuler" ];then
  sed -i "s|\"include bigtop_toolchain::installer\"|\"include bigtop_toolchain::installer\" --modulepath=/etc/puppet/modules/|g" Dockerfile
fi

sh ../build-image.sh ${NETWORK} --rm --build-arg OMP_THREAD_LIMIT \
    -t "bigtop/slaves:${PREFIX}-${OS}-${VERSION}" -f Dockerfile ../..
rm -f Dockerfile
