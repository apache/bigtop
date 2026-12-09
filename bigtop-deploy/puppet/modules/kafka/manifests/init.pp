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

class kafka {

  class deploy ($roles) {
    if ('kafka-server' in $roles) {
      include kafka::server
    }
  }

  class server(
      $broker_id = undef,
      $log_dirs = undef,
      $bind_addr = undef,
      $port = "9092",
      $zookeeper_connection_string = "localhost:2181",
      # Major version of Java to run Kafka, e.g. 17. Java 8 is used if undef.
      # The JDK must be installed by listing it in bigtop::jdk_versions.
      $java_version = undef,
    ) {

    package { 'kafka':
      ensure => latest,
    }

    package { 'kafka-server':
      ensure => latest,
    }

    file { '/etc/kafka/conf/server.properties':
      content => template('kafka/server.properties'),
      require => [ Package['kafka'], Package['kafka-server'] ],
      owner   => 'kafka',
      group   => 'kafka',
    }

    if ($java_version != undef) {
      # for the init script of kafka-server
      bigtop_utils::java_version { 'kafka-server':
        version => $java_version,
        require => Package['kafka-server'],
        notify  => Service['kafka-server'],
      }
      # for the wrapper scripts under /usr/bin
      bigtop_utils::java_version { 'kafka':
        version => $java_version,
        require => Package['kafka'],
      }
    }

    service { 'kafka-server':
      ensure     => running,
      subscribe  => [
          Package['kafka'],
          Package['kafka-server'],
          File['/etc/kafka/conf/server.properties'],
       ],
      hasrestart => true,
      hasstatus  => true,
    }
  }
}
