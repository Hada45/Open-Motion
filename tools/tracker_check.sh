#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
. tools/env.sh
out=build/tracker-host
mkdir -p "$out"
cxx=${CXX:-clang++}
source=shared/cpp/tracker

printf '== Tracker: C++20 build as in the app\n'
"$cxx" -std=c++20 -O2 -Wall -Wextra -Werror -fsyntax-only "$source/tracker.cpp" "$source/net.cpp"

printf '== Tracker: host tests\n'
"$cxx" -std=c++17 -O2 -Wall -Wextra -Werror -I "$source" "$source/tracker.cpp" "$source/net.cpp" tools/tracker_test.cpp -o "$out/tracker_test"
"$out/tracker_test"

printf '== Object tracker: host test with a moving cartoon\n'
"$cxx" -std=c++17 -O2 -Wall -Wextra -Werror -I shared/cpp shared/cpp/faces/nanotrack.cpp tools/object_tracker_test.cpp -o "$out/object_tracker_test"
"$out/object_tracker_test"

printf '== Tracker: host JNI library and the Kotlin end-to-end test\n'
"$cxx" -std=c++17 -O2 -Wall -Werror -shared -fPIC -I "$JAVA_HOME/include" -I "$JAVA_HOME/include/darwin" -I "$JAVA_HOME/include/linux" \
    -I shared/cpp "$source/tracker.cpp" "$source/net.cpp" shared/cpp/tracker_jni.cpp -o "$out/libtracker_host.so"
[ "${1:-}" = "--lib" ] && exit 0
./gradlew :app:testFossDebugUnitTest --tests 'app.absentmotion.media.MotionTrackerJniTest' -q
grep -q 'skipped="0"' android/build/test-results/testFossDebugUnitTest/TEST-app.absentmotion.media.MotionTrackerJniTest.xml

printf '\ntracker_check.sh: the tracker passes its host tests and the Kotlin JNI path.\n'
