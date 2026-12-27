#!/bin/sh
set -eu
HERE="$(CDPATH= cd -- "$(dirname "$0")" && pwd)"
SDK="${1:?usage: ios/python.sh <iphonesimulator|iphoneos> <app folder>}"
APP="${2:?usage: ios/python.sh <iphonesimulator|iphoneos> <app folder>}"
PYTHON_URL=https://github.com/beeware/Python-Apple-support/releases/download/3.14-b15/Python-3.14-iOS-support.b15.tar.gz
PYTHON_SHA=543c275cf92687e6a89d11e30ffe864ce2cddfd66329103d692dc7aec2fb1a47
CERTS_URL=https://curl.se/ca/cacert-2026-12-03.pem
CERTS_SHA=e356a5219f234da64b8589947e3a6f1ed9fc0906358c8d354d804bf3c0ff2f12
KEEP="${AM_IOS_PYTHON:-$HERE/build/python}"
case "$SDK" in
    iphonesimulator) SLICE=ios-arm64_x86_64-simulator; SYSTEM=iPhoneSimulator ;;
    iphoneos) SLICE=ios-arm64; SYSTEM=iPhoneOS ;;
    *) echo "unknown SDK $SDK" >&2; exit 2 ;;
esac

fetch() {
    if [ -f "$KEEP/$2" ] && echo "$3  $KEEP/$2" | shasum -a 256 -c - >/dev/null 2>&1; then return; fi
    curl -fsSL --retry 3 -o "$KEEP/$2.part" "$1"
    echo "$3  $KEEP/$2.part" | shasum -a 256 -c - >/dev/null || { echo "wrong checksum for $1" >&2; exit 1; }
    mv "$KEEP/$2.part" "$KEEP/$2"
}

framework() {
    mkdir -p "$READY.new/Frameworks/$1.framework"
    cp "$2" "$READY.new/Frameworks/$1.framework/$1"
    cat > "$READY.new/Frameworks/$1.framework/Info.plist" <<PLIST
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
    <key>CFBundleDevelopmentRegion</key><string>en</string>
    <key>CFBundleExecutable</key><string>$1</string>
    <key>CFBundleIdentifier</key><string>app.absentmotion.python.$(echo "$1" | tr _ -)</string>
    <key>CFBundleInfoDictionaryVersion</key><string>6.0</string>
    <key>CFBundleName</key><string>$1</string>
    <key>CFBundlePackageType</key><string>FMWK</string>
    <key>CFBundleShortVersionString</key><string>3.14</string>
    <key>CFBundleSupportedPlatforms</key><array><string>$SYSTEM</string></array>
    <key>CFBundleVersion</key><string>1</string>
    <key>MinimumOSVersion</key><string>17.0</string>
</dict>
</plist>
PLIST
}

mkdir -p "$KEEP"
READY="$KEEP/$SDK"
STAMP="$PYTHON_SHA $CERTS_SHA $(shasum -a 256 "$0" | cut -d' ' -f1)"
if [ "$(cat "$READY/stamp" 2>/dev/null || true)" != "$STAMP" ]; then
    fetch "$PYTHON_URL" python.tar.gz "$PYTHON_SHA"
    fetch "$CERTS_URL" cacert.pem "$CERTS_SHA"
    rm -rf "$READY" "$READY.new" "$KEEP/unpacked"
    mkdir -p "$READY.new/python/lib" "$READY.new/Frameworks" "$KEEP/unpacked"
    tar -xzf "$KEEP/python.tar.gz" -C "$KEEP/unpacked" Python.xcframework
    FROM="$KEEP/unpacked/Python.xcframework"
    rsync -a --exclude=test --exclude=idlelib --exclude=tkinter --exclude=turtledemo --exclude=ensurepip --exclude=pydoc_data \
        --exclude=sqlite3 --exclude=_pyrepl --exclude=__phello__ --exclude='config-*' --exclude=__pycache__ --exclude=lib-dynload \
        "$FROM/lib/python3.14" "$FROM/$SLICE/lib-arm64/python3.14" "$READY.new/python/lib/"
    cp "$KEEP/cacert.pem" "$READY.new/python/cacert.pem"
    cp "$FROM/lib/python3.14/LICENSE.txt" "$READY.new/python/LICENSE.txt"
    framework Python "$FROM/$SLICE/Python.framework/Python"
    mkdir "$READY.new/python/lib/python3.14/lib-dynload"
    for module in "$FROM/$SLICE/lib-arm64/python3.14/lib-dynload"/*.so; do
        file="$(basename "$module" .so)"
        name="${file%%.*}"
        case "$name" in _test*|xx*|_xx*|_ctypes_test|_sqlite3) continue ;; esac
        framework "$name" "$module"
        echo "Frameworks/$name.framework/$name" > "$READY.new/python/lib/python3.14/lib-dynload/$file.fwork"
        echo "python/lib/python3.14/lib-dynload/$file.fwork" > "$READY.new/Frameworks/$name.framework/$name.origin"
    done
    for binary in "$READY.new/Frameworks"/*.framework; do
        name="$(basename "$binary" .framework)"
        if [ "$(lipo -archs "$binary/$name")" != arm64 ]; then lipo -thin arm64 "$binary/$name" -output "$binary/$name"; fi
        xcrun strip -S -x "$binary/$name" 2>/dev/null
        codesign --force --sign - "$binary" 2>/dev/null
    done
    rm -rf "$KEEP/unpacked"
    echo "$STAMP" > "$READY.new/stamp"
    mv "$READY.new" "$READY"
fi

rsync -a --delete "$READY/python/" "$APP/python/"
mkdir -p "$APP/Frameworks"
rsync -a "$READY/Frameworks/" "$APP/Frameworks/"
if [ -n "${EXPANDED_CODE_SIGN_IDENTITY:-}" ] && [ "${CODE_SIGNING_ALLOWED:-YES}" != NO ]; then
    for binary in "$READY/Frameworks"/*.framework; do
        codesign --force --sign "$EXPANDED_CODE_SIGN_IDENTITY" --timestamp=none "$APP/Frameworks/$(basename "$binary")"
    done
fi
