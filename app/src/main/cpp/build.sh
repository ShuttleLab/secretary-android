#!/usr/bin/env bash
set -euo pipefail

# 固定源码版本，只取库和头文件，不拉取所有语言模型。
# EN: Pin the source and fetch only the library and headers, skipping the model collection.
rev=8bdecc4d2bdd3eb53f3c7961372f8b102ea86dd0
ndk="$1/ndk/28.2.13676358"
work="$2/voice"
src="$work/tinyasr-$rev"
case "$(uname -s)" in
  Darwin) host=darwin-x86_64 ;;
  Linux) host=linux-x86_64 ;;
  *) echo 'Use Linux or macOS for native builds.' >&2; exit 1 ;;
esac
bin="$ndk/toolchains/llvm/prebuilt/$host/bin"
if [[ ! -x "$bin/clang" ]]; then
  echo 'Install the Android NDK with sdkmanager "ndk;28.2.13676358"' >&2
  exit 1
fi
if [[ ! -f "$src/.ready" ]]; then
  mkdir -p "$src"
  git -C "$src" init -q
  git -C "$src" config remote.origin.url https://github.com/dkaraush/tinyasr.git
  git -C "$src" fetch --depth=1 --filter=blob:none origin "$rev"
  git -C "$src" checkout "$rev" -- Cargo.toml src include
  touch "$src/.ready"
fi

build() {
  local abi=$1 target=$2 clang_target=$3
  local out="$work/jniLibs/$abi"
  mkdir -p "$out"
  cargo build --manifest-path "$src/Cargo.toml" --offline --target "$target" --release --features c-api
  "$bin/${clang_target}26-clang" -std=c11 -O2 -shared -fPIC -fvisibility=hidden \
    -I"$src/include" src/main/cpp/voice.c "$src/target/$target/release/libtinyasr.a" \
    -Wl,-s,--exclude-libs,ALL,--gc-sections,-z,defs,-z,max-page-size=16384,-soname,libsecretary_voice.so \
    -ldl -lm -llog -o "$out/libsecretary_voice.so"
}
build arm64-v8a aarch64-linux-android aarch64-linux-android
RUSTFLAGS="-C target-feature=+neon" build armeabi-v7a armv7-linux-androideabi armv7a-linux-androideabi
build x86_64 x86_64-linux-android x86_64-linux-android
build x86 i686-linux-android i686-linux-android
