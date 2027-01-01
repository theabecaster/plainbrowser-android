#!/bin/bash
# Sets up the Linux test box for Plain for Android (docs/testing.md, "The Linux test box"). It runs ON the box and may run again: what is there stays.
# Everything lies in one folder, $HOME/plain-android; deleting that folder removes everything. No sudo, no other project's SDK, JDK, AVD or adb.
#   ssh <box> bash -s < scripts/linux/setup.sh
# PLAIN_SETUP=build leaves the emulators out, and what was loaded is deleted when it is unpacked: GitHub's runner, which builds for Google Play (.github/workflows/play.yml).
set -euo pipefail
export PATH=/usr/bin:/bin LC_ALL=C
root=$HOME/plain-android
mkdir -p "$root"/{home,downloads,sdk,avd,gradle,lanes,run,tmp}
chmod 700 "$root"
cd "$root"
export HOME=$root/home TMPDIR=$root/tmp      # what a tool leaves in a home folder stays in ours

# <address> <file> <sha1|sha256> <checksum>
fetch() {
  [[ -f downloads/$2 ]] && echo "$4  downloads/$2" | "${3}sum" -c --quiet 2>/dev/null && return
  curl -fsSL --retry 3 -o "downloads/$2.part" "$1"
  echo "$4  downloads/$2.part" | "${3}sum" -c --quiet || { echo "setup: wrong checksum: $2" >&2; exit 1; }
  mv "downloads/$2.part" "downloads/$2"
}
unpacked() { [[ ${PLAIN_SETUP:-} != build ]] || rm "downloads/$1"; }      # a runner has little room
# Azul's Zulu, as on the test Macs. Checksum: api.azul.com, sha256_hash.
jdk=zulu17.70.201-ca-jdk17.0.21.1-linux_x64
if [[ ! -x jdk-17/bin/javac ]]; then
  fetch "https://cdn.azul.com/zulu/bin/$jdk.tar.gz" "$jdk.tar.gz" sha256 2837aee74267e02106ee6006809bb0de23ccfa43bf5005621517194b79975695
  tar -xzf "downloads/$jdk.tar.gz" && mv "$jdk" jdk-17
  unpacked "$jdk.tar.gz"
fi
# Checksum: dl.google.com/android/repository/repository2-3.xml. sdkmanager checks each package it loads against the same list.
if [[ ! -x sdk/cmdline-tools/latest/bin/sdkmanager ]]; then
  fetch https://dl.google.com/android/repository/commandlinetools-linux-17093898_latest.zip cmdline-tools.zip sha1 004febf4fc1c08a429c3a8bb9811ce5b48c69652
  mkdir -p sdk/cmdline-tools && unzip -q downloads/cmdline-tools.zip -d tmp/ && mv tmp/cmdline-tools sdk/cmdline-tools/latest
  unpacked cmdline-tools.zip
fi
# The Rust of the content blocker (engine/content-blocking/rust/Cargo.toml, `compiler`), apart from any other on the box: it is on no PATH but a job's (box.py).
# Checksums: static.rust-lang.org, rustup-init.sha256 and channel-rust-<version>.toml.sha256. rustup checks each part against that list, which stays as it is.
rust=1.96.0
export RUSTUP_HOME=$root/rust/rustup CARGO_HOME=$root/rust/cargo
if [[ ! -d $RUSTUP_HOME/toolchains/$rust-x86_64-unknown-linux-gnu/lib/rustlib/x86_64-linux-android ]]; then
  fetch https://static.rust-lang.org/rustup/archive/1.29.4/x86_64-unknown-linux-gnu/rustup-init rustup-init-1.29.4 sha256 dd881cd289f588cae10e098b675fe77e2dc66cba7246a2ef2381f33a0f363c13
  fetch "https://static.rust-lang.org/dist/channel-rust-$rust.toml" "channel-rust-$rust.toml" sha256 9af50610e1d82699f78a40b985c9277ae1a2c5a0bec86ae430cfe58832038285
  install -m 700 downloads/rustup-init-1.29.4 tmp/rustup-init
  unpacked rustup-init-1.29.4
  tmp/rustup-init -y -q --no-modify-path --profile minimal --default-toolchain "$rust" --target aarch64-linux-android --target x86_64-linux-android
  rm tmp/rustup-init
fi
"$CARGO_HOME/bin/rustc" --version
export JAVA_HOME=$root/jdk-17 ANDROID_HOME=$root/sdk ANDROID_USER_HOME=$root/home/.android
packages=(platform-tools "platforms;android-37.2" "build-tools;36.0.0" "ndk;28.2.13676358" "cmake;4.1.2")
[[ ${PLAIN_SETUP:-} == build ]] || packages+=(emulator
  "system-images;android-35;google_apis_playstore;x86_64" "system-images;android-37.2;google_apis_playstore;x86_64")
set +o pipefail
yes | sdk/cmdline-tools/latest/bin/sdkmanager --sdk_root="$ANDROID_HOME" --install "${packages[@]}" | tr '\r' '\n' | grep -vE '^\[|^ *$|^y' | tail -5
set -o pipefail
for package in "${packages[@]}"; do [[ -f sdk/${package//;//}/package.xml ]] || { echo "setup: $package is missing" >&2; exit 1; }; done
sdk/cmdline-tools/latest/bin/sdkmanager --sdk_root="$ANDROID_HOME" --list_installed 2>/dev/null
[[ ${PLAIN_SETUP:-} != build ]] || rm -rf downloads tmp
du -sh "$root"
