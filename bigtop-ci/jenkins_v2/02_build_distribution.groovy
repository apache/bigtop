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
        string(name: 'REPOSITORY', defaultValue: 'https://github.com/BioQwer/bigtop.git', trim: true,
               description: 'Git-репозиторий исходников Bigtop.'),
        string(name: 'BRANCH', defaultValue: 'build-perfomance', trim: true,
               description: 'Ветка исходников. Все компоненты собираются из одного Git SHA.'),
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
        USE_HOST_M2: 'Использовать repository, settings.xml и settings-security.xml из /home/ubuntu/.m2 на VM. Файлы хоста не меняются.',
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
        buildDiscarder(logRotator(numToKeepStr: '20', artifactNumToKeepStr: '5')),
        // Updating the dynamic parameters must retain the Declarative restart checkpoints.
        [$class: 'PreserveStashesJobProperty', buildCount: 5]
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

// Parallel branches share one agent but use separate source trees and containers.
def withSource(String directory, String revision, Closure work) {
    dir(directory) {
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
    git branch: env.SOURCE_BRANCH, url: env.SOURCE_REPOSITORY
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
    withEnv(["GRADLE_TASKS=${tasks.join(' ')}", "STAGE_DIR=${staging ? staging + '/packages' : ''}", "PACKAGE_NAME=${component}",
             "ARTIFACT_DIR=${component ? 'dist/components/' + component : 'dist'}",
             "GENERATE_REPO=${!component && params.GENERATE_REPO != false}",
             "BUILD_WITH_DEPS=${env.PROFILE == 'PLAN' && params.BUILD_WITH_DEPS != false}"]) {
        sh '''#!/bin/bash
set -euo pipefail
# Parse quoted arguments without evaluating shell expressions.
xargs -r printf '%s\\0' <<< "${GRADLE_ARGS:-}" > .gradle-args
mapfile -d '' -t gradle_args < .gradle-args
image=$BUILD_IMAGE_TAG
image_id=$BUILD_IMAGE_ID
docker image inspect "$image_id" >/dev/null
mkdir -p "$ARTIFACT_DIR"
{
    git log -1 --format='Commit %H'
    echo "Image $image $image_id"
    echo "Gradle tasks: ${GRADLE_TASKS:-}"
    echo "Profile=$PROFILE dependencies=$BUILD_WITH_DEPS host_m2=$USE_HOST_M2 cache=$USE_CACHE"
} | tee "$ARTIFACT_DIR/build-info.txt"
df -h .
read -ra tasks <<< "${GRADLE_TASKS:-}"
build_home=/var/lib/jenkins
opts=()
# Share installed Maven artifacts across components, even without persistent caches.
if [[ $USE_CACHE == true ]]; then
    maven_volume="bigtop-dist-mvn-$DIST_OS"
elif [[ -n ${RUN_MAVEN_VOLUME:-} ]]; then
    maven_volume=$RUN_MAVEN_VOLUME
else
    maven_volume=''
fi
if [[ -n $maven_volume ]]; then
    opts+=(-v "$maven_volume:$build_home/.m2/repository")
else
    # Anonymous volumes are removed with this standalone container.
    opts+=(-v "$build_home/.m2/repository")
fi
# Java 17 uses the container locale when compiling Kafka sources.
if [[ $PACKAGE_EXT == deb ]]; then
    opts+=(-e LANG=C.UTF-8 -e LC_ALL=C.UTF-8)
fi
if [[ $USE_CACHE == true ]]; then
    cache_profile=${PACKAGE_NAME:-$PROFILE}
    opts+=(-v "bigtop-dist-ivy-$DIST_OS-$cache_profile:$build_home/.ivy2" -v "bigtop-dist-gradle-$DIST_OS-$cache_profile:$build_home/.gradle")
fi
if [[ $USE_HOST_M2 == true ]]; then
    opts+=(--mount type=bind,source=/home/ubuntu/.m2,target=/host-m2,readonly)
fi
cid=$(docker run --rm -d --pull=never "${opts[@]}" "$image_id" sleep infinity)
trap 'docker rm -f "$cid" >/dev/null 2>&1 || true' EXIT
docker exec "$cid" mkdir -p /bigtop/output /bigtop/build "$build_home/.m2/repository" "$build_home/.ivy2" "$build_home/.gradle"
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
run=(docker exec -i --user jenkins --workdir /bigtop -e HOME="$build_home" "$cid")
if [[ $USE_HOST_M2 == true ]]; then
    docker exec -i "$cid" python3 - <<'PY'
from pathlib import Path
import os
import pwd
import shutil
import xml.etree.ElementTree as ET

source = Path('/host-m2')
destination = Path('/var/lib/jenkins/.m2')
if not (source / 'repository').is_dir():
    raise SystemExit('Missing /home/ubuntu/.m2/repository on the Jenkins agent')
settings = source / 'settings.xml'
root = ET.parse(str(settings)).getroot() if settings.is_file() else ET.Element('settings')
namespace = root.tag.split('}')[0][1:] if root.tag.startswith('{') else ''
if namespace:
    ET.register_namespace('', namespace)
def tag(name):
    return '{' + namespace + '}' + name if namespace else name
def child(parent, name):
    element = parent.find(tag(name))
    return element if element is not None else ET.SubElement(parent, tag(name))

# Keep mirrors, servers, profiles and credentials; only the writable local path changes.
child(root, 'localRepository').text = str(destination / 'repository')
profiles = child(root, 'profiles')
profile_id = 'bigtop-host-cache'
for profile in list(profiles):
    if profile.findtext(tag('id')) == profile_id:
        profiles.remove(profile)
profile = ET.SubElement(profiles, tag('profile'))
child(profile, 'id').text = profile_id
for container, entry, repo_id in [('repositories', 'repository', 'host-maven'),
                                  ('pluginRepositories', 'pluginRepository', 'host-plugins')]:
    repository = ET.SubElement(child(profile, container), tag(entry))
    child(repository, 'id').text = repo_id
    child(repository, 'url').text = 'file:///host-m2/repository'
active = child(root, 'activeProfiles')
if not any(item.text == profile_id for item in active):
    ET.SubElement(active, tag('activeProfile')).text = profile_id
destination.mkdir(parents=True, exist_ok=True)
ET.ElementTree(root).write(str(destination / 'settings.xml'), encoding='utf-8', xml_declaration=True)
security = source / 'settings-security.xml'
if security.is_file():
    shutil.copyfile(str(security), str(destination / security.name))
account = pwd.getpwnam('jenkins')
for name in ['settings.xml', 'settings-security.xml']:
    path = destination / name
    if path.is_file():
        os.chown(str(path), account.pw_uid, account.pw_gid)
        os.chmod(str(path), 0o600)
PY
    echo 'Host Maven settings imported; host files mounted read-only'
fi
if (( ${#tasks[@]} )); then
    "${run[@]}" bash bigtop-ci/entrypoint.sh --no-daemon --console=plain --stacktrace "${gradle_args[@]}" "-Dbuildwithdeps=$BUILD_WITH_DEPS" "${tasks[@]}" | tee gradle.log
fi
if [[ $PROFILE == PLAN ]]; then
    grep -E '^:[a-z0-9-]+-(deb|rpm) SKIPPED' gradle.log > "$ARTIFACT_DIR/plan.txt"
    cat "$ARTIFACT_DIR/plan.txt"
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
"${run[@]}" find "$root" -type f -name "*.$PACKAGE_EXT" -printf '%P\n' | sort > "$ARTIFACT_DIR/packages.txt"
test -s "$ARTIFACT_DIR/packages.txt"
wc -l "$ARTIFACT_DIR/packages.txt"
archive="bigtop-$DIST_OS-${PACKAGE_NAME:-$PROFILE}-$(git rev-parse --short HEAD)-$BUILD_NUMBER.tar"
"${run[@]}" tar -C "$root" -cf - . > "$ARTIFACT_DIR/$archive"
(cd "$ARTIFACT_DIR" && sha256sum "$archive" > SHA256SUMS)
'''
    }
    archiveArtifacts artifacts: component ? "dist/components/${component}/*" : 'dist/*', allowEmptyArchive: false
}

def initializeBuild() {
    env.SOURCE_REPOSITORY = params.REPOSITORY?.trim() ?: 'https://github.com/BioQwer/bigtop.git'
    env.SOURCE_BRANCH = params.BRANCH?.trim() ?: 'build-perfomance'
    env.DIST_OS = params.OS ?: 'ubuntu-26.04'
    def mode = params.PREFIX?.trim() ?: 'AUTO'
    def prefix = mode == 'CUSTOM' ? params.CUSTOM_PREFIX?.trim() : mode
    if (!prefix || !(prefix ==~ /[A-Za-z0-9_][A-Za-z0-9_.]{0,99}/)) {
        error('Specify a valid image prefix. For CUSTOM, fill in CUSTOM_PREFIX without hyphens.')
    }
    env.TAG_PREFIX = mode == 'AUTO' ? '' : prefix
    env.GRADLE_ARGS = params.GRADLE_ARGS == null ? '-PbuildThreads=4' : params.GRADLE_ARGS.trim()
    env.PACKAGE_EXT = env.DIST_OS.startsWith('ubuntu-') || env.DIST_OS.startsWith('debian-') ? 'deb' : 'rpm'
    env.USE_CACHE = (params.USE_CACHE != false).toString()
    env.USE_HOST_M2 = (params.USE_HOST_M2 != false).toString()
    env.PROFILE = params.BUILD_PROFILE ?: 'PLAN'
}

def resolveImage() {
    def image = sh(returnStdout: true, script: '''#!/bin/bash
set -euo pipefail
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
echo "$image"
echo "$image_id"
''').trim().readLines()
    env.BUILD_IMAGE_TAG = image[0]
    env.BUILD_IMAGE_ID = image[1]
}

def preparePlan() {
    initializeBuild()
    def originalPlan = null
    if (currentBuild.getBuildCauses('org.jenkinsci.plugins.pipeline.modeldefinition.causes.RestartDeclarativePipelineCause')) {
        try {
            originalPlan = loadPlan()
        } catch (Exception problem) {
            // A Source failure before its first stash still needs to be retryable.
            if (!problem.message?.contains("No such saved stash")) {
                throw problem
            }
        }
    }
    withSource('source', originalPlan ? originalPlan.revision : '') {
        def bom = readFile('bigtop.bom')
        def formats = componentFormats(bom)
        def targets = configureBuild(formats)
        def waves = env.PROFILE == 'PLAN' ? [] :
                buildWaves(bom, formats.keySet().toList(), targets, params.BUILD_WITH_DEPS != false)
        if (waves.size() > 6) {
            error('The BOM requires more than 6 waves. Add corresponding Declarative Components stages first.')
        }
        if (!originalPlan) {
            resolveImage()
        }
        def settings = [:]
        for (String key : ['SOURCE_REPOSITORY', 'SOURCE_BRANCH', 'DIST_OS', 'TAG_PREFIX', 'GRADLE_ARGS',
                           'PACKAGE_EXT', 'USE_CACHE', 'USE_HOST_M2', 'PROFILE', 'BUILD_IMAGE_TAG', 'BUILD_IMAGE_ID']) {
            settings[key] = env.getProperty(key)
        }
        def plan = [version: 1, revision: sh(script: 'git rev-parse HEAD', returnStdout: true).trim(),
                    settings: settings, waves: waves]
        dir('.bigtop-plan') {
            // A small escaped text format avoids extra plugins and sandbox approvals for JSON parsers.
            def records = ["version\t1", "revision\t${plan.revision}"]
            for (def entry : settings) {
                def value = entry.value.replace('%', '%25').replace('\r', '%0D')
                        .replace('\n', '%0A').replace('\t', '%09')
                records.add("env.${entry.key}\t${value}")
            }
            for (def wave : waves) {
                records.add("wave\t${wave.join(',')}")
            }
            writeFile file: 'plan.txt', text: records.join('\n'), encoding: 'UTF-8'
            stash name: 'build-plan', includes: 'plan.txt'
        }
        currentBuild.displayName = "#${env.BUILD_NUMBER} ${env.PROFILE} ${env.DIST_OS}"
        echo "Build waves: ${waves}"
        if (env.PROFILE == 'PLAN') {
            packageBuild('', '', targets)
        }
    }
}

// Every restartable stage restores its inputs; Source may have been skipped.
def loadPlan() {
    def plan = [settings: [:], waves: []]
    dir('.bigtop-plan') {
        deleteDir()
        unstash 'build-plan'
        for (String line : readFile(file: 'plan.txt', encoding: 'UTF-8').readLines()) {
            def record = line.split('\t', 2)
            if (record.size() != 2) {
                error('Invalid build-plan record')
            }
            def value = record[1].replace('%09', '\t').replace('%0A', '\n')
                    .replace('%0D', '\r').replace('%25', '%')
            switch (record[0]) {
                case 'version': plan.version = value.toInteger(); break
                case 'revision': plan.revision = value; break
                case 'wave': plan.waves.add(value.tokenize(',')); break
                default:
                    if (!record[0].startsWith('env.')) {
                        error('Unknown build-plan record')
                    }
                    plan.settings[record[0].substring(4)] = value
            }
        }
    }
    if (plan.version != 1) {
        error('Unsupported build-plan version')
    }
    for (def entry : plan.settings) {
        env.setProperty(entry.key.toString(), entry.value.toString())
    }
    currentBuild.displayName = "#${env.BUILD_NUMBER} ${env.PROFILE} ${env.DIST_OS}"
    return plan
}

def prepareRuntime() {
    if (!env.RUN_STAGING) {
        env.RUN_STAGING = sh(script: 'mktemp -d /tmp/bigtop-dist.XXXXXXXXXXXX', returnStdout: true).trim()
        env.RUN_MAVEN_VOLUME = env.USE_CACHE == 'true' ? "bigtop-dist-mvn-${env.DIST_OS}" :
                "bigtop-dist-mvn-${env.RUN_STAGING.tokenize('.').last()}"
        env.RUN_CHECKPOINT = '0'
        sh 'mkdir -p "$RUN_STAGING/packages"'
    }
}

// Download caches can be rebuilt. Preserve only installed artifacts needed by later waves.
def checkpointMaven() {
    sh '''#!/bin/bash
set -euo pipefail
docker run --rm -i --pull=never -v "$RUN_MAVEN_VOLUME:/repository:ro" "$BUILD_IMAGE_ID" python3 - > maven-installed.tar <<'PY'
from pathlib import Path
import sys
import tarfile
import xml.etree.ElementTree as ET

repository = Path('/repository')
installed = set()
for marker in repository.rglob('_remote.repositories'):
    if any(line.rstrip().endswith('>=') for line in marker.read_text(errors='replace').splitlines()
           if not line.startswith('#')):
        installed.add(marker.parent)
metadata = list(repository.rglob('maven-metadata-local.xml'))
for path in metadata:
    root = ET.parse(str(path)).getroot()
    if root.findtext('version'):
        installed.add(path.parent)
    for version in root.findall('versioning/versions/version'):
        directory = path.parent / version.text
        if directory.is_dir():
            installed.add(directory)
with tarfile.open(fileobj=sys.stdout.buffer, mode='w|') as archive:
    for directory in sorted(installed):
        archive.add(str(directory), arcname=str(directory.relative_to(repository)))
    for path in metadata:
        if path.parent not in installed:
            archive.add(str(path), arcname=str(path.relative_to(repository)))
PY
'''
}

def restoreMaven() {
    sh '''#!/bin/bash
set -euo pipefail
docker run --rm -i --pull=never -v "$RUN_MAVEN_VOLUME:/repository" "$BUILD_IMAGE_ID" bash -ec '
    tar -C /repository -xf -
    chown -R jenkins:jenkins /repository
' < maven-installed.tar
'''
}

def restoreCheckpoint(int number) {
    prepareRuntime()
    if (env.RUN_CHECKPOINT == number.toString()) {
        return
    }
    dir(env.RUN_STAGING) {
        deleteDir()
        // Package stashes are incremental; the final Maven snapshot is cumulative.
        for (int wave = 1; wave <= number; wave++) {
            unstash "wave-${wave}"
        }
        restoreMaven()
    }
    env.RUN_CHECKPOINT = number.toString()
}

def runWave(int index) {
    def plan = loadPlan()
    restoreCheckpoint(index)
    def branches = [:]
    for (String item : plan.waves[index]) {
        def name = item
        branches[name] = {
            stage(name) {
                withSource("components/${name}", plan.revision) {
                    packageBuild(name, env.RUN_STAGING)
                }
            }
        }
    }
    parallel branches
    dir(env.RUN_STAGING) {
        checkpointMaven()
        def includes = ['maven-installed.tar']
        for (String name : plan.waves[index]) {
            includes.add("packages/${name}/**")
        }
        stash name: "wave-${index + 1}", includes: includes.join(','), useDefaultExcludes: false
    }
    env.RUN_CHECKPOINT = (index + 1).toString()
}

def assembleDistribution() {
    def plan = loadPlan()
    restoreCheckpoint(plan.waves.size())
    withSource('distribution', plan.revision) {
        packageBuild('', env.RUN_STAGING)
    }
}

def cleanupRuntime() {
    try {
        if (env.RUN_MAVEN_VOLUME && env.USE_CACHE == 'false') {
            sh '''
                if docker volume inspect "$RUN_MAVEN_VOLUME" >/dev/null 2>&1; then
                    docker volume rm "$RUN_MAVEN_VOLUME" >/dev/null
                fi
            '''
        }
    } finally {
        if (env.RUN_STAGING) {
            dir(env.RUN_STAGING) { deleteDir() }
        }
        env.RUN_STAGING = ''
        env.RUN_MAVEN_VOLUME = ''
        env.RUN_CHECKPOINT = ''
        dir('.bigtop-plan') { deleteDir() }
    }
}

pipeline {
    agent any
    options {
        skipDefaultCheckout()
        timestamps()
        timeout(time: 24, unit: 'HOURS')
        preserveStashes(buildCount: 5)
        buildDiscarder(logRotator(numToKeepStr: '20', artifactNumToKeepStr: '5'))
    }
    stages {
        stage('Source') {
            steps { script { preparePlan() } }
        }
        // Keep these as Declarative steps stages so Restart from Stage can select each wave.
        stage('Components 1') {
            when { expression { loadPlan().waves.size() > 0 } }
            steps { script { runWave(0) } }
        }
        stage('Components 2') {
            when { expression { loadPlan().waves.size() > 1 } }
            steps { script { runWave(1) } }
        }
        stage('Components 3') {
            when { expression { loadPlan().waves.size() > 2 } }
            steps { script { runWave(2) } }
        }
        stage('Components 4') {
            when { expression { loadPlan().waves.size() > 3 } }
            steps { script { runWave(3) } }
        }
        stage('Components 5') {
            when { expression { loadPlan().waves.size() > 4 } }
            steps { script { runWave(4) } }
        }
        stage('Components 6') {
            when { expression { loadPlan().waves.size() > 5 } }
            steps { script { runWave(5) } }
        }
        stage('Distribution') {
            when { expression { loadPlan().settings.PROFILE != 'PLAN' } }
            steps { script { assembleDistribution() } }
        }
    }
    post {
        always { script { cleanupRuntime() } }
    }
}
