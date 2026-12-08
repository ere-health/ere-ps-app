#!/bin/bash
# Removes everything a package build leaves behind.
set -euo pipefail
cd "$(dirname "$0")"

PKG=$(dpkg-parsechangelog -l deb-package/debian/changelog -S Source)

rm -rf "${PKG}"_*/
rm -f "${PKG}"_*.orig.tar.gz "${PKG}"_*.debian.tar.xz "${PKG}"_*.dsc \
      "${PKG}"_*.build "${PKG}"_*.buildinfo "${PKG}"_*.changes "${PKG}"_*.deb
rm -rf "deb-package/debian/${PKG}" deb-package/debian/.debhelper
rm -f deb-package/debian/files deb-package/debian/debhelper-build-stamp \
      deb-package/debian/*.debhelper deb-package/debian/*.debhelper.log \
      deb-package/debian/*.substvars "deb-package/debian/${PKG}.service"
