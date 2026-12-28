#!/usr/bin/env python3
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

"""Test both provisioner scripts without a cluster or a Gradle installation."""

import os
from pathlib import Path
import subprocess
import tempfile
import unittest


DOCKER_DIR = Path(__file__).resolve().parents[1]
SMOKE_SCRIPT = DOCKER_DIR.parent / "utils" / "smoke-tests.sh"


class SmokeTestStatus(unittest.TestCase):
    def check_status(self, status):
        with tempfile.TemporaryDirectory() as workdir:
            root = Path(workdir)

            def command(name, script):
                path = root / name
                path.write_text("#!/bin/bash\n" + script + "\n")
                path.chmod(0o755)

            # Run the real cleanup against a temporary checkout.
            (root / ".provision_id").write_text("test\n")
            (root / "java-home").write_text("export JAVA_HOME=/test-jdk\n")
            smoke = root / "provisioner/utils/smoke-tests.sh"
            smoke.parent.mkdir(parents=True)
            smoke.write_text(SMOKE_SCRIPT.read_text().replace(
                "/usr/lib/bigtop-utils/bigtop-detect-javahome", str(root / "java-home")
            ).replace("/bigtop-home", workdir))

            command("su", "exit 0")
            command("hdfs", "echo localhost:50070")
            command("docker", r"""
case "$*" in
    "compose -p test ps -q") echo 0123456789ab ;;
    "exec 0123456789ab bash -c "*) exec bash -c "${5/\/bigtop-home/$PWD}" ;;
    *) echo "Unexpected Docker arguments: $*" >&2; exit 2 ;;
esac""")
            command("gradlew", r"""
printf '%s\n' "$@" > gradle-args
mkdir -p .gradle buildSrc/build/test-results/binary
exit "$GRADLE_STATUS" """)

            result = subprocess.run(
                ["bash", DOCKER_DIR / "docker-hadoop.sh", "--docker-compose-plugin",
                 "-C", DOCKER_DIR / "config_ubuntu-26.04.yaml", "--smoke-tests"],
                cwd=root, timeout=30, capture_output=True, text=True,
                env=dict(os.environ, PATH=workdir + os.pathsep + os.environ["PATH"],
                         GRADLE_STATUS=str(status)),
            )
            self.assertEqual(result.returncode, status, result.stderr)
            self.assertFalse((root / ".gradle").exists())
            self.assertFalse((root / "buildSrc/build/test-results/binary").exists())
            self.assertEqual((root / "gradle-args").read_text().splitlines(), [
                "clean", "bigtop-tests:smoke-tests:hdfs:test", "bigtop-tests:smoke-tests:yarn:test",
                "bigtop-tests:smoke-tests:mapreduce:test", "-Psmoke.tests",
                "-Duser.dir=" + workdir, "--info",
            ])

    def test_success_through_provisioner(self):
        self.check_status(0)

    def test_failed_test_through_provisioner(self):
        self.check_status(1)

    def test_exact_failure_status_through_provisioner(self):
        self.check_status(37)


if __name__ == "__main__":
    unittest.main(verbosity=2)
