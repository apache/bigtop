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

# Sets BIGTOP_JAVA_MAJOR in a defaults file so that the init script or wrapper
# script sourcing it uses the given major version of Java detected by
# /usr/lib/bigtop-utils/bigtop-detect-javahome. The JDK of the version must be
# installed by listing it in bigtop::jdk_versions.
#
#   bigtop_utils::java_version { 'kafka-server':
#     version => 17,
#   }
#
# Do not use this for a defaults file whose whole content is managed by a file resource.
define bigtop_utils::java_version (
  $version,
  $defaults_file = "/etc/default/${title}",
) {
  exec { "create ${defaults_file}":
    command => "touch ${defaults_file}",
    path    => ['/usr/bin', '/bin'],
    creates => $defaults_file,
  }

  file_line { "BIGTOP_JAVA_MAJOR in ${defaults_file}":
    path    => $defaults_file,
    line    => "export BIGTOP_JAVA_MAJOR=${version}",
    match   => '^\s*(export\s+)?BIGTOP_JAVA_MAJOR=',
    require => Exec["create ${defaults_file}"],
  }
}
