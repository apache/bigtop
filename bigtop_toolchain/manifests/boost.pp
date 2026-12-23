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

# Boost built from source, as required by the Hadoop native build.
# See dev-support/docker/pkg-resolver/install-boost.sh of Hadoop.
# It is installed under /usr/local instead of the boost packages of the distribution.
class bigtop_toolchain::boost {

  require bigtop_toolchain::packages

  $version = "1.86.0"
  $url = "https://github.com/boostorg/boost/releases/download/boost-$version"
  $boost = "boost-$version-b2-nodocs.tar.gz"
  $boostdir = "boost-$version"
  $prefix = "/usr/local"

  # Extract to a temporary directory and rename it at the end,
  # so that "creates" is satisfied only if all the steps succeeded.
  exec { "download boost":
    cwd     => "/usr/src",
    command => "/usr/bin/wget -O $boost $url/$boost && \
                /bin/rm -rf ${boostdir}.tmp && \
                mkdir -p ${boostdir}.tmp && \
                /bin/tar -xzf $boost -C ${boostdir}.tmp --strip-components=1 && \
                /bin/mv ${boostdir}.tmp $boostdir",
    creates => "/usr/src/$boostdir",
  }

  exec { "install boost":
    cwd     => "/usr/src/$boostdir",
    command => "/usr/src/$boostdir/bootstrap.sh --prefix=$prefix && \
                /usr/src/$boostdir/b2 -j\$(nproc) --without-python install && \
                /bin/rm -rf /usr/src/$boostdir/bin.v2",
    creates => "$prefix/lib/cmake/Boost-$version",
    require => Exec["download boost"],
    timeout => 7200
  }
}
