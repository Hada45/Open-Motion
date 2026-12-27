# iPhone and iPad app

The app is written in Swift (SwiftUI and UIKit) on top of the shared parts of the other platforms.

| Part | Where | What it does |
|---|---|---|
| Screens | `ios/App/AbsentMotion` | Everything you see and touch: `Core` (controls, menus, dialogs, icons, keyboard), `Home`, `Editor`, `Panels`, `Effects`, `Export`, `Sharing`, `Tools`. Liquid Glass on iOS 26 and newer, a frosted look on iOS 17 and 18. |
| Project logic | `shared/kotlin`, `ios/logic`, `ios/src/standins` | Projects, layers, keyframes, import, export and the drawing of the timeline, the curves and the pads. Kotlin/Native builds it into `AmApp.framework`. |
| Engine | `shared/cpp`, `macos/native`, `ios/native` | Pictures, video, sound and AI, built into `AmEngine.framework`. The preview draws straight into a Metal layer. |

`ios/shared_logic.py` copies the shared Kotlin code for the build and leaves out the Compose screens. The composables that hold logic and not
screens are named in `ios/logic/*.txt`. The small Java, Android and Compose pieces that code needs are in `ios/src/standins`.

Rules the build and the checks hold you to:

- A Kotlin function that Swift awaits is `@Throws(Exception::class) suspend fun x() = fromSwift { ... }`. Without it an error would close the app.
- When a shared screen changes, `tools/parity_check.py` asks for the same change in its Swift file.
- An icon keeps its own shape: `Icon(vector, size)` fits it into the size and never stretches it.
- A page under another page uses `.unread(covered)`, so VoiceOver skips it and does not read bare icons on it.

## Building

1. Skia for the Simulator: `bin/gn gen <out>` in the Skia folder with the macOS arguments changed to `target_os = "ios"` plus
   `ios_use_simulator = true`, `ios_min_target = "17.0"`, `skia_ios_use_signing = false`, then
   `ninja -C <out> -j4 libskia.a libskshaper.a libskparagraph.a libskunicode_icu.a libskunicode_core.a pathops libskcms.a libharfbuzz.a
   libicu.a libpng.a libjpeg.a libwebp.a libwuffs.a libzlib.a libexpat.a libfreetype2.a`.
   For devices: `ios_use_simulator = false`, plus `extra_cflags = [ "-ffile-prefix-map=<Skia folder as the out folder sees it>=skia" ]`
   and the same for `extra_asmflags`, so no folder of the build machine ends up in the app.
2. `AM_SKIA_LIBS=<out> ios/build.sh iphonesimulator` builds everything and prints the path of `AbsentMotion.app`.
   `AM_SKIA_LIBS=<out> ios/build.sh iphoneos Release` builds for devices.
3. Without signing set up, a device build is unsigned and also writes `ios/build/AbsentMotion.ipa`. With `ios/App/Signing.xcconfig`
   it signs with that team; `AM_UNSIGNED=1` forces the unsigned build.

The first build also runs `ios/python.sh`, which downloads Python 3.14 for iOS (BeeWare's Python-Apple-support, 37 MB) and Mozilla's
certificate list from curl.se, checks both against fixed SHA-256 sums and puts the parts the Video Downloader needs into the app
(about 10 MB). They are kept in `ios/build/python`, or in the folder named by `AM_IOS_PYTHON`.

`ios/App/AbsentMotion.xcconfig` turns on automatic signing and includes `ios/App/Signing.xcconfig` if it exists. That file is
git-ignored and holds one line, `DEVELOPMENT_TEAM = <team ID>`. Never choose a team in Xcode's Signing & Capabilities tab: that writes
the team into the project file.

The app icon is drawn from `tools/icon/make_icon.py` by `python3 ios/icon.py`.

## Tests

`ios/App/Tests` runs inside the app: project round trips, a picture of every sample project, a video export that has to play with
sound, damaged tools, keyboard shortcuts and the timeline. `ios/App/UITests` walks through the home pages, the settings, the editor and
the iPad layout and checks that VoiceOver has a name for everything. After a debug build for the Simulator:

    xcodebuild test -project ios/App/AbsentMotion.xcodeproj -scheme AbsentMotion -configuration Debug \
        -destination "id=<Simulator>" -derivedDataPath ios/build/DerivedData AM_NATIVE_OUT=$PWD/ios/build/native

## Installing on an iPhone or iPad

Signed by Xcode with the separate AbsentMotion Apple ID (never a personal Apple ID):

1. Connect the device with a USB-C cable, unlock it and tap **Trust** on "Trust This Computer?", then enter the iPad passcode.
2. In Xcode open **Window › Devices and Simulators** and wait until it is ready (the first time Xcode copies debug support).
3. On the iPad: **Settings › Privacy & Security › Developer Mode** › on, restart, and tap **Turn On** after the restart. (The switch
   shows up once the iPad has been connected to Xcode.)
4. In Xcode: **Settings › Accounts › + › Apple Account**, sign in with the AbsentMotion Apple ID. Select it, **Manage Certificates
   › + › Apple Development**.
5. Find the team ID: in Terminal, `security find-certificate -a -c "Apple Development" -p | openssl x509 -noout -subject` prints
   `OU=<team ID>` for the certificate just made (check that its `CN` names the AbsentMotion account); it is also under Membership
   details at developer.apple.com/account when signed in with that account.
6. Create `ios/App/Signing.xcconfig` with the single line `DEVELOPMENT_TEAM = <team ID>`.
7. Build: `AM_SKIA_LIBS=<device Skia out folder> ios/build.sh iphoneos Release`. The first signed build creates the
   provisioning profile. If Xcode says the bundle ID is not available, the free team cannot use `app.absentmotion.ios`; ask before
   changing it.
8. `xcrun devicectl list devices` shows the iPad's identifier. Install with
   `xcrun devicectl device install app --device <identifier> ios/build/DerivedData/Build/Products/Release-iphoneos/AbsentMotion.app`.
   Or open `ios/App/AbsentMotion.xcodeproj`, set **Product › Scheme › Edit Scheme › Run › Build Configuration** to Release (only the
   release Kotlin framework is built for devices), pick the iPad and press **Run**.
9. On the iPad the first time: **Settings › General › VPN & Device Management**, tap the AbsentMotion developer and **Trust**.
   Apps signed by a free team stop opening after 7 days; build and install again.

With SideStore or AltStore and the unsigned `.ipa` (they sign it with the Apple ID given to them, again the AbsentMotion one):

- Developer Mode must be on (steps 1 to 3).
- **AltStore**: install AltServer on the Mac, install AltStore on the iPad from it with the cable, then in AltStore **My Apps › +**
  and pick `AbsentMotion.ipa` (copied to the iPad with AirDrop or the Files app). AltStore refreshes the 7-day signature while
  AltServer can reach the iPad.
- **SideStore**: once SideStore is installed (pairing file and its VPN app, see sidestore.io), **My Apps › +** and pick the `.ipa`.
- Free Apple IDs allow 3 sideloaded apps at a time.
