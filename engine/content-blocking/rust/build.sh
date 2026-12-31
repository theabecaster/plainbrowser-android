#!/bin/zsh
# Builds what the blocker needs beside its Kotlin, into build/blocker of the repo:
#   jniLibs/<abi>/libplainblocker.so       for phones (arm64-v8a) and the emulators of a Linux machine (x86_64), stripped, for 16 KB pages
#   host/libplainblocker.*                 for the tests on this computer
#   assets/                                the three engines, their index, and the raw lists that stand in for them
# When all of it is whole it goes into the folder that every worktree of this computer builds with (tools/blocklists/store.py).
# Usage: engine/content-blocking/rust/build.sh [host] [phone] [assets]   (nothing named: all three)
# Each part takes the place of the old one when it is whole. All parts carry the name of what they were built from (tools/blocklists/identity.py):
# after a change build all three, or the check at the end and Gradle refuse them.
# Needs exactly the Rust that Cargo.toml names (compiler), with the targets aarch64-linux-android and x86_64-linux-android, and ANDROID_HOME with the NDK of gradle/libs.versions.toml.
# It asks the network for nothing unless a crate of Cargo.lock is not in CARGO_HOME yet.
set -euo pipefail
self=${0:A}
cd ${self:h}
root=$PWD/../../.. ; root=${root:A}
export CARGO_TARGET_DIR=${CARGO_TARGET_DIR:-$root/build/cargo}
parts=(${@:-host phone assets})
out=$root/build/blocker
wanted=$(sed -n 's/^compiler = "\(.*\)"$/\1/p' Cargo.toml)
[[ -n $wanted && "$(rustc --version)" == "rustc $wanted "* ]] || { print -u2 "build.sh: this is $(rustc --version), and the library is built with rustc $wanted"; exit 1 }
export PLAIN_BLOCKER_BUILD=$(python3 -B $root/tools/blocklists/identity.py)

# A part is made in a folder beside its place, so a run that breaks off leaves the old part or none, never a mixed one.
begin() { new=$out/.new-$1; rm -rf $new; mkdir -p $new }
finish() { rm -rf $out/$1; mv $new $out/$1 }

for part in $=parts; do
  case $part in
    host)
      begin host
      cargo build --locked -j 4 --release -p blocker-jni
      for file in $CARGO_TARGET_DIR/release/libplainblocker.(dylib|so)(N); do cp $file $new/; done
      finish host
      ;;
    phone)
      ndk=${ANDROID_HOME:?}/ndk/$(sed -n 's/^ndk = "\([^"]*\)".*/\1/p' $root/gradle/libs.versions.toml)
      api=$(sed -n 's/.*const val MIN = \([0-9]*\).*/\1/p' $root/build-logic/src/main/kotlin/*.kt)
      bin=($ndk/toolchains/llvm/prebuilt/*/bin)
      begin jniLibs
      for abi target in arm64-v8a aarch64-linux-android x86_64 x86_64-linux-android; do
        [[ -x $bin[1]/$target$api-clang ]] || { print -u2 "build.sh: no compiler of $target for API $api in $ndk"; exit 1 }
        mkdir $new/$abi
        name=${${(U)target}//-/_}
        env CARGO_TARGET_${name}_LINKER=$bin[1]/$target$api-clang \
          CARGO_TARGET_${name}_RUSTFLAGS="-C link-arg=-Wl,-z,max-page-size=16384 -C link-arg=-Wl,--build-id=sha1 -C link-arg=-Wl,--gc-sections --remap-path-prefix=${CARGO_HOME:-$HOME/.cargo}=cargo --remap-path-prefix=$root=plain --remap-path-prefix=$(rustc --print sysroot)/lib/rustlib/src/rust=rust" \
          cargo build --locked -j 4 --release -p blocker-jni --target $target
        cp $CARGO_TARGET_DIR/$target/release/libplainblocker.so $new/$abi/
        python3 -B $root/tools/blocklists/library.py $new/$abi/libplainblocker.so
      done
      finish jniLibs
      ;;
    assets)
      python3 -B $root/tools/blocklists/snapshot.py check
      begin assets
      cargo run --locked -j 4 --release -p blocklists -- engines $root/tools/blocklists/raw $new
      cp $root/tools/blocklists/raw/NOTICE.txt $new/
      # What ships is built on a Mac (build-logic, BlockerFiles.kt).
      [[ $(uname) == Darwin ]] && print mac > $new/made-on.txt || print linux > $new/made-on.txt
      python3 -B $root/tools/blocklists/index.py $new $PLAIN_BLOCKER_BUILD
      finish assets
      ;;
    *) sed -n '2,10p' $self >&2; exit 2 ;;
  esac
done
if [[ -d $out/host && -d $out/jniLibs && -d $out/assets ]]; then python3 -B $root/tools/blocklists/store.py put; fi
