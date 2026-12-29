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

class bigtop_toolchain::protobuf {

  require bigtop_toolchain::packages

  # Protobuf and Abseil built from source, as required by the Hadoop native build.
  # See dev-support/docker/pkg-resolver/install-protobuf.sh of Hadoop.
  $protobuf_version = "3.25.5"
  $protobuf_url = "https://github.com/protocolbuffers/protobuf/archive/refs/tags/v$protobuf_version.tar.gz"
  $protobufdir = "protobuf-$protobuf_version"
  # protoc of protobuf 3.25.x reports its version as "libprotoc 25.x".
  $protoc_version = "libprotoc 25.5"
  $abseil_version = "20230802.1"
  $abseil_url = "https://github.com/abseil/abseil-cpp/archive/refs/tags/$abseil_version.tar.gz"
  $abseil = "abseil-cpp-$abseil_version.tar.gz"

  # Extract to a temporary directory and rename it at the end,
  # so that "creates" is satisfied only if all the steps succeeded.
  exec { "download protobuf":
     cwd  => "/usr/src",
     command => "/usr/bin/wget -O $protobufdir.tar.gz $protobuf_url && \
                 /usr/bin/wget -O $abseil $abseil_url && \
                 /bin/rm -rf ${protobufdir}.tmp && \
                 mkdir -p ${protobufdir}.tmp && \
                 /bin/tar -xzf $protobufdir.tar.gz -C ${protobufdir}.tmp --strip-components=1 && \
                 mkdir -p ${protobufdir}.tmp/third_party/abseil-cpp && \
                 /bin/tar -xzf $abseil -C ${protobufdir}.tmp/third_party/abseil-cpp --strip-components=1 && \
                 /bin/mv ${protobufdir}.tmp $protobufdir",
     creates => "/usr/src/$protobufdir",
  }

  # Abseil 20230802.1 uses uintptr_t without including its header on GCC 15.
  file_line { "include cstdint in Abseil container_memory.h":
    path    => "/usr/src/${protobufdir}/third_party/abseil-cpp/absl/container/internal/container_memory.h",
    line    => '#include <cstdint>',
    after   => '^#include <cstddef>$',
    require => Exec["download protobuf"],
  }

  exec { "install protobuf":
     cwd => "/usr/src/$protobufdir",
     command => "cmake -S . -B build -DCMAKE_POSITION_INDEPENDENT_CODE=ON -Dprotobuf_BUILD_TESTS=OFF && \
                 cmake --build build --parallel \$(nproc) && \
                 cmake --install build --prefix /usr/local",
     unless => "/usr/local/bin/protoc --version | grep -qx '$protoc_version'",
     path => ["/usr/local/bin", "/usr/bin", "/bin"],
     provider => shell,
     require => File_line["include cstdint in Abseil container_memory.h"],
     timeout => 3000
  }

  if ($architecture in ['aarch64', 'ppc64le']) {
    file { "/usr/src/0001-Backport-atomic-operations-with-support-of-arm64-and.patch":
      source => "puppet:///modules/bigtop_toolchain/0001-Backport-atomic-operations-with-support-of-arm64-and.patch"
    }

    file { "/usr/src/0001-CVE-2021-22569-Improve-performance-of-parsing-unknow.patch":
      source => "puppet:///modules/bigtop_toolchain/0001-CVE-2021-22569-Improve-performance-of-parsing-unknow.patch"
    }

    exec { "download protobuf 2.5.0":
      cwd  => "/usr/src",
      command => "/usr/bin/wget -O protobuf-2.5.0.tar.gz https://github.com/google/protobuf/releases/download/v2.5.0/protobuf-2.5.0.tar.gz && \
                  /bin/rm -rf /usr/src/protobuf-2.5.0.tmp && \
                  mkdir -p /usr/src/protobuf-2.5.0.tmp && \
                  /bin/tar -xvzf protobuf-2.5.0.tar.gz -C /usr/src/protobuf-2.5.0.tmp --strip-components=1 && \
                  cd /usr/src/protobuf-2.5.0.tmp && \
                  /usr/bin/patch -p1 </usr/src/0001-Backport-atomic-operations-with-support-of-arm64-and.patch && \
                  /usr/bin/patch -p1 </usr/src/0001-CVE-2021-22569-Improve-performance-of-parsing-unknow.patch && \
                  curl -o config.guess 'https://git.savannah.gnu.org/gitweb/?p=config.git;a=blob_plain;f=config.guess;hb=HEAD' && \
                  cp config.guess gtest/build-aux/ && \
                  /bin/mv /usr/src/protobuf-2.5.0.tmp /usr/src/protobuf-2.5.0",
      creates => "/usr/src/protobuf-2.5.0",
      require => [File["/usr/src/0001-Backport-atomic-operations-with-support-of-arm64-and.patch"],
                  File["/usr/src/0001-CVE-2021-22569-Improve-performance-of-parsing-unknow.patch"]]
    }

    exec { "install protobuf 2.5.0":
      cwd => "/usr/src/protobuf-2.5.0",
      command => "/usr/src/protobuf-2.5.0/autogen.sh && \
                  /usr/src/protobuf-2.5.0/configure --prefix=/usr/local/protobuf-2.5.0 --disable-shared --with-pic && \
                  /usr/bin/make install",
      creates => "/usr/local/protobuf-2.5.0",
      require => Exec["download protobuf 2.5.0"],
      timeout => 3000
    }
  }
  
  if ($architecture == 'ppc64le') {
    exec { "download protobuf 3.17.3":
      cwd  => "/usr/src",
      command => "/usr/bin/wget -O v3.17.3.tar.gz https://github.com/protocolbuffers/protobuf/archive/refs/tags/v3.17.3.tar.gz && \
                  /bin/rm -rf protobuf-3.17.3.tmp && \
                  mkdir -p protobuf-3.17.3.tmp && \
                  /bin/tar -xvzf v3.17.3.tar.gz -C protobuf-3.17.3.tmp --strip-components=1 && \
                  /bin/mv protobuf-3.17.3.tmp protobuf-3.17.3",
      creates => "/usr/src/protobuf-3.17.3",
    }

    exec { "install protobuf 3.17.3":
      cwd => "/usr/src/protobuf-3.17.3",
      command => "/usr/src/protobuf-3.17.3/autogen.sh && /usr/src/protobuf-3.17.3/configure --prefix=/usr/local/protobuf-3.17.3 --disable-shared --with-pic && /usr/bin/make install",
      creates => "/usr/local/protobuf-3.17.3",
      require => Exec["download protobuf 3.17.3"],
      timeout => 3000
    }

    exec { "download protobuf 3.6.1":
      cwd  => "/usr/src",
      command => "/usr/bin/wget -O v3.6.1.tar.gz https://github.com/protocolbuffers/protobuf/archive/refs/tags/v3.6.1.tar.gz && \
                  /bin/rm -rf protobuf-3.6.1.tmp && \
                  mkdir -p protobuf-3.6.1.tmp && \
                  /bin/tar -xvzf v3.6.1.tar.gz -C protobuf-3.6.1.tmp --strip-components=1 && \
                  /bin/mv protobuf-3.6.1.tmp protobuf-3.6.1",
      creates => "/usr/src/protobuf-3.6.1",
    }

    exec { "install protobuf 3.6.1":
      cwd => "/usr/src/protobuf-3.6.1",
      command => "/usr/src/protobuf-3.6.1/autogen.sh && /usr/src/protobuf-3.6.1/configure --prefix=/usr/local/protobuf-3.6.1 --disable-shared --with-pic && /usr/bin/make install",
      creates => "/usr/local/protobuf-3.6.1",
      require => Exec["download protobuf 3.6.1"],
      timeout => 3000
    }
  }

}
