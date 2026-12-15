    Licensed to the Apache Software Foundation (ASF) under one or more
    contributor license agreements. See the NOTICE file distributed with
    this work for additional information regarding copyright ownership.
    The ASF licenses this file to You under the Apache License, Version 2.0
    (the "License"); you may not use this file except in compliance with
    the License. You may obtain a copy of the License at

    http://www.apache.org/licenses/LICENSE-2.0

    Unless required by applicable law or agreed to in writing, software
    distributed under the License is distributed on an "AS IS" BASIS,
    WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
    See the License for the specific language governing permissions and
    limitations under the License.

------------------------------------------------------------------------------------------------------------------------------------------------------

# BigTop Docker provisioner

## Ubuntu 26.04

`config_ubuntu-26.04.yaml` uses the APT repository built in the checkout at
`output/apt` and the `bigtop/puppet:trunk-ubuntu-26.04` image. Build that image
from this checkout with `./gradlew -POS=ubuntu-26.04 bigtop-puppet`, and generate
the repository with `./gradlew apt` in the Ubuntu 26.04 build environment after
building the packages. For a signed repository, set `repo_apt_key_source` in the YAML to
the armored public key's HTTPS URL or its absolute path inside the container. For
example, a key exported to `output/apt/repo-key.asc` can be referenced as
`/bigtop-home/output/apt/repo-key.asc`. The default is the Apache Bigtop APT key.

For an unsigned local development build, run the following from this directory.
The signature override applies to the Bigtop source for this cluster.

```bash
./docker-hadoop.sh --docker-compose-plugin -C config_ubuntu-26.04.yaml \
  --repo file:///bigtop-home/output/apt --disable-gpg-check --create 3 --smoke-tests
```

Airflow 2.11.0 requires a Python version older than Ubuntu 26.04's Python 3.14.
When building the packages for 26.04, use `./gradlew pkgs -x airflow-pkg` in
the Ubuntu 26.04 build image.

To check smoke-test exit-status propagation without Docker, run
`python3 provisioner/docker/tests/test_smoke_test_status.py` from the checkout
root. This uses test doubles for Docker, Gradle and HDFS setup; native smoke
tests still require a provisioned cluster.

## Overview

The Docker Compose definition and wrapper script that creates Bigtop virtual Hadoop cluster on top of Docker containers for you, by pulling from existing publishing bigtop repositories.
This cluster can be used:

- to test bigtop smoke tests
- to test bigtop puppet recipes
- to run integration test with your application

This has been verified on Docker Engine 1.9.1, with api version 1.15, and Docker Compose 1.5.2 on Amazon Linux 2015.09 release.

## Prerequisites

### OS X and Windows

* Install [Docker Toolbox](https://www.docker.com/docker-toolbox)
* Install Ruby

### Linux

* Install [Docker](https://docs.docker.com/installation/)

* Install [Docker Compose](https://docs.docker.com/compose/install/)

* Install Ruby

* Start the Docker daemon

```
service docker start
```

## USAGE

1) Create a Bigtop Hadoop cluster by given # of node.

```
./docker-hadoop.sh --create 3
```

2) Destroy the cluster.

```
./docker-hadoop.sh --destroy
```

3) Get into the first container (the master)

```
./docker-hadoop.sh --exec 1 bash
```

4) Execute a command on the second container

```
./docker-hadoop.sh --exec 2 hadoop fs -ls /
```

5) Update your cluster after doing configuration changes on ./config. (re-run puppet apply)

```
./docker-hadoop.sh --provision
```

6) Run Bigtop smoke tests

```
./docker-hadoop.sh --smoke-tests
```

7) Chain your operations with-in one command.

```
./docker-hadoop.sh --create 5 --smoke-tests --destroy
```

Commands will be executed by following order:

```
create 5 node cluster => run smoke tests => destroy the cluster
```

8) See helper message:

```
./docker-hadoop.sh -h
usage: docker-hadoop.sh [-C file ] args
       -C file                                   Use alternate file for config.yaml
  commands:
       -c NUM_INSTANCES, --create NUM_INSTANCES  Create a Docker based Bigtop Hadoop cluster
       -d, --destroy                             Destroy the cluster
       -e, --exec INSTANCE_NO|INSTANCE_NAME      Execute command on a specific instance. Instance can be specified by name or number.
                                                 For example: docker-hadoop.sh --exec 1 bash
                                                              docker-hadoop.sh --exec docker_bigtop_1 bash
       -E, --env-check                           Check whether required tools has been installed
       -l, --list                                List out container status for the cluster
       -p, --provision                           Deploy configuration changes
       -s, --smoke-tests                         Run Bigtop smoke tests
       -h, --help
```

## Configurations

* There are several parameters can be configured in config.yaml:

1) Modify memory limit for Docker containers, not lower 8gb 

```
docker:
        memory_limit: "10g"

```

smoke tests consumption example
```bash
CONTAINER ID   NAME                              CPU %     MEM USAGE / LIMIT     MEM %     NET I/O           BLOCK I/O         PIDS
fb9147e5e49c   20261211_163825_r15873-bigtop-1   151.57%   6.215GiB / 60GiB      10.36%    650MB / 1.31GB    29.5MB / 4.19GB   1113
52a241a23768   20261211_163825_r15873-bigtop-3   0.19%     1.433GiB / 60GiB      2.39%     1.73GB / 411MB    12.5MB / 3.14GB   238
8f9a4a01c687   20261211_163825_r15873-bigtop-2   0.19%     1.843GiB / 60GiB      3.07%     1.73GB / 945MB    7.97MB / 3.12GB   250
```

2) Enable local repository

If you've built packages using local cloned bigtop and produced the apt/yum repo, set the following to true to deploy those packages:

```
enable_local_repo = true
```

## Configure Apache Hadoop ecosystem components
* Choose the ecosystem you want to be deployed by modifying components in config.yaml

```
components: "hadoop, hbase, yarn,..."
```

By default, Apache Hadoop and YARN will be installed.

## Experimental

With recent OS versions, like Debian 11  Fedora 35, the cgroupsv2 settings are enabled by default. Running Docker compose seems to require different settings. For example, mounting /sys/fs/cgroup:ro to the containers breaks systemd and dbus when they are installed and started (in the container). The `docker-hadoop.sh` script offers an option, `-F`, to load a different configuration file for Docker compose (by default, `docker-compose.yml` is picked up). The configuration file to load is `docker-compose-cgroupsv2.yml`. More info in BIGTOP-3614, BIGTOP-3665.

