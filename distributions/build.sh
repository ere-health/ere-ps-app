#!/bin/bash

echo 'Building package...'

DPKG_BUILD_PACKAGE="ere-health"
DEB_VERSION="1.0.0"

mkdir ${DPKG_BUILD_PACKAGE}_${DEB_VERSION}
mkdir -p ${DPKG_BUILD_PACKAGE}_${DEB_VERSION}/src
cp -r ../src/main ${DPKG_BUILD_PACKAGE}_${DEB_VERSION}/src
cp -r ../pom.xml ${DPKG_BUILD_PACKAGE}_${DEB_VERSION}/pom.xml
mkdir ${DPKG_BUILD_PACKAGE}_${DEB_VERSION}/config
cp ../src/main/resources/application.properties ${DPKG_BUILD_PACKAGE}_${DEB_VERSION}/config/
mkdir ${DPKG_BUILD_PACKAGE}_${DEB_VERSION}/log
cp -r ../prometheus ${DPKG_BUILD_PACKAGE}_${DEB_VERSION}/
cp ../linux-service/run.sh ${DPKG_BUILD_PACKAGE}_${DEB_VERSION}/
# Polykit rules file
mvn -U dependency:copy -Dartifact=io.prometheus.jmx:jmx_prometheus_javaagent:1.0.1:jar -DoutputDirectory=${DPKG_BUILD_PACKAGE}_${DEB_VERSION}/
cp ../linux-service/${DPKG_BUILD_PACKAGE}.service deb-package/debian/

tar czf ${DPKG_BUILD_PACKAGE}_${DEB_VERSION}.orig.tar.gz ${DPKG_BUILD_PACKAGE}_${DEB_VERSION}/
cd deb-package
debuild -us -uc
cd ..
debsigs --sign=origin ${DPKG_BUILD_PACKAGE}_${DEB_VERSION}-17_all.deb
# Do not publish from here, and never upload a local reprepro tree to the
# package server. See "Publishing the Debian package" in the README.
