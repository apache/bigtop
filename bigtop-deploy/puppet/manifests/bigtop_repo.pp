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

class bigtop_repo {
  $bigtop_repo_default_version = hiera("bigtop::bigtop_repo_default_version")
  $bigtop_repo_gpg_check = hiera("bigtop::bigtop_repo_gpg_check", true)
  $lower_os = downcase($operatingsystem)
  $default_repo = "http://repos.bigtop.apache.org/releases/${bigtop_repo_default_version}/${lower_os}/${operatingsystemmajrelease}/${architecture}"

  case $::operatingsystem {
    /(OracleLinux|Amazon|CentOS|Fedora|RedHat|Rocky|openEuler)/: {
      $baseurls_array = any2array(hiera("bigtop::bigtop_repo_uri", $default_repo))
      each($baseurls_array) |$count, $baseurl| {
        notify { "Baseurl: $baseurl": }

        if ($bigtop_repo_gpg_check) {
          yumrepo { "Bigtop_$count":
            baseurl  => $baseurl,
            descr    => "Bigtop packages",
            enabled  => 1,
            gpgcheck => 1,
            gpgkey   => hiera("bigtop::bigtop_repo_yum_key_url"),
            priority => 10,
            ensure  => present,
          }
        } else {
          yumrepo { "Bigtop_$count":
            baseurl  => $baseurl,
            descr    => "Bigtop packages",
            enabled  => 1,
            gpgcheck => 0,
            priority => 10,
            ensure  => present,
          }
        }
      }
      Yumrepo<||> -> Package<||>

      if versioncmp($operatingsystemmajrelease, '9') == 0 {
        # SHA-1 for package signing was deprecated in RHEL 9.
        # https://www.redhat.com/en/blog/rhel-security-sha-1-package-signatures-distrusted-rhel-9
        exec { 'update_crypto_policies_legacy':
          command => '/usr/bin/update-crypto-policies --set LEGACY'
        }

        Exec['update_crypto_policies_legacy'] -> Yumrepo<||>
      }
    }

    /(Ubuntu|Debian)/: {
      include stdlib
      include apt
      $baseurls_array = any2array(hiera("bigtop::bigtop_repo_uri", $default_repo))
      $uses_apt_keyring = $operatingsystem == 'Ubuntu' and versioncmp($operatingsystemmajrelease, '26.04') >= 0

      if $uses_apt_keyring {
        # APT 3 removed apt-key. Scope trust (or the explicit test override) to Bigtop sources.
        apt::conf { 'disable_keys':
          ensure        => absent,
          notify_update => false,
        }

        if $bigtop_repo_gpg_check {
          apt::keyring { 'bigtop.asc':
            source => hiera('bigtop::bigtop_repo_apt_key_source'),
          }
          Apt::Keyring['bigtop.asc'] -> Apt::Source<||>
          $source_options = { keyring => '/etc/apt/keyrings/bigtop.asc', notify_update => false }
        } else {
          $source_options = { allow_unsigned => true, notify_update => false }
        }

        exec { 'bigtop-apt-update':
          command => '/usr/bin/apt-get update -o APT::Update::Error-Mode=any',
        }
        Apt::Conf['disable_keys'] -> Apt::Source<||> -> Exec['bigtop-apt-update'] -> Package<||>
      } else {
        $source_options = {}
      }

      each($baseurls_array) |$count, $baseurl| {
        notify { "Baseurl: $baseurl": }

        apt::source { "Bigtop_$count":
          location => $baseurl,
          release  => "bigtop",
          repos    => "contrib",
          # BIGTOP-2796. Give Bigtop repo higher priority to solve zookeeper package conflict probem on Ubuntu
          pin      => "900",
          ensure   => present,
          *        => $source_options,
        }
      }

      # BIGTOP-3343. This is a JDK-related stuff, so it should be in jdk.pp ordinarily.
      # But it looks like that this definition must be here to avoid cyclic resource dependencies.
      if ($operatingsystem == 'Debian' and 0 <= versioncmp($operatingsystemrelease, "10")) {
        apt::source { 'adoptium':
          location => 'https://packages.adoptium.net/artifactory/deb/',
        }
      }

      if $bigtop_repo_gpg_check and !$uses_apt_keyring {
        apt::conf { "remove_disable_keys":
          content => "APT::Get::AllowUnauthenticated 1;\nAcquire::AllowInsecureRepositories \"true\";\nAPT::AllowInsecureRepositories \"true\";",
          ensure  => absent
        }
        apt::key { "add_key":
          id => hiera("bigtop::bigtop_repo_apt_key"),
        }

        # BIGTOP-3343. This is a JDK-related stuff, but it's here for the same reason described above.
        if ($operatingsystem == 'Debian' and 0 <= versioncmp($operatingsystemrelease, "10")) {
          apt::key { "add_adoptium_key":
            id => "3B04D753C9050D9A5D343F39843C48A565F8F04B",
            source => "https://packages.adoptium.net/artifactory/api/gpg/key/public",
          }
        }
      } elsif !$uses_apt_keyring {
        apt::conf { "disable_keys":
          content => "APT::Get::AllowUnauthenticated 1;\nAcquire::AllowInsecureRepositories \"true\";\nAPT::AllowInsecureRepositories \"true\";",
          ensure  => present
        }
      }

      # BIGTOP-3580. After the Debian 11 release, `apt-get update` fails on Debian 10
      # if its repository info is obsolete. In such case, the repository info
      # should be updated by the `--allow-releaseinfo-change` option.
      if ($operatingsystem == 'Debian' and 0 <= versioncmp($operatingsystemrelease, "10")) {
        exec { 'bigtop-apt-update':
          command => '/usr/bin/apt-get update --allow-releaseinfo-change'
        }
        Apt::Conf<||> -> Apt::Key<||> -> Exec['bigtop-apt-update'] -> Apt::Source<||> -> Package<||>
      } elsif !$uses_apt_keyring {
        Apt::Conf<||> -> Apt::Key<||> -> Apt::Source<||> -> Package<||>
      }
    }
    default: {
      notify { "WARNING: running on a neither yum nor apt platform -- make sure Bigtop repo is setup": }
    }
  }
}
