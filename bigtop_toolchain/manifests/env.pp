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

class bigtop_toolchain::env {
  case "$::operatingsystem $::operatingsystemrelease" {
    default: { $java_version = '1.8.0' }
    }
  $java = "java-${java_version}"
  case $architecture {
    'amd64' : { $arch= "amd64" }
    'ppc64le' : { $arch= "ppc64el" }
    'aarch64' : { $arch = "arm64" }
    'x86_64' : { $arch = "x86_64"}
  }
  case $operatingsystem {
    'Debian': {
      if $::operatingsystemmajrelease =~ /^\d$/ {
        $javahome = "/usr/lib/jvm/${java}-openjdk-$arch"
      } else {
        $javahome = "/usr/lib/jvm/temurin-8-jdk-$arch"
      }
      if $::operatingsystemmajrelease =~ /^1[^1\D]$/ {
        $java11home = "/usr/lib/jvm/temurin-11-jdk-$arch"
      } else {
        $java11home = "/usr/lib/jvm/java-11-openjdk-$arch"
      }
      $java17home = "/usr/lib/jvm/java-17-openjdk-$arch"
    }
    'Ubuntu': {
      $javahome = "/usr/lib/jvm/${java}-openjdk-$arch"
      $java11home = "/usr/lib/jvm/java-11-openjdk-$arch"
      $java17home = "/usr/lib/jvm/java-17-openjdk-$arch"
    }
    'Fedora','Centos','RedHat','Amazon','Rocky','openEuler': {
      $javahome = "/usr/lib/jvm/${java}"
      $java11home = "/usr/lib/jvm/java-11"
      $java17home = "/usr/lib/jvm/java-17"
    }
    'OpenSuSE' : {
      $javahome = "/usr/lib64/jvm/${java}-openjdk-${java_version}"
      $java11home = "/usr/lib64/jvm/java-11-openjdk-11"
      $java17home = "/usr/lib64/jvm/java-17-openjdk-17"
    }
  }

  # RPM based distros provide version specific symlinks such as /usr/lib/jvm/java-17
  # by alternatives. Create equivalents on DEB based distros so that build scripts
  # can refer to JDKs by /usr/lib/jvm/java-${BIGTOP_PREFERRED_JAVA_VERSION} on any distro.
  case $operatingsystem {
    'Debian', 'Ubuntu': {
      file { "/usr/lib/jvm/${java}":
        ensure => 'link',
        target => $javahome,
      }
      file { '/usr/lib/jvm/java-11':
        ensure => 'link',
        target => $java11home,
      }
      file { '/usr/lib/jvm/java-17':
        ensure => 'link',
        target => $java17home,
      }
    }
  }

  file { '/etc/profile.d/bigtop.sh':
    content => template('bigtop_toolchain/jenkins.sh'),
    ensure => present,
    owner  => root,
    group  => root,
    mode   => "644",
  }
}

