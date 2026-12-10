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
%define phoenix_name phoenix
%define phoenix_pkg_name %{phoenix_name}%{pkg_name_suffix}

%define phoenix_home %{parent_dir}/usr/lib/%{phoenix_name}
%define bin_phoenix %{phoenix_home}/bin
%define lib_phoenix %{phoenix_home}/lib
%define examples_phoenix %{phoenix_home}/examples
%define etc_phoenix %{parent_dir}/etc/%{phoenix_name}
%define np_etc_phoenix /etc/%{phoenix_name}
%define etc_phoenix_conf %{np_etc_phoenix}/conf
%define etc_phoenix_conf_dist %{etc_phoenix}/conf.dist
%define var_dir %{parent_dir}/var
%define var_lib_phoenix %{var_dir}/lib/%{phoenix_name}
%define var_log_phoenix %{var_dir}/log/%{phoenix_name}
%define man_dir %{parent_dir}%{_mandir}/man1
%define doc_dir %{parent_dir}%{_docdir}
#BIGTOP_PATCH_FILES

%if  %{?suse_version:1}0

# Only tested on openSUSE 11.4. le'ts update it for previous release when confirmed
%if 0%{suse_version} > 1130
%define suse_check \# Define an empty suse_check for compatibility with older sles
%endif

# SLES is more strict anc check all symlinks point to valid path
# But we do point to a hadoop jar which is not there at build time
# (but would be at install time).
# Since our package build system does not handle dependencies,
# these symlink checks are deactivated
%define __os_install_post \
    %{suse_check} ; \
    /usr/lib/rpm/brp-compress ; \
    %{nil}

%define doc_phoenix %{doc_dir}/%{phoenix_name}
%define alternatives_cmd update-alternatives

%else

# CentOS 5 does not have any dist macro
# So I will suppose anything that is not Mageia or a SUSE will be a RHEL/CentOS/Fedora
%if %{!?mgaversion:1}0

# FIXME: brp-repack-jars uses unzip to expand jar files
# Unfortunately guice-2.0.jar pulled by ivy contains some files and directories without any read permission
# and make whole process to fail.
# So for now brp-repack-jars is being deactivated until this is fixed.
# See BIGTOP-294
%define __os_install_post \
    %{_rpmconfigdir}/brp-compress ; \
    %{_rpmconfigdir}/brp-strip-static-archive %{__strip} ; \
    %{_rpmconfigdir}/brp-strip-comment-note %{__strip} %{__objdump} ; \
    /usr/lib/rpm/brp-python-bytecompile ; \
    %{nil}
%endif

%define doc_phoenix %{doc_dir}/%{phoenix_name}-%{phoenix_version}
%define alternatives_cmd alternatives

%endif

Name: %{phoenix_pkg_name}
Version: %{phoenix_version}
Release: %{phoenix_release}
Summary: Phoenix is a SQL skin over HBase and client-embedded JDBC driver.
URL: http://phoenix.apache.org
Group: Development/Libraries
Buildroot: %{_topdir}/INSTALL/%{name}-%{version}
License: ASL 2.0
Source0: %{phoenix_name}-%{phoenix_base_version}-src.tar.gz
Source1: do-component-build
Source2: install_phoenix.sh
Source3: bigtop.bom
BuildArch: noarch
Requires: bigtop-utils >= 0.7

%if  0%{?mgaversion}
Requires: bsh-utils
%else
Requires: coreutils
%endif

%description
Phoenix is a SQL skin over HBase, delivered as a client-embedded JDBC driver.
The Phoenix query engine transforms an SQL query into one or more HBase scans,
and orchestrates their execution to produce standard JDBC result sets. Direct
use of the HBase API, along with coprocessors and custom filters, results in
performance on the order of milliseconds for small queries, or seconds for
tens of millions of rows. Applications interact with Phoenix through a
standard JDBC interface; all the usual interfaces are supported.

%prep
%setup -n %{phoenix_name}-%{phoenix_base_version}
#BIGTOP_PATCH_COMMANDS

%build
bash %{SOURCE1}

%install
%__rm -rf $RPM_BUILD_ROOT
bash %{SOURCE2} \
  --build-dir=build \
  --doc-dir=%{doc_phoenix} \
  --lib-dir=%{phoenix_home} \
  --bin-dir=%{bin_phoenix} \
  --etc-phoenix=%{etc_phoenix} \
  --conf-dir=%{etc_phoenix_conf_dist} \
  --man-dir=%{man_dir} \
  --var-dir=%{var_dir} \
  --prefix=$RPM_BUILD_ROOT

%pre
getent group phoenix >/dev/null || groupadd -r phoenix
getent passwd phoenix >/dev/null || useradd -c "Phoenix" -s /sbin/nologin -g phoenix -r -d %{var_lib_phoenix} phoenix 2> /dev/null || :

%post
mkdir -p %{np_etc_phoenix}
%{alternatives_cmd} --install %{etc_phoenix_conf} %{phoenix_name}-conf %{etc_phoenix_conf_dist} 30


%preun
if [ "$1" = 0 ]; then
  %{alternatives_cmd} --remove %{phoenix_name}-conf %{etc_phoenix_conf_dist} || :
fi


#######################
#### FILES SECTION ####
#######################
%files 
%defattr(-,root,root,755)
%doc %{doc_phoenix}
%dir %{phoenix_home}
%{phoenix_home}/phoenix-*.jar
%{bin_phoenix}
%{lib_phoenix}
%{examples_phoenix}
%dir %{etc_phoenix}
%config(noreplace) %{etc_phoenix_conf_dist}
%dir %{var_lib_phoenix}
%dir %{var_log_phoenix}
%dir %{man_dir}
