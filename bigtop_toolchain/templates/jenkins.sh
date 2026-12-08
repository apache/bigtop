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

export MAVEN_HOME=/usr/local/maven
export JAVA8_HOME=<%= @javahome %>
export JAVA11_HOME=<%= @java11home %>
export JAVA17_HOME=<%= @java17home %>
export JAVA_HOME=${JAVA8_HOME}
export ANT_HOME=/usr/local/ant
export GRADLE_HOME=/usr/local/gradle
export PATH=$MAVEN_HOME/bin:$ANT_HOME/bin:$GRADLE_HOME/bin:$PATH

# JAVA_HOME is kept JDK 8 here because Gradle used by Bigtop does not run on JDK 17.
# Component builds (do-component-build) switch JDK based on BIGTOP_PREFERRED_JAVA_VERSION
# by JAVA_HOME=/usr/lib/jvm/java-${BIGTOP_PREFERRED_JAVA_VERSION}.

export GRADLE_OPTS="-Dorg.gradle.daemon=true"
