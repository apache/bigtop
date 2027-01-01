// Licensed under the Apache License, Version 2.0

// Read component declarations without executing the checked-out BOM as Groovy.
def componentFormats(String bom) {
    def formats = [:]
    def name = null
    def inComponents = false
    for (String line : bom.readLines()) {
        if (line.trim() == 'components {') {
            inComponents = true
        } else if (inComponents && line.trim() ==~ /'[a-z][a-z0-9-]*' +[{]/) {
            name = line.split("'")[1]
            formats[name] = null
        } else if (name && line.trim() ==~ /packaging *[=] *['"](rpm|deb)['"].*/) {
            formats[name] = line.contains('rpm') ? 'rpm' : 'deb'
        } else if (line == '    }') {
            name = null
        }
    }
    if (!formats) {
        error('No component declarations found in bigtop.bom.')
    }
    return formats
}

// BOM edges point from a prerequisite to the components that require it.
def buildWaves(String bom, List components, List targets, boolean withDeps) {
    if (!targets) {
        error('Select at least one component for CUSTOM.')
    }
    if (!withDeps) {
        return [targets]
    }
    def requires = [:]
    for (String name : components) {
        requires[name] = []
    }
    def section = bom.split(/(?m)^  dependencies *= *\[/)[1].split(/(?m)^  ]/)[0]
    for (String entry : section.split(']')) {
        def pair = entry.replace("'", '').split(/:\s*\[/)
        if (pair.size() == 2) {
            def dependency = pair[0].replace(',', '').trim()
            for (String item : pair[1].tokenize(',')) {
                requires[item.trim()].add(dependency)
            }
        }
    }
    def pending = [] + targets
    for (int i = 0; i < pending.size(); i++) {
        for (String dep : requires[pending[i]]) {
            if (!pending.contains(dep)) {
                pending.add(dep)
            }
        }
    }
    def waves = []
    while (pending) {
        def ready = pending.findAll { name -> !requires[name].any { dep -> pending.contains(dep) } }
        if (!ready) {
            error("Cyclic dependencies: ${pending}")
        }
        waves.add(ready)
        pending = pending - ready
    }
    return waves
}

// Airflow 2.11.0 requires Python < 3.13. Ubuntu 26.04 ships Python 3.14.
def excludedOn(String name, String os) {
    return name == 'airflow' && os == 'ubuntu-26.04'
}

def configureBuild(Map formats) {
    def components = formats.keySet().toList().sort()
    def inputs = [
        choice(name: 'BUILD_PROFILE', choices: ['PLAN', 'HADOOP', 'FULL', 'CUSTOM'],
                description: 'PLAN — план полной сборки без компиляции. HADOOP — Hadoop с зависимостями. FULL — все пакеты для выбранной ОС. CUSTOM — отметьте один или несколько компонентов ниже.'),
        choice(name: 'OS', choices: ['ubuntu-26.04', 'ubuntu-24.04', 'debian-12', 'rockylinux-9', 'fedora-40', 'openeuler-22.03', 'ubuntu-22.04', 'debian-11', 'rockylinux-8', 'fedora-38', 'centos-8'],
                description: 'Нужен готовый образ bigtop/slaves для этой ОС на узле Jenkins.'),
        choice(name: 'PREFIX', choices: ['AUTO', 'trunk', 'pr1430', 'CUSTOM'],
               description: 'AUTO выбирает trunk, а для Rocky Linux 9 при отсутствии trunk использует pr1430.'),
        string(name: 'CUSTOM_PREFIX', defaultValue: '', trim: true,
               description: 'Для PREFIX = CUSTOM укажите префикс образа без дефисов, например pr1450.'),
        string(name: 'GRADLE_ARGS', defaultValue: '-PbuildThreads=2C -Dorg.gradle.jvmargs=-Xmx10g', trim: true,
               description: 'Дополнительные параметры Gradle. Пример: -PbuildThreads=2C -Dorg.gradle.jvmargs="-Xmx10g -Xms1g"'),
    ]
    def values = params
    def flags = [
        BUILD_WITH_DEPS: 'Добавить зависимости из bigtop.bom.',
        USE_HOST_M2: 'Читать зависимости и плагины из /home/ubuntu/.m2/repository на VM. Файлы хоста не меняются.',
        USE_CACHE: 'Сохранять кеши Maven, Gradle и Ivy в Docker-томах между сборками.',
        GENERATE_REPO: 'Сформировать репозиторий APT или YUM. Если выключено, в архив войдут пакеты без индекса.',
    ]
    flags.each { key, description ->
        inputs.add(booleanParam(name: key, defaultValue: true, description: description))
    }

    def selected = []
    for (String name : components) {
        def key = 'COMPONENT_' + name.toUpperCase().replace('-', '_')
        def label = formats[name] ? "${name} (${formats[name]} only)" : name
        if (name == 'airflow') {
            label = 'airflow (кроме Ubuntu 26.04)'
        }
        inputs.add(booleanParam(name: key, defaultValue: false, description: label))
        if (values[key] == true) {
            selected.add(name)
        }
    }
    properties([
        parameters(inputs),
        buildDiscarder(logRotator(numToKeepStr: '20', artifactNumToKeepStr: '5'))
    ])

    def excluded = components.findAll { excludedOn(it, env.DIST_OS) }
    if (excluded && (env.PROFILE in ['FULL', 'PLAN'] || selected.any { it in excluded })) {
        echo "Skipping ${excluded} on ${env.DIST_OS}"
    }
    components = components - excluded
    if (env.PROFILE == 'CUSTOM' && selected && !(selected - excluded)) {
        error("All selected components are disabled on ${env.DIST_OS}: ${selected}")
    }
    selected = selected - excluded
    switch (params.BUILD_PROFILE ?: 'PLAN') {
        case 'PLAN':
        case 'FULL': return components.findAll { !formats[it] || formats[it] == env.PACKAGE_EXT }
        case 'HADOOP': return ['hadoop']
        case 'CUSTOM':
            def unsupported = selected.findAll { formats[it] && formats[it] != env.PACKAGE_EXT }
            if (unsupported) {
                error("Unsupported for ${env.DIST_OS}: ${unsupported}")
            }
            return selected
        default: error('Unknown build profile')
    }
}

// Release the executor while waiting for downstream jobs. Keep the staging
// directory on the same agent for the final APT/YUM index and archive.
def runComponent(String name, String revision, String agentName, String staging) {
    def result = build job: "bigtop-pkg-${name}", wait: true, propagate: false, parameters: [
        string(name: 'REVISION', value: revision),
        string(name: 'BUILD_NODE', value: agentName),
        string(name: 'STAGING', value: staging),
        string(name: 'OS', value: env.DIST_OS),
        string(name: 'PREFIX', value: env.PREFIX_MODE),
        string(name: 'CUSTOM_PREFIX', value: env.PREFIX_MODE == 'CUSTOM' ? env.TAG_PREFIX : ''),
        string(name: 'GRADLE_ARGS', value: env.GRADLE_ARGS ?: ''),
        booleanParam(name: 'USE_CACHE', value: params.USE_CACHE != false),
        booleanParam(name: 'USE_HOST_M2', value: params.USE_HOST_M2 != false)
    ]
    echo "${name} #${result.number}: ${result.result} ${result.absoluteUrl}"
    if (result.result != 'SUCCESS') {
        error("${name} #${result.number}: ${result.result}")
    }
}

def withSource(String label, String revision, Closure work) {
    node(label) {
        try {
            checkoutSource(revision)
            work()
        } finally {
            deleteDir()
        }
    }
}

def checkoutSource(String revision) {
    deleteDir()
    git branch: 'build-perfomance', url: 'https://github.com/BioQwer/bigtop.git'
    if (revision) {
        if (!(revision ==~ /[0-9a-f]{40}/)) {
            error('Invalid Git revision')
        }
        sh "git checkout --detach ${revision}"
    }
}

def packageBuild(String component, String staging, List planTargets = []) {
    def tasks = []
    if (component) {
        tasks.add(component + '-pkg')
    } else {
        if (env.PROFILE == 'PLAN') {
            for (String target : planTargets) {
                tasks.add(target + '-pkg')
            }
        }
        if (params.GENERATE_REPO != false) {
            tasks.add(env.PACKAGE_EXT == 'deb' ? 'apt' : 'yum')
        }
        if (env.PROFILE == 'PLAN') {
            tasks.add('--dry-run')
        }
    }
    withEnv(["GRADLE_TASKS=${tasks.join(' ')}", "STAGE_DIR=${staging}", "PACKAGE_NAME=${component}",
             "GENERATE_REPO=${!component && params.GENERATE_REPO != false}",
             "BUILD_WITH_DEPS=${env.PROFILE == 'PLAN' && params.BUILD_WITH_DEPS != false}"]) {
        sh '''#!/bin/bash
set -euo pipefail
# Parse quoted arguments without evaluating shell expressions.
xargs -r printf '%s\\0' <<< "${GRADLE_ARGS:-}" > .gradle-args
mapfile -d '' -t gradle_args < .gradle-args
prefix=${TAG_PREFIX:-trunk}
[[ $prefix =~ ^[a-zA-Z0-9_][a-zA-Z0-9_.]*$ && $DIST_OS =~ ^[a-z]+-[0-9.]+$ ]]
image="bigtop/slaves:$prefix-$DIST_OS"
if [[ -z ${TAG_PREFIX:-} && $DIST_OS == rockylinux-9 ]] && ! docker image inspect "$image" >/dev/null 2>&1; then
    image="bigtop/slaves:pr1430-$DIST_OS"
fi
if ! image_id=$(docker image inspect --format '{{.Id}}' "$image" 2>/dev/null); then
    echo "Missing $image. Build it in bigtop-build-images or change PREFIX." >&2
    exit 1
fi
mkdir dist
{
    git log -1 --format='Commit %H'
    echo "Image $image $image_id"
    echo "Gradle tasks: ${GRADLE_TASKS:-}"
    echo "Profile=$PROFILE dependencies=$BUILD_WITH_DEPS host_m2=$USE_HOST_M2 cache=$USE_CACHE"
} | tee dist/build-info.txt
df -h .
read -ra tasks <<< "${GRADLE_TASKS:-}"
home=/var/lib/jenkins
opts=()
# Java 17 uses the container locale when compiling Kafka sources.
if [[ $PACKAGE_EXT == deb ]]; then
    opts+=(-e LANG=C.UTF-8 -e LC_ALL=C.UTF-8)
fi
if [[ $USE_CACHE == true ]]; then
    opts+=(-v "bigtop-dist-mvn-$DIST_OS-$PROFILE:$home/.m2/repository" -v "bigtop-dist-ivy-$DIST_OS-$PROFILE:$home/.ivy2" -v "bigtop-dist-gradle-$DIST_OS-$PROFILE:$home/.gradle")
fi
if [[ $USE_HOST_M2 == true ]]; then
    opts+=(--mount type=bind,source=/home/ubuntu/.m2/repository,target=/host-maven,readonly)
fi
cid=$(docker run --rm -d --pull=never "${opts[@]}" "$image_id" sleep infinity)
trap 'docker rm -f "$cid" >/dev/null 2>&1 || true' EXIT
docker exec "$cid" mkdir -p /bigtop/output /bigtop/build "$home/.m2/repository" "$home/.ivy2" "$home/.gradle"
git archive HEAD | docker cp - "$cid:/bigtop"
if [[ -z ${PACKAGE_NAME:-} && $PROFILE != PLAN ]]; then
    docker cp "$STAGE_DIR/." "$cid:/bigtop/output"
fi
docker exec "$cid" bash -ec '
    cd /var/lib/jenkins
    if [ ! -d .gradle/wrapper ] && [ -d /root/.gradle/wrapper ]; then
        cp -a /root/.gradle/wrapper /root/.gradle/caches .gradle/
        chown -R jenkins:jenkins .gradle
    fi
    chown jenkins:jenkins .gradle .ivy2 .m2 .m2/repository
    chown -R jenkins:jenkins /bigtop
'
run=(docker exec -i --user jenkins --workdir /bigtop -e HOME="$home" "$cid")
if [[ $USE_HOST_M2 == true ]]; then
    "${run[@]}" test -r /host-maven/org/apache
    "${run[@]}" sh -c 'cat > "$HOME/.m2/settings.xml"' <<'XML'
<settings>
  <profiles><profile><id>host-cache</id>
    <repositories><repository><id>host-maven</id><url>file:///host-maven</url></repository></repositories>
    <pluginRepositories><pluginRepository><id>host-plugins</id><url>file:///host-maven</url></pluginRepository></pluginRepositories>
  </profile></profiles>
  <activeProfiles><activeProfile>host-cache</activeProfile></activeProfiles>
</settings>
XML
    echo 'Host Maven repository mounted read-only'
fi
if (( ${#tasks[@]} )); then
    "${run[@]}" bash bigtop-ci/entrypoint.sh --no-daemon --console=plain --stacktrace "${gradle_args[@]}" "-Dbuildwithdeps=$BUILD_WITH_DEPS" "${tasks[@]}" | tee gradle.log
fi
if [[ $PROFILE == PLAN ]]; then
    grep -E '^:[a-z0-9-]+-(deb|rpm) SKIPPED' gradle.log > dist/plan.txt
    cat dist/plan.txt
    exit 0
fi
root=/bigtop/output
if [[ -n ${PACKAGE_NAME:-} && -n ${STAGE_DIR:-} ]]; then
    docker cp "$cid:$root/$PACKAGE_NAME" "$STAGE_DIR/"
fi
if [[ $GENERATE_REPO == true ]]; then
    if [[ $PACKAGE_EXT == deb ]]; then
        root=$root/apt
        index=dists/bigtop/Release
    else
        index=repodata/repomd.xml
    fi
    "${run[@]}" test -s "$root/$index"
fi
"${run[@]}" find "$root" -type f -name "*.$PACKAGE_EXT" -printf '%P\n' | sort > dist/packages.txt
test -s dist/packages.txt
wc -l dist/packages.txt
archive="bigtop-$DIST_OS-$PROFILE-$(git rev-parse --short HEAD)-$BUILD_NUMBER.tar"
"${run[@]}" tar -C "$root" -cf - . > "dist/$archive"
(cd dist && sha256sum "$archive" > SHA256SUMS)
'''
    }
    archiveArtifacts artifacts: 'dist/*', allowEmptyArchive: false
}

def distribution() {
    def revision, agentName, waves
    def staging = ''
    try {
        stage('Source') {
            withSource('', '') {
                def bom = readFile('bigtop.bom')
                def formats = componentFormats(bom)
                def targets = configureBuild(formats)
                if (env.PROFILE == 'PLAN') {
                    packageBuild('', '', targets)
                    return
                }
                waves = buildWaves(bom, formats.keySet().toList(), targets, params.BUILD_WITH_DEPS != false)
                revision = sh(script: 'git rev-parse HEAD', returnStdout: true).trim()
                agentName = env.NODE_NAME
                staging = sh(script: 'mktemp -d /tmp/bigtop-dist.XXXXXXXXXXXX', returnStdout: true).trim()
            }
        }
        if (!staging) {
            return
        }
        for (int i = 0; i < waves.size(); i++) {
            stage("Components ${i + 1}") {
                def jobs = [:]
                for (String item : waves[i]) {
                    def name = item
                    jobs[name] = { runComponent(name, revision, agentName, staging) }
                }
                parallel jobs
            }
        }
        stage('Distribution') {
            withSource(agentName, revision) {
                packageBuild('', staging)
            }
        }
    } finally {
        if (staging) {
            node(agentName) {
                dir(staging) { deleteDir() }
            }
        }
    }
}

timestamps {
    timeout(time: 24, unit: 'HOURS') {
        env.DIST_OS = params.OS ?: 'ubuntu-26.04'
        def mode = params.PREFIX?.trim() ?: 'AUTO'
        def prefix = mode == 'CUSTOM' ? params.CUSTOM_PREFIX?.trim() : mode
        if (!prefix || !(prefix ==~ /[A-Za-z0-9_][A-Za-z0-9_.]{0,99}/)) {
            error('Specify a valid image prefix. For CUSTOM, fill in CUSTOM_PREFIX without hyphens.')
        }
        // Older jobs passed the literal tag in PREFIX.
        env.PREFIX_MODE = mode in ['AUTO', 'trunk', 'pr1430'] ? mode : 'CUSTOM'
        env.TAG_PREFIX = mode == 'AUTO' ? '' : prefix
        env.GRADLE_ARGS = params.GRADLE_ARGS == null ? '-PbuildThreads=4' : params.GRADLE_ARGS.trim()
        env.PACKAGE_EXT = env.DIST_OS.startsWith('ubuntu-') || env.DIST_OS.startsWith('debian-') ? 'deb' : 'rpm'
        env.USE_CACHE = (params.USE_CACHE != false).toString()
        env.USE_HOST_M2 = (params.USE_HOST_M2 != false).toString()
        def worker = env.JOB_BASE_NAME.startsWith('bigtop-pkg-')
        env.PROFILE = worker ? env.JOB_BASE_NAME.substring('bigtop-pkg-'.length()) : (params.BUILD_PROFILE ?: 'PLAN')
        currentBuild.displayName = "#${env.BUILD_NUMBER} ${env.PROFILE} ${env.DIST_OS}"
        if (worker) {
            if (excludedOn(env.PROFILE, env.DIST_OS)) {
                error("${env.PROFILE} is disabled on ${env.DIST_OS}")
            }
            stage('Package') {
                withSource(params.BUILD_NODE ?: '', params.REVISION ?: '') {
                    def formats = componentFormats(readFile('bigtop.bom'))
                    if (!formats.containsKey(env.PROFILE)) {
                        error('Unknown component job')
                    }
                    if (formats[env.PROFILE] && formats[env.PROFILE] != env.PACKAGE_EXT) {
                        error("${env.PROFILE} requires ${formats[env.PROFILE]} packaging")
                    }
                    if (params.STAGING && !(params.STAGING ==~ /\/tmp\/bigtop-dist[.][a-zA-Z0-9]{12}/)) {
                        error('Invalid staging directory')
                    }
                    packageBuild(env.PROFILE, params.STAGING ?: '')
                }
            }
        } else {
            distribution()
        }
    }
}
