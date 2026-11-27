#!/usr/bin/env bash
set -euo pipefail
apk="${1:?Usage: scripts/verify-apk.sh APK}"
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
tools="${ANDROID_BUILD_TOOLS:-$sdk/build-tools/36.0.0}"

"$tools/apksigner" verify --verbose --print-certs "$apk"
"$tools/zipalign" -c -P 16 4 "$apk"
"$tools/aapt" dump badging "$apk" | awk '/^package:|^sdkVersion:|^targetSdkVersion:|^native-code:/'
permissions=$("$tools/aapt" dump permissions "$apk")
printf '%s\n' "$permissions"
if [[ "$permissions" == *"android.permission.INTERNET"* ]]; then
    echo "Offline APK has network permission." >&2
    exit 1
fi

python3 - "$apk" <<'PY'
import struct
import sys
import zipfile

with zipfile.ZipFile(sys.argv[1]) as apk:
    required = {
        "assets/rime/default.yaml",
        "assets/rime/pinyin.yaml",
        "assets/rime/luna_pinyin.dict.yaml",
        "assets/rime/luna_pinyin_simp.custom.yaml",
        "assets/rime/essay.txt",
        "assets/rime/opencc/t2s.json",
        "assets/rime/opencc/TSCharacters.ocd2",
        "assets/rime/opencc/TSPhrases.ocd2",
        "lib/arm64-v8a/libshurufa_rime.so",
    }
    files = set(apk.namelist())
    assert required <= files, sorted(required - files)
    for name in sorted(files):
        if not name.startswith("lib/") or not name.endswith(".so"):
            continue
        assert name.startswith("lib/arm64-v8a/"), name
        library = apk.read(name)
        assert library[:6] == b"\x7fELF\x02\x01", name
        assert struct.unpack_from("<H", library, 18)[0] == 183, name
        offset = struct.unpack_from("<Q", library, 32)[0]
        size, count = struct.unpack_from("<HH", library, 54)
        for index in range(count):
            program = struct.unpack_from("<IIQQQQQQ", library, offset + index * size)
            if program[0] == 1:
                assert program[-1] >= 16384, (name, program[-1])
        print(f"arm64 ELF · 16 KB: {name}")
    print("Offline dictionary assets verified.")
PY
sha256sum "$apk"
