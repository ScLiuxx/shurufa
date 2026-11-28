#!/usr/bin/env bash
# Builds the exact offline engine and dictionary shipped with the APK.
set -euo pipefail
cd "$(dirname "$0")/.."
root=$PWD
sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
ndk=${ANDROID_NDK_HOME:-${sdk:+$sdk/ndk/28.2.13676358}}
if [[ ! -f "$ndk/build/cmake/android.toolchain.cmake" ]]; then
    echo "Install Android NDK 28.2.13676358 or set ANDROID_NDK_HOME." >&2
    exit 1
fi
cmake=${CMAKE:-cmake}
ninja=${NINJA:-$(command -v ninja)}
jobs=${RIME_BUILD_JOBS:-4}
work="$root/app/build/rime-work"
downloads=${RIME_DOWNLOAD_CACHE:-$work/downloads}
src="$work/src"
prefix="$work/prefix"
assets="$root/app/build/rime-assets"
jni="$root/app/build/rime-libs"
mkdir -p "$downloads" "$src" "$prefix"

fetch() {
    local item=$1 url=$2 expected part staging
    expected=$(awk -v name="$item" '$2 == name { print $1 }' scripts/rime-sources.sha256)
    [[ -n "$expected" ]]
    if ! printf '%s  %s\n' "$expected" "$downloads/$item" | sha256sum --check --status; then
        part=$(mktemp "$downloads/$item.XXXXXX")
        if ! curl -fLsS --retry 2 "$url" -o "$part" ||
            ! printf '%s  %s\n' "$expected" "$part" | sha256sum --check --status; then
            rm -f -- "$part"
            return 1
        fi
        mv -f -- "$part" "$downloads/$item"
    fi
    if [[ ! -f "$src/$item/.source-$expected" ]]; then
        staging=$(mktemp -d "$src/.source.XXXXXX")
        if ! tar -xf "$downloads/$item" --strip-components=1 -C "$staging"; then
            rm -rf -- "$staging"
            return 1
        fi
        touch "$staging/.source-$expected"
        rm -rf -- "$src/$item"
        mv -- "$staging" "$src/$item"
    fi
}

fetch rime.tar.gz https://codeload.github.com/rime/librime/tar.gz/refs/tags/1.16.1
fetch leveldb.tar.gz https://codeload.github.com/google/leveldb/tar.gz/refs/tags/1.23
fetch yaml.tar.gz https://codeload.github.com/jbeder/yaml-cpp/tar.gz/refs/tags/0.8.0
fetch marisa.tar.gz https://codeload.github.com/s-yata/marisa-trie/tar.gz/refs/tags/v0.3.1
fetch opencc.tar.gz https://codeload.github.com/BYVoid/OpenCC/tar.gz/refs/tags/ver.1.1.9
fetch boost.tar.xz https://github.com/boostorg/boost/releases/download/boost-1.88.0/boost-1.88.0-b2-nodocs.tar.xz
fetch luna.tar.gz https://codeload.github.com/rime/rime-luna-pinyin/tar.gz/84685a7e7793e43278ca29368977b79d74d37a03
fetch essay.tar.gz https://codeload.github.com/rime/rime-essay/tar.gz/d95eeae056df429ecf993038c325a216f0b28c5b

fetch prelude.tar.gz https://codeload.github.com/rime/rime-prelude/tar.gz/082425ea0684bca36474415d4a0e8db9b016487e

common=(-G Ninja "-DCMAKE_MAKE_PROGRAM=$ninja" -DCMAKE_BUILD_TYPE=Release -DCMAKE_POSITION_INDEPENDENT_CODE=ON
    -DBUILD_SHARED_LIBS=OFF -DCMAKE_POLICY_VERSION_MINIMUM=3.5)
android=(-DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" -DANDROID_ABI=arm64-v8a
    -DANDROID_PLATFORM=android-33 -DANDROID_STL=c++_static "-DCMAKE_INSTALL_PREFIX=$prefix")
build_install() {
    local source=$1 directory=$2
    shift 2
    "$cmake" -S "$source" -B "$directory" "${common[@]}" "${android[@]}" "$@"
    "$cmake" --build "$directory" --target install --parallel "$jobs"
}

build_install "$src/leveldb.tar.gz" "$work/leveldb" -DLEVELDB_BUILD_TESTS=OFF -DLEVELDB_BUILD_BENCHMARKS=OFF
build_install "$src/yaml.tar.gz" "$work/yaml" -DYAML_CPP_BUILD_TESTS=OFF -DYAML_CPP_BUILD_TOOLS=OFF
build_install "$src/marisa.tar.gz" "$work/marisa" -DENABLE_TOOLS=OFF -DENABLE_TESTS=OFF

opencc="$src/opencc.tar.gz"
# GCC 15 no longer supplies fixed-width integer types through unrelated headers.
if ! grep -q '^#include <cstdint>$' "$opencc/src/SerializedValues.hpp"; then
    sed -i '/#include "SerializableDict.hpp"/a #include <cstdint>' "$opencc/src/SerializedValues.hpp"
fi
# The pinned libmarisa headers require C++17. OpenCC 1.1.9 adds C++14
# as a directory compiler flag, after CMake's configured compiler standard.
sed -i -e 's/-std=c++14/-std=c++17/g' -e 's/CMAKE_CXX_STANDARD 14/CMAKE_CXX_STANDARD 17/g' "$opencc/CMakeLists.txt"
"$cmake" -S "$opencc" -B "$work/opencc-android" "${common[@]}" "${android[@]}" \
    -DENABLE_DARTS=OFF -DCMAKE_CXX_STANDARD=17 -DCMAKE_CXX_EXTENSIONS=OFF -DUSE_SYSTEM_MARISA=ON "-DLIBMARISA=$prefix/lib/libmarisa.a" \
    "-DCMAKE_CXX_FLAGS=-I$prefix/include"
"$cmake" --build "$work/opencc-android" --target libopencc --parallel "$jobs"
mkdir -p "$prefix/include/opencc"
cp "$opencc/src/"*.hpp "$opencc/src/opencc.h" "$prefix/include/opencc/"
cp "$work/opencc-android/src/opencc_config.h" "$prefix/include/opencc/"
"$cmake" -S "$opencc" -B "$work/opencc-host" "${common[@]}" -DENABLE_DARTS=OFF
"$cmake" --build "$work/opencc-host" --target Dictionaries --parallel "$jobs"

"$cmake" -S "$root/app/src/main/cpp" -B "$work/jni" "${common[@]}" "${android[@]}" \
    "-DRIME_SOURCE=$src/rime.tar.gz" "-DDEPENDENCY_PREFIX=$prefix" \
    "-DBOOST_HEADERS=$src/boost.tar.xz" "-DOPENCC_BUILD=$work/opencc-android"
"$cmake" --build "$work/jni" --target shurufa_rime --parallel "$jobs"

mkdir -p "$assets/rime/opencc" "$assets/licenses" "$jni/arm64-v8a"
strip_tool=$(find "$ndk/toolchains/llvm/prebuilt" -path '*/bin/llvm-strip' -print -quit)
"$strip_tool" --strip-unneeded -o "$jni/arm64-v8a/libshurufa_rime.so" "$work/jni/libshurufa_rime.so"
cp "$src/luna.tar.gz/"{luna_pinyin.dict.yaml,luna_pinyin.schema.yaml,luna_pinyin_simp.schema.yaml,pinyin.yaml} "$assets/rime/"
cp "$src/prelude.tar.gz/"*.yaml "$assets/rime/"
cp "$src/essay.tar.gz/essay.txt" "$assets/rime/"
cp "$root/app/src/main/cpp/schema/"*.yaml "$assets/rime/"
cp "$opencc/data/config/t2s.json" "$assets/rime/opencc/"
cp "$work/opencc-host/data/"{TSCharacters,TSPhrases}.ocd2 "$assets/rime/opencc/"
cp "$src/rime.tar.gz/LICENSE" "$assets/licenses/librime.txt"
cp "$src/luna.tar.gz/LICENSE" "$assets/licenses/rime-luna-pinyin.txt"
cp "$src/prelude.tar.gz/LICENSE" "$assets/licenses/rime-prelude.txt"
cp "$src/essay.tar.gz/LICENSE" "$assets/licenses/rime-essay.txt"
cp "$opencc/LICENSE" "$assets/licenses/opencc.txt"
cp "$src/leveldb.tar.gz/LICENSE" "$assets/licenses/leveldb.txt"
cp "$src/yaml.tar.gz/LICENSE" "$assets/licenses/yaml-cpp.txt"
cp "$src/marisa.tar.gz/COPYING.md" "$assets/licenses/marisa.txt"
cp "$src/boost.tar.xz/LICENSE_1_0.txt" "$assets/licenses/boost.txt"
