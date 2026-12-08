#!/bin/bash
# Builds the Debian package from this checkout.
#
# Package name and version come from deb-package/debian/changelog; add a new
# entry there (dch) before building a new version.
#
#   MVN=/path/to/mvn   use another Maven than the one in PATH
#   SIGN=0             do not sign the package with debsigs
set -euo pipefail
cd "$(dirname "$0")"

PKG=$(dpkg-parsechangelog -l deb-package/debian/changelog -S Source)
VERSION=$(dpkg-parsechangelog -l deb-package/debian/changelog -S Version)
UPSTREAM=${VERSION%-*}
SRC=${PKG}_${UPSTREAM}
MVN=${MVN:-mvn}
export MVN

echo "Building ${PKG} ${VERSION}..."

./clean.sh
mkdir -p "${SRC}/src"
cp -r ../src/main "${SRC}/src/"
cp ../pom.xml "${SRC}/"
cp -r ../prometheus "${SRC}/"
"${MVN}" -B -ntp -U dependency:copy -Dartifact=io.prometheus.jmx:jmx_prometheus_javaagent:1.0.1:jar -DoutputDirectory="${SRC}/"
cp "../linux-service/${PKG}.service" deb-package/debian/

tar czf "${SRC}.orig.tar.gz" "${SRC}/"
(cd deb-package && debuild --preserve-envvar MVN --preserve-envvar SIGNING_KEYSTORE -us -uc)

if [ "${SIGN:-1}" = "1" ]; then
    debsigs --sign=origin "${PKG}_${VERSION}_all.deb"
fi
echo "Built $(pwd)/${PKG}_${VERSION}_all.deb"
# Publishing: see release/README.md in the cardlink-ansible repository.
