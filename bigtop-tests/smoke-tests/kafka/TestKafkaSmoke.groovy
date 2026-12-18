/**
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 * <p/>
 * http://www.apache.org/licenses/LICENSE-2.0
 * <p/>
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.apache.bigtop.itest.kafka

import org.apache.bigtop.itest.JarContent
import org.apache.bigtop.itest.TestUtils
import org.apache.bigtop.itest.shell.Shell
import org.junit.AfterClass
import org.junit.BeforeClass
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters

import static org.junit.Assert.assertNotNull
import static org.junit.Assert.assertTrue

@FixMethodOrder (MethodSorters.NAME_ASCENDING)
class TestKafkaSmoke {
  static Shell sh = new Shell("/bin/bash -s");

  static final String KAFKA_HOME = "/usr/lib/kafka"
  static final String KAFKA_TOPICS = KAFKA_HOME + "/bin/kafka-topics.sh "
  static final String KAFKA_PRODUCER = KAFKA_HOME + "/bin/kafka-console-producer.sh"
  static final String KAFKA_CONSUMER = KAFKA_HOME + "/bin/kafka-console-consumer.sh"
  static final String TEST_MESSAGE = "Hello Bigtop"

  // Kafka 4.x requires Java 17 or later while the smoke tests run on Java 8
  // (JAVA_HOME given by bigtop-tests). Run the Kafka scripts with JAVA_HOME of Java 17,
  // which can be given by KAFKA_JAVA_HOME or is detected by bigtop-detect-javahome.
  static String JAVA_ENV

  @BeforeClass
  public static void setUp() {
    String javaHome = System.getenv("KAFKA_JAVA_HOME")
    if (!javaHome) {
      sh.exec("unset JAVA_HOME; . /usr/lib/bigtop-utils/bigtop-detect-javahome --java-version=17; echo \$JAVA_HOME")
      javaHome = sh.getOut() ? sh.getOut().last().trim() : ""
    }
    assertTrue("Unable to find Java 17 for Kafka. Set KAFKA_JAVA_HOME. " + sh.getErr(), javaHome != "")
    JAVA_ENV = "JAVA_HOME=" + javaHome + " "
  }

  @AfterClass
  public static void deleteKafkaTopics() {
    sh.exec(JAVA_ENV + KAFKA_TOPICS
      + " --bootstrap-server localhost:9092"
      + " --delete --topic test"
    );
    assertTrue("Delete Kafka topics failed. ", sh.getRet() == 0);
  }

  @Test
  public void test0CreateTopics() {
    sh.exec(JAVA_ENV + KAFKA_TOPICS + " --create --bootstrap-server localhost:9092 --replication-factor 1 --partitions 1 --topic test");
    sh.exec(JAVA_ENV + KAFKA_TOPICS + " --list --bootstrap-server localhost:9092");
    assertTrue(" Create Kafka topics failed. " + sh.getOut() + " " + sh.getErr(), sh.getRet() == 0);
  }

  @Test
  public void test1WriteKafkaTopics() {
    sh.exec("echo '" + TEST_MESSAGE + "' | " + JAVA_ENV + KAFKA_PRODUCER + " --bootstrap-server localhost:9092 --topic test");
    assertTrue(
      " Write Kafka topics failed. " + sh.getOut() + " " + sh.getErr(),
      sh.getRet() == 0
    );
  }

  @Test
  public void test2ReadKafkaTopics() {
    sh.exec(JAVA_ENV + KAFKA_CONSUMER + " --bootstrap-server localhost:9092 --topic test \
            --partition 0 --offset 0 --max-messages 1 --timeout-ms 10000");
    assertTrue(
      " Read Kafka topics failed. " + sh.getOut() + " " + sh.getErr(),
      sh.getOut() == [TEST_MESSAGE]
    );
  }
}
