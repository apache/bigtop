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


# Installs OpenJDK 17 side by side with OpenJDK 8, which remains the default
# (see bigtop_toolchain::jdk). Builds can switch to JDK 17 by JAVA17_HOME,
# BIGTOP_PREFERRED_JAVA_VERSION=17 (see bigtop_toolchain::env) or alternatives.
class bigtop_toolchain::jdk17 {
  case $::operatingsystem {
    /(Debian|Ubuntu)/: {
      include apt

      package { 'openjdk-17-jdk' :
        ensure => present,
      }
    }
    /(CentOS|Amazon|Fedora|RedHat|Rocky|openEuler)/: {
      package { 'java-17-openjdk-devel' :
        ensure => present
      }
    }
    /OpenSuSE/: {
      package { 'java-17-openjdk-devel' :
        ensure => present
      }
    }
  }
}
