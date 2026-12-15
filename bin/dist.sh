#!/usr/bin/env bash
set -e
cd "$(dirname "$0")/.."
echo
echo -e "\033[1;33m[dist]\033[0m"

test -d build || { echo '[ERROR] No build folder; please `make compile-all` first.' 1>&2; exit 1; }

appName=$1
test "$appName" || appName=launcher

copyFile() {
  srcPath=$1
  destDir=$2
  destName=$3
  makeExec=$4
  if [ ! -f "$srcPath" ]; then return; fi
  test "$destName" || destName="${srcPath##*/}"
  mkdir -pv "$destDir"
  cp -v "$srcPath" "$destDir/$destName"
  if [ "$makeExec" ]; then chmod -v +x "$destDir/$destName"; fi
}

# Clear out previous dist directory.
rm -rfv dist

# Copy native launcher executables.
for launcherBinary in build/launcher*
do
  targetFilename="$appName${launcherBinary#build/launcher}"
  binaryType=$(file -b "$launcherBinary" 2>/dev/null)
  case "$binaryType" in
    ELF*|Mach-O*) copyFile "$launcherBinary" dist "$targetFilename" true ;;
    *) copyFile "$launcherBinary" dist "$targetFilename" ;;
  esac
done

# Copy jaunch configurator executables.
copyFile build/bin/linuxArm64/releaseExecutable/jaunch.kexe dist/jaunch jaunch-linux-arm64 true
copyFile build/bin/linuxX64/releaseExecutable/jaunch.kexe dist/jaunch jaunch-linux-x64 true
copyFile build/bin/macosArm64/releaseExecutable/jaunch.kexe dist/jaunch jaunch-macos-arm64 true
copyFile build/bin/macosX64/releaseExecutable/jaunch.kexe dist/jaunch jaunch-macos-x64 true
copyFile build/bin/macosUniversal/releaseExecutable/jaunch.kexe dist/jaunch jaunch-macos true
copyFile build/bin/windowsArm64/releaseExecutable/jaunch.exe dist/jaunch jaunch-windows-arm64.exe
copyFile build/bin/windowsX64/releaseExecutable/jaunch.exe dist/jaunch jaunch-windows-x64.exe

# Assemble what is needed to run the Linux configurators on musl-based systems:
# a wrapper script, plus a private copy of the glibc libraries they depend on.
# See doc/LINUX.md for details.
#
# The libraries come from Debian 12, because its glibc is new enough to work
# reliably, and is available prebuilt for both of our target architectures.
#
# Note: We do not use the glibc from Kotlin Native's own sysroots, because the
# arm64 one (glibc 2.25) crashes when its dynamic loader is invoked directly.
snapshot=20261210T000000Z
libc6="debian-security/$snapshot/pool/updates/main/g/glibc/libc6_2.36-9+deb12u15"
libgcc="debian/$snapshot/pool/main/g/gcc-12/libgcc-s1_12.2.0-14+deb12u1"

extractDeb() {
  url="https://snapshot.debian.org/archive/$1"
  sha=$2
  destDir=$3
  deb=.cache/glibc/${url##*/}
  if [ ! -f "$deb" ]; then
    mkdir -p .cache/glibc
    (set -x; curl -fL --retry 3 -o "$deb.tmp" "$url")
    test "$(sha256sum "$deb.tmp" | sed 's/ .*//')" = "$sha" || {
      echo "[ERROR] Mismatched checksum: $deb.tmp" 1>&2
      exit 1
    }
    mv "$deb.tmp" "$deb"
  fi
  mkdir -p "$destDir"
  ar p "$deb" data.tar.xz | tar xJ -C "$destDir"
}

copyMuslSupport() {
  arch=$1
  debArch=$2
  triple=$3
  loader=$4
  libc6Sha=$5
  libgccSha=$6
  if [ ! -f "dist/jaunch/jaunch-linux-$arch" ]; then return; fi

  debDir="build/glibc-$arch"
  rm -rf "$debDir"
  extractDeb "${libc6}_$debArch.deb" "$libc6Sha" "$debDir"
  extractDeb "${libgcc}_$debArch.deb" "$libgccSha" "$debDir"

  glibcDir="dist/jaunch/glibc-$arch"
  for lib in "$loader" libc.so.6 libdl.so.2 libgcc_s.so.1 libm.so.6 libpthread.so.0 librt.so.1
  do
    test -f "$debDir/lib/$triple/$lib" || { echo "[ERROR] Missing library: $lib" 1>&2; exit 1; }
    copyFile "$debDir/lib/$triple/$lib" "$glibcDir" "$lib" true
  done
  copyFile "$debDir/usr/share/doc/libc6/copyright" "$glibcDir" COPYRIGHT
  copyFile configs/jaunch-linux-musl.sh dist/jaunch "jaunch-linux-musl-$arch" true
}

copyMuslSupport arm64 arm64 aarch64-linux-gnu ld-linux-aarch64.so.1 \
  dff0a62dbb82a2ddb37dfd8e5726e283aa69c8fae4863effb06256a3989d154d \
  576926b283613db80168ddf76380a3bd877602778cf0d226caa7bfbfa71eacf3
copyMuslSupport x64 amd64 x86_64-linux-gnu ld-linux-x86-64.so.2 \
  292f3899f35d62b04d97a519d099ed474bcf8208b4c2a367a80ed577810c2064 \
  3016e62cb4b7cd8038822870601f5ed131befe942774d0f745622cc77d8a88f7

# Copy property extractor helper programs and TOML configuration files.
copyFile configs/Props.class dist/jaunch
copyFile configs/props.py dist/jaunch
copyFile configs/common.toml dist/jaunch
copyFile configs/jvm.toml dist/jaunch
copyFile configs/python.toml dist/jaunch
copyFile configs/repl.toml dist/jaunch "$appName.toml"

# Copy platform-agnostic launch scripts.
copyFile configs/launcher.sh dist "$appName.sh" true
copyFile configs/launcher.bat dist "$appName.bat"

# Wrap it up into a tarball.
tar czf jaunch.tar.gz dist
