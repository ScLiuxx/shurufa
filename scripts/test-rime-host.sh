#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

root=$PWD
work="$root/app/build/rime-work"
src="$work/src"
assets="$root/app/build/rime-assets/rime"
prefix="$work/host-prefix"
cmake=${CMAKE:-cmake}
ninja=${NINJA:-$(command -v ninja)}
jobs=${RIME_BUILD_JOBS:-4}

if [[ ! -f "$assets/luna_pinyin.dict.yaml" ]]; then
    echo "Run scripts/build-rime.sh or ./gradlew :app:prepareRime first." >&2
    exit 1
fi

options=(-G Ninja "-DCMAKE_MAKE_PROGRAM=$ninja" -DCMAKE_BUILD_TYPE=Release
    -DBUILD_SHARED_LIBS=OFF -DCMAKE_POLICY_VERSION_MINIMUM=3.5
    "-DCMAKE_CXX_FLAGS=-include cstdint" "-DCMAKE_INSTALL_PREFIX=$prefix")
install_dependency() {
    local source=$1 build=$2
    shift 2
    "$cmake" -S "$source" -B "$build" "${options[@]}" "$@"
    "$cmake" --build "$build" --target install --parallel "$jobs"
}

install_dependency "$src/leveldb.tar.gz" "$work/host-leveldb" -DLEVELDB_BUILD_TESTS=OFF -DLEVELDB_BUILD_BENCHMARKS=OFF
install_dependency "$src/yaml.tar.gz" "$work/host-yaml" -DYAML_CPP_BUILD_TESTS=OFF -DYAML_CPP_BUILD_TOOLS=OFF
install_dependency "$src/marisa.tar.gz" "$work/host-marisa" -DENABLE_TOOLS=OFF -DENABLE_TESTS=OFF
"$cmake" -S "$src/opencc.tar.gz" -B "$work/host-opencc" "${options[@]}" -DENABLE_DARTS=OFF \
    -DCMAKE_CXX_STANDARD=17 -DCMAKE_CXX_EXTENSIONS=OFF -DUSE_SYSTEM_MARISA=ON "-DLIBMARISA=$prefix/lib/libmarisa.a" "-DCMAKE_CXX_FLAGS=-include cstdint -I$prefix/include"
"$cmake" --build "$work/host-opencc" --target libopencc --parallel "$jobs"
mkdir -p "$prefix/include/opencc"
cp "$src/opencc.tar.gz/src/"*.hpp "$src/opencc.tar.gz/src/opencc.h" "$prefix/include/opencc/"
cp "$work/host-opencc/src/opencc_config.h" "$prefix/include/opencc/"

"$cmake" -S "$root/app/src/main/cpp" -B "$work/host-test" "${options[@]}" \
    "-DRIME_SOURCE=$src/rime.tar.gz" "-DDEPENDENCY_PREFIX=$prefix" \
    "-DBOOST_HEADERS=$src/boost.tar.xz" "-DOPENCC_BUILD=$work/host-opencc"
"$cmake" --build "$work/host-test" --target rime_smoke --parallel "$jobs"
user_directory=$(mktemp -d "$work/smoke.XXXXXX")
trap 'rm -rf -- "$user_directory"' EXIT
"$work/host-test/rime_smoke" "$assets" "$user_directory"
