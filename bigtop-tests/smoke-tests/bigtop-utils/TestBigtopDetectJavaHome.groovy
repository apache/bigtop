/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.apache.bigtop.itest.bigtoputils

import org.apache.bigtop.itest.shell.Shell
import org.apache.commons.logging.Log
import org.apache.commons.logging.LogFactory
import org.junit.Test

import static org.apache.bigtop.itest.LogErrorsUtils.logError
import static org.junit.Assert.assertEquals
import static org.junit.Assert.assertFalse
import static org.junit.Assert.assertTrue

/**
 * Tests /usr/lib/bigtop-utils/bigtop-detect-javahome in an environment
 * deployed by bigtop-deploy. Java 10 is used as the version which is never
 * installed there.
 */
class TestBigtopDetectJavaHome {
  static private Log LOG = LogFactory.getLog(TestBigtopDetectJavaHome.class)

  static final String SCRIPT = System.getProperty("bigtop.detect.javahome",
      "/usr/lib/bigtop-utils/bigtop-detect-javahome")
  static final String MISSING_VERSION = "10"
  static final String MARKER = "CALLER CONTINUED"

  static Shell sh = new Shell("/bin/bash -s")

  // Sources the script as wrapper scripts and init scripts do. JAVA_HOME and
  // BIGTOP_JAVA_MAJOR inherited from the test runner are cleared first.
  // The script prints MARKER and JAVA_HOME only if it does not terminate the caller.
  private static Shell source(String env, String args) {
    sh.exec("unset JAVA_HOME BIGTOP_JAVA_MAJOR",
            "${env}",
            ". ${SCRIPT} ${args}",
            "echo ${MARKER}",
            "echo \"\${JAVA_HOME}\"")
    logError(sh)
    return sh
  }

  // The defaults file is not read in order not to depend on local configuration.
  private static final String NO_DEFAULTS = "export BIGTOP_DEFAULTS_DIR="

  private static void assertBailedOut() {
    assertEquals("script should exit with 1", 1, sh.getRet())
    assertFalse("caller should be terminated", sh.getOut().contains(MARKER))
    assertTrue("error message should be printed: ${sh.getErr()}",
               sh.getErr().any { it.contains("Unable to find Java ${MISSING_VERSION}") })
  }

  @Test
  void testDetectWithoutVersion() {
    source(NO_DEFAULTS, "")
    assertEquals(0, sh.getRet())
    assertTrue(sh.getOut().contains(MARKER))
    String javaHome = sh.getOut().last()
    LOG.info("detected JAVA_HOME: ${javaHome}")
    assertTrue("JAVA_HOME should be detected", javaHome.length() > 0)
    assertTrue("${javaHome}/bin/java should be executable",
               new File("${javaHome}/bin/java").canExecute())
  }

  @Test
  void testComponentDefaultAndExplicitOverrides() {
    File root = File.createTempDir()
    try {
      def java8 = new File(root, "usr/lib/jvm/java-1.8.0-openjdk")
      def java17 = new File(root, "usr/lib/jvm/java-17-openjdk")
      [java8, java17].each { home ->
        new File(home, "bin").mkdirs()
        new File(home, "bin/java").createNewFile()
      }
      String env = "export BIGTOP_JAVA_SEARCH_ROOT=${root.absolutePath} BIGTOP_DEFAULTS_DIR=${root.absolutePath}"
      String fallback = "--default-java-version=17"
      source(env, "")
      assertEquals(java8.absolutePath, sh.getOut().last())
      source(env, fallback)
      assertEquals(java17.absolutePath, sh.getOut().last())
      source("${env}; export BIGTOP_JAVA_MAJOR=8", fallback)
      assertEquals(java8.absolutePath, sh.getOut().last())
      new File(root, "bigtop-utils").text = "export BIGTOP_JAVA_MAJOR=8\n"
      source(env, fallback)
      assertEquals(java8.absolutePath, sh.getOut().last())
      source("${env}; export JAVA_HOME=/custom/jdk", fallback)
      assertEquals("/custom/jdk", sh.getOut().last())
    } finally {
      root.deleteDir()
    }
  }

  @Test
  void testMissingVersionByArgument() {
    source(NO_DEFAULTS, "--java-version=${MISSING_VERSION}")
    assertBailedOut()
  }

  @Test
  void testMissingVersionByEnv() {
    source("${NO_DEFAULTS}; export BIGTOP_JAVA_MAJOR=${MISSING_VERSION}", "")
    assertBailedOut()
  }

  @Test
  void testMissingVersionByDefaultsFile() {
    File dir = File.createTempDir()
    try {
      new File(dir, "bigtop-utils").text = "export BIGTOP_JAVA_MAJOR=${MISSING_VERSION}\n"
      source("export BIGTOP_DEFAULTS_DIR=${dir.absolutePath}", "")
      assertBailedOut()
    } finally {
      dir.deleteDir()
    }
  }

  @Test
  void testJavaHomeGivenByCallerIsKept() {
    source("${NO_DEFAULTS}; export JAVA_HOME=/nonexistent/java",
           "--java-version=${MISSING_VERSION}")
    assertEquals(0, sh.getRet())
    assertTrue(sh.getOut().contains(MARKER))
    assertEquals("/nonexistent/java", sh.getOut().last())
  }
}
