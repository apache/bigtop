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
import org.gradle.api.GradleException

def components = ['bigtop-select', 'bigtop-utils', 'bigtop-groovy', 'bigtop-jsvc',
    'zookeeper', 'tez', 'hadoop', 'hbase', 'phoenix', 'hive', 'spark', 'flink',
    'kafka', 'ranger', 'solr', 'livy', 'zeppelin', 'alluxio']
def helpers = ['install', 'dirs', 'preinst', 'postinst', 'prerm', 'postrm',
    'manpages', 'links', 'lintian-overrides', 'triggers', 'shlibs', 'symbols',
    'conffiles', 'docs', 'examples', 'config', 'templates', 'maintscript', 'include', 'init']
def temporary = Files.createTempDirectory('bigtop-debian-check-').toFile()

try {
  ['default', 'versioned'].each { mode ->
    def suffix = mode == 'versioned' ? '-3-6-0' : ''
    def parent = mode == 'versioned' ? '/usr/bigtop/3.6.0' : ''
    def version = mode == 'versioned' ? '3.6.0' : '3.7.0'
    def packages = [] as Set
    def controls = [:]

    components.each { component ->
      def input = packagingProject.file("bigtop-packages/src/deb/$component")
      def output = new File(temporary, "$mode/$component")
      packagingProject.copy { from input; into output }
      renderPackaging(output, suffix, parent, version)
      def control = new File(output, 'control').getText('UTF-8')
      def names = (control =~ /(?m)^Package:[ \t]*(\S+)[ \t]*$/).collect { it[1] }
      assert names && names.every { it ==~ /[a-z0-9][a-z0-9+.-]+/ }: component
      names.each { assert packages.add(it): "Duplicate binary package $it" }
      assert (control =~ /(?m)^Source: /).count == 1: component
      controls[component] = control

      def originalNames = (new File(input, 'control').getText('UTF-8') =~
          /(?m)^Package:[ \t]*(\S+)[ \t]*$/).collect { it[1] }
      originalNames.eachWithIndex { original, i ->
        def canonical = original.replace('@BIGTOP_PKG_SUFFIX@', '')
        assert original.contains('@BIGTOP_PKG_SUFFIX@') == !component.startsWith('bigtop-'): original
        helpers.each { extension ->
          if (new File(input, "$canonical.$extension").isFile()) {
            assert new File(output, "${names[i]}.$extension").isFile(): "$component/$canonical.$extension"
          }
        }
      }

      output.eachFileRecurse { file ->
        if (!file.isFile()) return
        assert !(file.name =~ /@BIGTOP_[A-Z0-9_]+@/): file
        assert !(file.getText('UTF-8') =~ /@BIGTOP_[A-Z0-9_]+@/): file
        if (file.name ==~ /.*\.(preinst|postinst|prerm|postrm)$/) {
          def syntax = new ProcessBuilder('bash', '-n', file.path).redirectErrorStream(true).start()
          def log = syntax.inputStream.getText('UTF-8')
          assert syntax.waitFor() == 0: "$file: $log"
        }
      }
      if (!component.startsWith('bigtop-')) {
        def rules = new File(output, 'rules').getText('UTF-8')
        assert rules.contains('override_dh_strip_nondeterminism:'): component
        assert rules.contains('override_dh_installdeb:'): "Missing prefixed conffile protection: $component"
      }
    }

    def families = components.findAll { !it.startsWith('bigtop-') } + ['libhdfs0', 'libhdfspp']
    controls.each { component, control ->
      def unfolded = control.replaceAll(/\r?\n[ \t]+/, ' ')
      (unfolded =~ /(?m)^(?:Pre-Depends|Depends): (.+)$/).each { match ->
        match[1].split(/[,|]/).each { relation ->
          def dependency = relation.trim() =~ /^([a-z0-9][a-z0-9+.-]*)/
          if (!dependency.find()) return
          def name = dependency.group(1)
          if (name.startsWith('bigtop-') || families.any { name == it || name.startsWith(it + '-') }) {
            assert packages.contains(name): "Unresolved internal dependency $component: $name ($mode)"
            assert !suffix || name.startsWith('bigtop-') || name.contains(suffix):
                "Unversioned internal dependency $component: $name"
          }
        }
      }
    }
    packagingProject.logger.lifecycle("DEB packaging $mode: ${components.size()} components, ${packages.size()} binary packages PASS")
  }

  def fixture = new File(temporary, 'fixture')
  fixture.mkdirs()
  new File(fixture, 'control').text = 'Source: fixture\n\nPackage: fixture@BIGTOP_PKG_SUFFIX@\n'
  new File(fixture, 'fixture.postinst').text = '#!/bin/sh\n#@BIGTOP_IF_SUFFIX@echo @BIGTOP_BASE_VERSION@\n#@BIGTOP_IF_NO_SUFFIX@echo default\n'
  new File(fixture, 'runtime.tpl').text = '@COMPONENT@ @BIGTOP_LIB_DIR@\n'
  renderPackaging(fixture, '-3-6-0', '/usr/bigtop/3.6.0', '3.6.0')
  assert new File(fixture, 'fixture-3-6-0.postinst').text == '#!/bin/sh\necho 3.6.0\n'
  assert new File(fixture, 'runtime.tpl').text == '@COMPONENT@ /usr/bigtop/3.6.0/usr/lib\n'

  new File(fixture, 'unknown').text = '@BIGTOP_UNKNOWN@\n'
  try {
    renderPackaging(fixture, '', '', '3.7.0')
    throw new AssertionError('Unknown tokens must fail rendering')
  } catch (GradleException expected) {
    assert expected.message.contains('@BIGTOP_UNKNOWN@')
  }
  new File(fixture, 'unknown').delete()
  new File(fixture, 'control').text = 'Source: fixture\n\nPackage: fixture@BIGTOP_PKG_SUFFIX@\n'
  new File(fixture, 'fixture.postinst').text = '#!/bin/sh\n'
  try {
    renderPackaging(fixture, '-3-6-0', '/usr/bigtop/3.6.0', '3.6.0')
    throw new AssertionError('Helper filename collisions must fail rendering')
  } catch (GradleException expected) {
    assert expected.message.contains('collision')
  }
  packagingProject.logger.lifecycle('DEB conditional, runtime-template, unknown-token and collision checks PASS')
} finally {
  temporary.deleteDir()
}
