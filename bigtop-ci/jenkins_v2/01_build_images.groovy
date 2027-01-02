/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */

def osChoices = ['ubuntu-26.04', 'ubuntu-24.04', 'debian-12', 'rockylinux-9',
                 'fedora-40', 'openeuler-22.03', 'ubuntu-22.04', 'debian-11',
                 'rockylinux-8', 'fedora-38', 'centos-8']

def buildImages(String target) {
    withEnv(["TARGET_OS=${target}", "IMAGE_TAG=${env.IMAGE_PREFIX}-${target}"]) {
        // Both build.sh scripts generate Dockerfiles in place.
        sh 'git checkout-index --all --prefix="build/images/$TARGET_OS/"'
        dir("build/images/${target}") {
            if (params.BUILD_PUPPET != false) {
                stage("${target} / Puppet") {
                    sh '''
                        set -eu
                        ./gradlew --no-daemon --stacktrace "-POS=$TARGET_OS" "-Pprefix=$IMAGE_PREFIX" bigtop-puppet
                        docker image inspect "bigtop/puppet:$IMAGE_TAG" --format '{{.Id}}'
                    '''
                }
            }
            if (params.BUILD_SLAVES != false) {
                stage("${target} / Slaves") {
                    sh '''
                        set -eu
                        docker image inspect "bigtop/puppet:$IMAGE_TAG" >/dev/null || {
                            echo "Missing bigtop/puppet:$IMAGE_TAG. Enable BUILD_PUPPET." >&2
                            exit 1
                        }
                        ./gradlew --no-daemon --stacktrace "-POS=$TARGET_OS" "-Pprefix=$IMAGE_PREFIX" bigtop-slaves
                        docker image inspect "bigtop/slaves:$IMAGE_TAG" --format '{{.Id}}'
                    '''
                }
            }
        }
    }
}

pipeline {
    agent any

    options {
        skipDefaultCheckout()
        disableConcurrentBuilds()
        timestamps()
        timeout(time: 6, unit: 'HOURS')
        buildDiscarder(logRotator(numToKeepStr: '20'))
    }

    parameters {
        string(name: 'BRANCH', defaultValue: 'build-perfomance', trim: true)
        booleanParam(name: 'ALL_IF_NONE', defaultValue: true,
                     description: 'Select one or more OS versions below. If none are selected, build images for all OS versions configured in provisioner/docker.')
        booleanParam(name: 'OS_UBUNTU_26_04', defaultValue: false, description: 'Ubuntu 26.04')
        booleanParam(name: 'OS_UBUNTU_24_04', defaultValue: false, description: 'Ubuntu 24.04')
        booleanParam(name: 'OS_DEBIAN_12', defaultValue: false, description: 'Debian 12')
        booleanParam(name: 'OS_ROCKYLINUX_9', defaultValue: false, description: 'Rocky Linux 9')
        booleanParam(name: 'OS_FEDORA_40', defaultValue: false, description: 'Fedora 40')
        booleanParam(name: 'OS_OPENEULER_22_03', defaultValue: false, description: 'openEuler 22.03')
        booleanParam(name: 'OS_UBUNTU_22_04', defaultValue: false, description: 'Ubuntu 22.04')
        booleanParam(name: 'OS_DEBIAN_11', defaultValue: false, description: 'Debian 11')
        booleanParam(name: 'OS_ROCKYLINUX_8', defaultValue: false, description: 'Rocky Linux 8')
        booleanParam(name: 'OS_FEDORA_38', defaultValue: false, description: 'Fedora 38')
        booleanParam(name: 'OS_CENTOS_8', defaultValue: false, description: 'CentOS 8')
        string(name: 'PREFIX', defaultValue: 'trunk', trim: true,
                description: 'Image prefix without hyphens, e.g. trunk or pr1430')
        booleanParam(name: 'BUILD_PUPPET', defaultValue: true)
        booleanParam(name: 'BUILD_SLAVES', defaultValue: true)
        booleanParam(name: 'USE_CACHE', defaultValue: true)
    }

    environment {
        JAVA_HOME = '/usr/lib/jvm/java-11-openjdk-amd64'
        PATH = "/usr/lib/jvm/java-11-openjdk-amd64/bin:${env.PATH}"
        DOCKER_BUILDKIT = '1'
        BUILDKIT_PROGRESS = 'plain'
    }

    stages {
        stage('Checkout') {
            steps {
                script {
                    def selected = []
                    for (String os in osChoices) {
                        def key = 'OS_' + os.toUpperCase().replace('-', '_').replace('.', '_')
                        if (params[key] == true) {
                            selected << os
                        }
                    }
                    if (!selected && params.ALL_IF_NONE == false) {
                        error 'Select at least one OS version or enable ALL_IF_NONE.'
                    }
                    env.SELECTED_OS = selected ? selected.join(',') : 'ALL'
                    env.IMAGE_PREFIX = params.PREFIX?.trim() ?: 'trunk'
                    env.BIGTOP_DOCKER_NO_CACHE = params.USE_CACHE == false ? 'true' : 'false'
                    if (params.BUILD_PUPPET == false && params.BUILD_SLAVES == false) {
                        error 'Select BUILD_PUPPET or BUILD_SLAVES.'
                    }
                    // Both build.sh scripts split PREFIX-OS-VERSION on hyphens.
                    if (!(env.IMAGE_PREFIX ==~ /[A-Za-z0-9_][A-Za-z0-9_.]{0,99}/)) {
                        error 'Invalid PREFIX. Use e.g. trunk or pr1430 without hyphens.'
                    }
                    currentBuild.displayName = "#${env.BUILD_NUMBER} ${env.IMAGE_PREFIX}-${env.SELECTED_OS}"
                    deleteDir()
                    git branch: (params.BRANCH?.trim() ?: 'build-perfomance'),
                            url: 'https://github.com/BioQwer/bigtop.git'
                }
            }
        }

        stage('Preflight') {
            steps {
                sh '''
                    set -eu
                    git log -1 --oneline
                    echo "Prefix: $IMAGE_PREFIX, --no-cache=$BIGTOP_DOCKER_NO_CACHE"
                    if [ ! -r docker/build-image.sh ] &&
                       grep -qF '../build-image.sh' docker/bigtop-puppet/build.sh docker/bigtop-slaves/build.sh; then
                        echo 'Missing docker/build-image.sh. Check the branch and commit printed above.' >&2
                        exit 1
                    fi
                    java -version
                    docker version
                    df -h .
                    ./gradlew --version
                '''
            }
        }

        stage('Build images') {
            steps {
                script {
                    def targets = env.SELECTED_OS.tokenize(',')
                    if (env.SELECTED_OS == 'ALL') {
                        // Use the Docker provisioner configs from the selected branch.
                        targets = sh(returnStdout: true, script: '''
                            git ls-files 'provisioner/docker/config_*.yaml' |
                                sed -En 's|^provisioner/docker/config_([a-z]+-[0-9.]+)[.]yaml$|\\1|p'
                        ''').readLines()
                        if (!targets) {
                            error 'No OS configs found in provisioner/docker.'
                        }
                    }
                    echo "Building images for: ${targets.join(', ')}"
                    def builds = [:]
                    for (def os in targets) {
                        def target = os
                        builds[target] = { buildImages(target) }
                    }
                    parallel builds
                }
            }
        }
    }

    post {
        always {
            sh 'df -h . && free -h'
        }
    }
}
