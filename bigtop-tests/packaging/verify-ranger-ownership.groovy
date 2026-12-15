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
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

import java.nio.file.Files

def temporary = Files.createTempDirectory('bigtop-ranger-ownership-').toFile()
try {
  ['', '-3-6-0'].each { suffix ->
    def parent = suffix ? '/usr/bigtop/3.6.0' : ''
    def fixture = new File(temporary, suffix ? 'versioned' : 'default')
    def debian = new File(fixture, 'debian')
    packagingProject.copy {
      from packagingProject.file('bigtop-packages/src/deb/ranger')
      into debian
    }
    renderPackaging(debian, suffix, parent, '3.6.0')
    def run = { arguments ->
      def process = new ProcessBuilder(arguments).directory(fixture).redirectErrorStream(true).start()
      def log = process.inputStream.getText('UTF-8')
      assert process.waitFor() == 0: log
    }
    run(['make', '-s', '-f', 'debian/rules', 'gen_files'])
    def lib = (parent + '/usr/lib/').replaceFirst('^/+', '')
    def payload = { path ->
      def file = new File(debian, "tmp/$lib$path")
      file.parentFile.mkdirs()
      file.text = 'fixture\n'
    }
    def classloader = 'hadoop/lib/ranger-plugin-classloader-2.8.0.jar'
    payload(classloader)
    def pluginFiles = [:]
    ['hdfs', 'yarn'].each { plugin ->
      def shim = "ranger-$plugin-plugin-shim-2.8.0.jar".toString()
      def implementation = "ranger-$plugin-plugin-impl/ranger-$plugin-plugin-2.8.0.jar".toString()
      ['version', "lib/$shim", "lib/$implementation", 'lib/ranger-plugin-classloader-2.8.0.jar'].each {
        payload("ranger-$plugin-plugin/$it")
      }
      payload("hadoop/lib/$shim")
      payload("hadoop/lib/$implementation")
      pluginFiles[plugin] = ["${lib}hadoop/lib/$shim".toString(),
          "${lib}hadoop/lib/$implementation".toString()] as Set
    }
    def base = ('ranger' + suffix).toString()
    def packages = [base, base + '-hdfs-plugin', base + '-yarn-plugin']
    run(['dh_install'] + packages.collect { '-p' + it })
    def owners = [:]
    packages.each { name ->
      def directory = new File(debian, name)
      def paths = [] as Set
      directory.eachFileRecurse { file ->
        if (file.isFile()) paths.add(directory.toPath().relativize(file.toPath()).toString())
      }
      owners[name] = paths
    }
    assert owners[base] == [(lib + classloader).toString()] as Set
    [packages, packages].combinations().each { pair ->
      if (pair[0] != pair[1]) assert owners[pair[0]].intersect(owners[pair[1]]).empty: pair
    }
    ['hdfs', 'yarn'].each { plugin ->
      def name = base + '-' + plugin + '-plugin'
      assert owners[name].containsAll(pluginFiles[plugin]): name
      assert !owners[name].contains(lib + classloader): name
      def paragraph = new File(debian, 'control').text.split(/\n\s*\n/).find {
        it.readLines().contains('Package: ' + name)
      }
      assert paragraph.contains(base + ' (= ${source:Version})'): name
    }
    packagingProject.logger.lifecycle("Ranger DEB ownership ${suffix ?: 'default'}: shared classloader and disjoint plugins PASS")
  }
} finally {
  temporary.deleteDir()
}
