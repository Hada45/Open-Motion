#!/bin/sh
set -eu
HERE="$(CDPATH= cd -- "$(dirname "$0")" && pwd)"
SDK="${1:-iphonesimulator}"
CONFIG="${2:-Debug}"
case "$SDK" in
    iphonesimulator) TARGET=IosSimulatorArm64 ;;
    iphoneos) TARGET=IosArm64 ;;
    *) echo "usage: ios/build.sh [iphonesimulator|iphoneos] [Debug|Release]" >&2; exit 2 ;;
esac
OUT="${AM_IOS_OUT:-$HERE/build}"
: "${AM_SKIA_LIBS:?set AM_SKIA_LIBS to the Skia out folder built for $SDK (see ios/README.md)}"
AM_IOS_OUT="$OUT/native" sh "$HERE/native/build.sh" "$SDK"
set -- -PamNativeOut="$OUT/native"
[ -n "${AM_VERSION_NAME:-}" ] && set -- "$@" "-PamVersionName=$AM_VERSION_NAME"
"${AM_GRADLE:-$HERE/gradlew}" -p "$HERE" ":link${CONFIG}Framework$TARGET" "$@"
SIGNING=CODE_SIGNING_ALLOWED=NO
[ -s "$HERE/App/Signing.xcconfig" ] && [ -z "${AM_UNSIGNED:-}" ] && SIGNING=-allowProvisioningUpdates
MODELS=""
VERSION="$(sed -n 's/^versionName=//p' "$HERE/../version.properties")"
case "${AM_VERSION_NAME:-}" in *test) MODELS="${AM_TEST_MODELS:-}" ;; esac
for pass in 1 2; do
    xcodebuild -project "$HERE/App/AbsentMotion.xcodeproj" -scheme AbsentMotion -configuration "$CONFIG" -sdk "$SDK" \
        -derivedDataPath "$OUT/DerivedData" AM_NATIVE_OUT="$OUT/native" AM_TEST_MODELS="$MODELS" MARKETING_VERSION="$VERSION" "$SIGNING" build
done
APP="$OUT/DerivedData/Build/Products/$CONFIG-$SDK/AbsentMotion.app"
if [ "$SDK" = iphoneos ] && [ "$SIGNING" = CODE_SIGNING_ALLOWED=NO ]; then
    rm -rf "$OUT/ipa" "$OUT/AbsentMotion.ipa"
    mkdir -p "$OUT/ipa/Payload"
    ditto "$APP" "$OUT/ipa/Payload/AbsentMotion.app"
    APP="$OUT/ipa/Payload/AbsentMotion.app"
    for bin in "$APP/AbsentMotion" "$APP"/Frameworks/*.framework/*; do
        if [ -f "$bin" ] && file "$bin" | grep -q Mach-O; then xcrun strip -S -x "$bin"; fi
    done
    (cd "$OUT/ipa" && zip -qry ../AbsentMotion.ipa Payload)
    echo "$OUT/AbsentMotion.ipa"
fi
echo "$APP"
