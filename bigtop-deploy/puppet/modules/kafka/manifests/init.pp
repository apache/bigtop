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
      $node_id = undef,
      $log_dirs = undef,
      $bind_addr = undef,
      $port = "9092",
      # Kafka runs in KRaft mode. The node running on $controller_host works
      # as both broker and controller. Other nodes work as brokers only.
      $controller_host = "localhost",
      $controller_port = "9093",
      # Cluster ID used to format the storage directories.
      # It must be the same on all nodes of the cluster.
      $cluster_id = "AHAJTPAkRT2bDfM33IRZlA",
      $internal_topics_replication_factor = "1",
      # Major version of Java to run Kafka. Kafka 4.x requires Java 17 or later.
      # The JDK must be installed by listing it in bigtop::jdk_versions.
      $java_version = 17,
    ) {

    $is_controller = ($controller_host == "localhost" or $controller_host == $::fqdn)
    $process_roles = $is_controller ? {
      true    => "broker,controller",
      default => "broker",
    }
    # node.id must be unique in the cluster. Use a value derived from FQDN for brokers
    # if not given explicitly since KRaft mode does not support automatic generation.
    if ($node_id != undef) {
      $node_id_real = $node_id
    } elsif ($is_controller) {
      $node_id_real = 1
    } else {
      $node_id_real = 1000 + fqdn_rand(1000000, 'kafka')
    }
    $advertised_host = $bind_addr ? {
      undef   => $::fqdn,
      default => $bind_addr,
    }
    $log_dirs_real = $log_dirs ? {
      undef   => "/var/lib/kafka/data",
      default => $log_dirs,
    }
    # Every log directory must contain meta.properties. Checking all of them
    # makes it possible to format directories added to log_dirs later.
    $meta_properties_check = $log_dirs_real.split(',').map |$dir| {
      "/usr/bin/test -f ${strip($dir)}/meta.properties"
    }.join(' && ')
    $format_opts = $is_controller ? {
      true    => "--standalone",
      default => "",
    }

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

    # Storage directories must be formatted before starting Kafka in KRaft mode.
    # --ignore-formatted skips directories already formatted, so that only
    # newly added ones are formatted.
    exec { 'kafka-storage-format':
      command => "/bin/bash -c '. /usr/lib/bigtop-utils/bigtop-detect-javahome --java-version=${java_version} && /usr/lib/kafka/bin/kafka-storage.sh format --ignore-formatted --cluster-id ${cluster_id} --config /etc/kafka/conf/server.properties ${format_opts}'",
      user    => 'kafka',
      cwd     => '/tmp',
      unless  => "/bin/sh -c '${meta_properties_check}'",
      require => File['/etc/kafka/conf/server.properties'],
      before  => Service['kafka-server'],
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
