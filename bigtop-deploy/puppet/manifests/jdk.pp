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

$jdk_preinstalled = hiera("bigtop::jdk_preinstalled", false)

# Major versions of JDK to install side by side, e.g. [8, 17].
# Each component chooses the version to use by BIGTOP_JAVA_MAJOR
# (see bigtop-detect-javahome of bigtop-utils), which is Java 8 by default.
# The first one is declared as Package['jdk'], which other modules depend on.
$jdk_versions = hiera("bigtop::jdk_versions", [8])

class jdk {
  $versions = $jdk_versions ? {
    Array   => $jdk_versions,
    default => [$jdk_versions],
  }

  $versions.each |$index, $v| {
    $version = "${v}" ? {
      /^1\.8/ => '8',
      default => "${v}",
    }

    case $::operatingsystem {
      /Debian/: {
        require apt

        if versioncmp($operatingsystemrelease, "10") < 0 {
          $jdk_pkg_name = "openjdk-${version}-jdk"
        } else {
          # Debian does not provide every JDK versions in a release.
          # Eclipse Temurin repository is set up by bigtop_repo.
          $jdk_pkg_name = "temurin-${version}-jdk"
        }
      }
      /Ubuntu/: {
        include apt

        $jdk_pkg_name = "openjdk-${version}-jdk"
      }
      /(CentOS|Amazon|Fedora|RedHat|Rocky|openEuler)/: {
        require yumrepo

        $jdk_pkg_name = $version ? {
          '8'     => 'java-1.8.0-openjdk-devel',
          default => "java-${version}-openjdk-devel",
        }
      }
      /OpenSuSE/: {
        $jdk_pkg_name = $version ? {
          '8'     => 'java-1_8_0-openjdk-devel',
          default => "java-${version}-openjdk-devel",
        }
      }
      default: {
        fail("Installing JDK is not supported on ${::operatingsystem}")
      }
    }

    $pkg_title = $index ? {
      0       => 'jdk',
      default => "jdk${version}",
    }
    package { $pkg_title:
      name => $jdk_pkg_name,
      ensure => present,
      noop => $jdk_preinstalled,
    }
  }
}
