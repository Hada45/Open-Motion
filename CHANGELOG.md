# Changelog

All notable changes to **Open Motion** are listed here, newest first. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and versions use `major.minor.patch`.

## [1.9.0] - 2026-12-30

### Added
- **Collapse Transformations / Continuous Rasterization (`collapseTransform`):** Groups (`embedScene`) now support an After Effects style Collapse Transformations switch in More Tools, Layer Menu, Timeline context menu, and Desktop Shortcuts (showing `[CT]` in the timeline). When enabled, nested layers flatten into the parent scene graph (`shared/cpp/styles.cpp`) so 3D positions, tilts, depth sorting, blend modes, and continuous vector rasterization pass through the group boundary, while fixed-resolution precompose clipping is bypassed even when the group carries its own effects, borders, or masks.
- **Collapse Transformations Unit Tests:** Added `CollapseTransformTest` covering XML round-trips, default values, and `EditorState.toggleCollapseTransform` undo/redo behavior.

### Changed
- **Windows About Attribution:** Added the AbsentMotion upstream credit line and clickable `Upstream (AbsentMotion)` link (`https://github.com/Comett1225/AbsentMotion`) on the Windows PC About page (`DeskPages.kt`) to match Android.
- **Text Path Thumbnail Branding:** Updated `tools/effect_showcase.json` and regenerated `textpath.webp` (30 fps & 12 fps `slow-assets`) and `textpath.loop.mp4` to display `OPEN MOTION` around the circular path.

## [1.8.0] - 2026-12-29

### Added
- **Per-Character Text Animator Pro (`absent.texttransform`):** Added `tracking`, `skew`, and `blur` parameters with native C++ per-unit rendering (`shared/cpp/text.cpp`) and 5 After Effects style presets (`Blur Fade In`, `Cinematic Tracking`, `Typewriter Pop`, `Random Scatter`, `Kinetic Skew Slide`).
- **Motion Tile Pro (`absent.tiles`):** Added `Output Width` (`25%–500%`), `Output Height` (`25%–500%`), `Phase` (alternating row/column brick shift), `Horizontal Phase Shift`, and `Tile Origin` with 3 presets (`Motion Tile 300%`, `Brick Shift`, `Mirror Wide 400%`), dynamic GPU 3D wrap bounds expansion in `styles.cpp`, and `ZoomSafe` scaling for `tileOrigin`.
- **Full 29-Language Effect Translations:** Updated all 29 non-English `shared/assets/effects/i18n/*.json` files with localized labels for all new parameters and presets.

## [1.7.0] - 2026-12-29

### Added
- **Multi-Keyframe Speed Graph & Value Graph:** Upgraded `ValueCurvePanel` with dynamic channel discovery (split `LocationX/Y/Z`, `TiltX/Y`, `Scale X/Y`, `Opacity`, and effect properties), multi-keyframe selection and clamped group shifting, one-tap easing presets (`Linear`, `Easy Ease`, `Ease In`, `Ease Out`, `Snappy`, `Overshoot`) across selected segments, direct keyframe deletion, `1× / 2× / 4×` playhead-centered zoom window, and peak speed readouts.
- **Lightweight Expressions Engine (C++ & Kotlin Parity):** Added a deterministic, safe expression evaluator (`shared/cpp/expr.h` & `Expressions.kt`) supporting `wiggle`, `loopOut` (`cycle` / `pingpong` / `offset` / `continue`), `bounce`, `delay`, `valueAtTime`, `time`, `t`, `duration`, `value`, `index`, `pi`, and core math functions (`sin`, `cos`, `tan`, `abs`, `min`, `max`, `clamp`, `smoothstep`, `linear`, `pow`, `sqrt`, `floor`, `ceil`, `round`, `mod`) stored via `expr` XML attribute on any property.
- **Expression Editor Sheet (`fx`) with One-Tap Presets:** Added `ExpressionEditorSheet` with 10 tap-to-fill preset chips, monospace input, live syntax validation and preview value readout, accessible from the Graph Editor toolbar, Easing menu, and Transform More menu.

## [1.6.0] - 2026-12-29

### Added
- **Separate Dimensions (Independent X / Y / Z Keyframes):** Split Position (`locationX`, `locationY`, `locationZ`) and 3D Tilt (`tiltX`, `tiltY`) into independent per-axis animation curves with full GPU 3D pre-rasterization parity and split-axis interactive Motion Path support.
- **One-Tap Adjustment Layer:** Added an Adjustment Layer tile in the Objects add menu that creates a full-canvas layer pre-attached with `absent.backdrop` and displays a distinct purple timeline bar and `[ADJ]` badge.
- **Complete Track Matte System:** Added `luma-mask` and `luma-exclude` blend modes in the Mask category plus isolated per-layer Track Matte modes (`Alpha`, `Alpha Inverted`, `Luma`, `Luma Inverted`) in Layer and Timeline menus that mask only the host layer without cutting layers beneath, even when the matte layer eyeball is hidden.
- **Shy Layers & Keyframed Filter (`U`):** Added per-layer Shy tagging, timeline filtering for Hide Shy Layers (`Shift+H`) and Keyframed Layers Only (`U`) with visible filter indicator chips and an empty-filter reset card, plus safe index mapping for drag reordering while filtered.

## [1.5.0] - 2026-12-29

### Added
- **Segmented Unified GPU 3D Pipeline:** Eliminated the legacy all-or-nothing fallback that kicked an entire 3D scene back to Skia 2D perspective whenever a single layer disabled `mixPieces`, stood alone with a camera, or used an advanced blend mode or Skia-only effect. GPU 3D now runs from 1 active layer (`activeVisual >= 1`), handles `depthOrdered = false` camera views with strict timeline order and hardware 3D frustum clipping, and segments cleanly around Skia barriers (`absent.backdrop`, `Echo`, `ShutterBlur`, `TimeSlice`, shadows, masks).
- **Full 26 Blend Modes in GPU 3D:** Added a unified GLSL ES 3.00 / OpenGL 3.3 Core blend shader (`planeBlendProg`) with lazy GPU-to-GPU backdrop copying, matching all 24 `kShaderModes` plus fast hardware `Normal`, `Screen`, and `Add` while preserving Z24 depth occlusion and Alight Motion `premulBlend` parity.
- **Regression Tests:** Added desktop pixel-level tests covering `mixPieces` ON/OFF tile consistency and occlusion, single-layer rotated tiled planes under a camera, advanced GPU 3D blend modes (`diff`), and `absent.backdrop` barriers over GPU 3D segments.

### Changed
- **After-Effects-Style Wrap / Tile Bounds:** Standardized wrapping effects (`absent.tile`, `absent.tiles`, tile shift/rotate, hexagon tiling, mirror, kaleidoscope, offset) to a consistent finite 3D plane (~2.5× scene size, diagonal-safe for 45° rotation) across Camera View, 3D View, and Export — preventing infinite viewport walls and steep-angle diagonal tears.
- **Adaptive High-Res GPU 3D Textures & Larger Plane Cache:** Queried `GL_MAX_TEXTURE_SIZE` and `GL_MAX_RENDERBUFFER_SIZE` dynamically (FBO up to 4096 with 2048 step-down retry, planes up to 2048 / 3072 for wrapping layers) and doubled `planeCache` capacity from 8 / 48 MB to 16 / 96 MB.

## [1.4.0] - 2026-12-29

### Added
- **Canvas → Camera → 3D View Cycle Button:** The Preview Mode camera toggle on Android and Windows now cycles Canvas → Camera → 3D View → Canvas when a camera layer is present, or Canvas ↔ 3D View when no camera layer exists, with a 3D cube icon, PlayBar 3D badge, and unified canvas zoom/pan restoration.
- **Signed Windows Auto-Updater (Ed25519):** Configured Open Motion's own Ed25519 release signing key in `DeskUpdateTrust.kt` and started publishing signed `update-manifest.json` + `update-manifest.json.sig` with every Windows release.
- **Regression Tests:** Added tests covering automatic `Particular` piece-mixing activation, unclipped shader pre-rasterization in 3D scenes, `cyclePreviewView`, and desktop HTTP `Origin`/`Referer` header forwarding.

### Fixed
- **3D Pre-Rasterized Shader Clipping (`Tiles`, `Audio Spectrum`, Glow, Blur, etc.):** Scoped `LocalWorldScope` (`gWorld = true`) during GPU 3D offscreen pre-rasterization in `styles.cpp` and matched `EffectRuntime::chain` built-in filter bounds in `effects.cpp`, eliminating left/top quadrant clipping in Normal View and Export; made wrapping-effect (`absent.tiles`, etc.) plane expansion proportional to scene/camera scale.
- **Automatic "Mix pieces with other layers" Sync for `Particular 3D`:** Adding or pasting `absent.particular` now automatically enables `depthOrder="true"` and `depthSort="piece"` (preserving manual per-layer `mixPieces="false"` opt-out and keeping pure 2D project defaults unchanged).
- **PC/Windows Alight Motion Link Import:** Enabled `-Dsun.net.http.allowRestrictedHeaders=true` in `pc/build.gradle.kts` and `Main.kt` and sent `Referer` alongside `Origin` in `ProjectLink.kt` so desktop JVM no longer strips the `Origin` header required by the resolver.

## [1.3.0] - 2026-12-29

### Added
- **Unified Cross-Platform Z24 GPU Depth Pipeline (`gpu3d`):** Added `shared/cpp/gpu3d.h` and `shared/cpp/gpu3d.cpp` supporting OpenGL ES 3.0 on Android (zero-copy Ganesh GL or offscreen EGL for Vulkan/Graphite) and OpenGL 3.3 Core on Windows (hidden WGL context with automatic rejection of OpenGL < 3.3 and software renderers), with MSAA step-down (`4x → 2x → 1x`), 48 MB plane cache cap, explicit depth range reset, and `Multiply` blend support.
- **Automated 3D Occlusion Regression Tests:** Added `ParticularOcclusionRulesTest` (Android XML/schema round-trip & legacy 2D defaults) and `ParticularOcclusionTest` (Desktop pixel-level suite covering opaque tilted planes, semi-transparent ray-plane depth, `Screen`/`Multiply` blending, `Glow`/`Blur` & `embedScene` pre-rasterization, `showSource`, and `depthOrder` parity).

### Changed
- **Ray-Plane Depth Bucketing & `Particular` `showSource`:** Pass 2 in `gpu3d.cpp` now intersects rays against tilted/semi-transparent/blended planes instead of sorting against a single `centerDepth` point; `SeenFlat` (`camera.cpp`) builds a splitter plane for `Particular` with `showSource = true`.
- **Per-Layer 3D Pre-Rasterization:** `CanGpu3dLayer` and `CanGpu3dStack` (`styles.cpp`) now pre-rasterize `embedScene`, `Repeat`, `spills` effects (Glow/Blur/Drop Shadow), `Multiply` blending, and same-plane clipping masks via `grabPremul` so complex layers remain in the 3D Z-buffer instead of forcing the entire group back to flat sorting.
- **3D View / Main Camera / Export Parity & CPU Fallback:** `effectiveDepthOrder` automatically activates when a scene contains `Particular 3D` while pure 2D legacy projects preserve their original layer order; `Mixable()` keeps `Particular` particles individually depth-sorted in the CPU `depth::Pass` fallback.

## [1.2.0] - 2026-12-29

### Added
- **Interactive Motion Path Overlay:** Editor preview draws a thin motion trajectory curve and draggable position keyframe dots for the selected layer (editor preview only, never exported).
- **Open Project Links from Text Selection:** Added `Intent.ACTION_PROCESS_TEXT` (`text/plain`) and broadened `pathPrefix` to `/am/share/`, plus a Settings shortcut to Android's "Open by default" links page.
- **Quick DaFont Search & Font Import on Missing Fonts:** Missing custom fonts in the import report dialog are now clickable to search and install from DaFont or pick a font file from the device.
- **Unit Tests:** Added `MotionPathTest` covering curve sampling, easing preservation, and keyframe dragging.

### Changed
- **Scatter Repeat Canvas-Space Radius:** Moved scatter offsets into canvas space (`c.outer`) so `radius` no longer shrinks by layer scale.
- **Radial Rays & Text Progress Parameters:** Added `innerRadius`, `outerRadius`, `feather`, `radialFeather`, `bendStrength`, `bendFrequency`, `bendPhase`, and `blendMode` to Radial Rays (clean-room SkSL), plus `cursor` and `blink` to Text Progress (`text.cpp`), mapped in `foreign.json` and translated across all 30+ locales.
- **Windows Setup Logo Fix:** Replaced `ID2D1Layer` clipping in `windows/setup/ui.cpp` with `ID2D1BitmapBrush`, added `HRESULT` logging, and added an `HICON` fallback from the embedded icon resource.

## [1.1.0] - 2026-12-29

### Added
- **Auto-DaFont Font Lookup on Import:** When importing shared project links or packages, Open Motion automatically checks Google Fonts first and then searches DaFont for missing custom fonts, downloading and installing matching `.ttf`/`.otf` files directly into `fonts/imported/`.
- **Offline Unit Tests:** Added `DaFontResolveTest` covering query generation, candidate ranking, zip entry selection, and `Importer` fallback behavior.

### Changed
- **Complete Windows, Strings & Help Rebranding:** Updated Windows About/Help titles, GPU notifications, MCP tool descriptions/errors, 30 locale `strings.xml` files, and all 9,579 in-app Help HTML pages from AbsentMotion to Open Motion (updating repo links to `Hada45/Open-Motion`).
- **Windows Help Bar:** Temporarily hid the "Open in browser" button (`R.string.desk_help_browser`) until the online Open Motion guide is ready.
- **Windows Updater Compatibility:** Updated `DeskUpdater` and `DeskUpdateInstall` to recognize `OpenMotion-*` release assets and `'Open Motion'` uninstall registry entries alongside legacy installs.

## [1.0.0] - 2026-12-29

First `1.0.0` native release of **Open Motion** for Android and Windows, based on
[AbsentMotion](https://github.com/Comett1225/AbsentMotion) v6.1.0 and licensed under GPLv3.

### Added
- **Particular 3D:** Procedural 3D particle system effect with 11 built-in presets, 8 shapes, box/sphere emitters, turbulence, velocity stretch, and per-particle glow.
- **Value & Speed Curve Editor:** Docked curve graph editor for X, Y, Z, and Rotation curves with interactive bezier handles and saved custom curves.
- **Dual-Source Community:** Browse presets, projects, effects, tools, and themes from both the Open Motion and AbsentMotion communities with source filter chips and link-only web submission forms (`submit.openmotionapp.my.id`).
- **Open Motion Link Resolver:** Pasted links, scanned images, and camera QR imports route directly through `resolver.openmotionapp.my.id` with no Firebase downloads.
- **Official Android Release Signing:** Signed with the permanent Open Motion release key (`RSA 4096`).

### Changed
- **Obsidian Cyan Studio UI & Soft Charcoal Timeline:** Refreshed visual palette, clean white playhead without a top cap, and slimmer continuous stereo L/R audio level meter.
- **Windows Installer:** Updated with the upright Open Motion logo, pulsing cyan installation halo, Obsidian Cyan theme, and fixed Start Menu shortcut & automatic launch (`OpenMotion.exe`).
- **Licensing:** Distributed under GPLv3 while retaining upstream Apache License 2.0 attribution and notices.

---

## Upstream AbsentMotion History

Versions below reflect the upstream AbsentMotion changelog prior to Open Motion `1.0.0`.

## [6.1.0]

### Added
- 3D view: Colored arrows, rings and handles on the selected layer. Drag an arrow to move it along X, Y or Z, a ring to turn it and a handle to scale it. The value shows while you drag.
- 3D view: A row of tools at the edge of the preview: From camera shows the project from its camera, Snap to steps moves in even steps, and Place on floor puts the layer on the floor.
- Light layers: Shadows, a switch for directional and point lights. It is off for every light until you turn it on. 3D models, 3D shapes, text, cut-outs and tilted layers then throw their real outline onto layers in 3D and onto 3D models, with Strength and Softness.
- Light layers: Photo, a new type that lights 3D models with the colors of a photo. Shiny materials reflect it. A 360° photo fits best.
- 3D Copies, a new effect that places copies of a layer side by side, above and behind each other in 3D, with distance, turn and mirror for every direction.
- Cube, Star Prism and Raster Extrude (3D Text): Rounded Edges, from sharp to fully round.
- Pitch and speed: Choose a Method. Music keeps chords and beats clean, Voice keeps voices natural, Classic is the sound from before and stays the default. It is in the Speed panel next to Keep Pitch, and in High Pitch, Low Pitch and Voice Filter.
- Layer menu: Extend end to playhead makes the selected layers last until the playhead. By [krutkrutaya](https://github.com/krutkrutaya).

### Changed
- Hollow Box starts like Alight Motion's: a closed box, seen from the front, with the layer on every side, inside and out. Hide a side or cut a hole into it under Front Side, Top Side and so on. The open box from before is there as the preset Open Box, and its settings are back when you set Style to Classic. Projects you already have keep their look.
- More Effects: Add effect is the last tile again. The Gold Motion pack moved in front of it, next to the other packs.

### Fixed
- Windows, Mac and Linux: After a single crash of the graphics driver, all drawing stayed on the processor until the next update, so the processor was at 100% and the graphics card did nothing. It now goes back to the graphics card on the next start, and only a second crash turns it off. The switch in Settings works at once and shows what draws.
- Android: Projects with many pictures no longer fill the memory. All pictures of a project used to stay in full size the whole time, up to gigabytes, and the app was closed. Now only the ones near the playhead are, the others wait as small versions and are back before they are needed. A project with 100 large photos needs 390 MB instead of 1.6 GB. Exports always use the full pictures and are sharper than before in such projects.
- Android: The preview of heavy projects needs far less memory. It was drawn in one piece, so the helper pictures of every layer existed at the same time. In a test with 60 layers it now needs 122 MB instead of 453 MB. This also cures a preview that stayed black in very heavy projects.
- Android: Exynos phones and others whose graphics chip has no memory of its own no longer pay for smooth edges with gigabytes. Every size of layer had its own set of helper surfaces of up to 180 MB, and Motion Blur, Tiles and Backdrop made many sizes. Edges are now smoothed without them, with finer steps than before. A test project with Motion Blur inside groups needs 0.5 GB instead of 1.7 GB, and its export took 6 instead of 27 seconds in the emulator. On phones this grew until the app was closed or the phone restarted.
- Android: When memory runs short, the app now notices within a tenth of a second, frees what it can and lowers the preview size for a while instead of being closed.
- Android: Phones whose Vulkan driver draws wrongly, like those with Adreno 735, stay with OpenGL. A single crash used to send them to Vulkan until the next update, with colored blocks in the picture.
- iPhone, iPad and Mac: Projects need far less graphics memory. Every effect kept the last large picture it had drawn until the project was closed. In one project from an iPad with 3 GB this alone held over 500 MB, and the app was closed by the system while exporting. Pictures stay exactly the same.
- iPhone and iPad: When memory gets short, exports slow down much less than before. They used to wait after every single layer, which took two to four times as long and saved nothing.
- iPhone and iPad: The app now uses less memory on devices with less memory, frees the preview's pictures before an export starts, and frees the export's when it ends.
- iPad in landscape: All fonts and Import Fonts open, and layers and projects can be named. When the keyboard came up, the editor switched to the phone layout and closed what was open.
- iPhone and iPad: Scrolling in the effects library is smoother. Moving pictures were unpacked on the thread that draws the screen.
- iPhone and iPad: Panels scroll when the finger starts on a ruler.
- iPhone, iPad and computers: Closing a project gives its graphics memory back at once. In a test with a heavy project about 920 MB stayed taken before, now it is about 180 MB.
- iPhone and iPad: The window for missing files stays open when it should.
- 3D view: Place on floor also works for upright flat layers. On tablets the level meter starts below the new tools, and on iPhone and iPad the preview next to the tools can be touched.
- Android: Projects find their pictures and videos again when several folders hold files of the same name. By [krutkrutaya](https://github.com/krutkrutaya).
- Android: Exports no longer lose the rest of a group that has a layer with Displacement Map, Copy Background, Glass or another effect that shows what is behind it. The preview was right, the exported video nearly empty.
- Groups turned in 3D: Layers with Motion Blur and cut-out pictures with a border no longer vanish while the group turns, and Displacement Map and Glass inside find what is behind them.
- Motion Blur follows a movement made with Raster Transform. Projects that have both now show the blur.
- Page Curl on groups, cut-out pictures and turned layers: no more holes in the page, and the shadow only lies beside the curl. Full pages look as before.
- 3D shapes: Repeat, Mirror, Texture Angle, Offset, Crop and Twirl work with Texture on Fit in older projects too, as in Alight Motion. Existing projects keep their look, except for a Heart whose texture settings had been changed.
- Import from Alight Motion: Inner step counts like MAX_ITER are no longer listed as settings that got lost.
- Tiles with Motion Blur: no more dark line at the edge of the preview while the layer moves.
- Turbulent Displace needs a quarter to a half less work with the same picture.
- Opening an effect shows its keyframes at once. The effect used to open on its first setting, so the marks of another animated setting stayed dim.
- Windows, Mac and Linux: Clicking the hex code under a color edits the hex code. It used to open the red value. Red, green, blue and alpha are on the color sliders tab as before.
- Android, Windows, Mac and Linux: Fill, Media accepts SVG files. They become a sharp picture with a transparent background.
- Android: The last row of buttons in the Speed panel (Reverse, Freeze Frame, Keep Pitch, Smooth) is no longer cut off on small phones.
- Bend starts at the pivot point when you have moved it, also in groups. Start at Pivot Point turns this off. Projects you already have keep their look.
- Windows, Mac and Linux: The app no longer crashes with a ConcurrentModificationException while it plays over a part with a green bar. The interface and the thread that loads those pictures could touch the same list at the same moment.
- Windows, Mac and Linux: Exports no longer stand still when the video decoder of a clip stops answering. Every picture of that clip used to wait 15 seconds, so the export stayed at one percentage and the remaining time only went up. The clip is opened again now, and if that doesn't help, the processor reads it. The processor also steps in for single pictures the graphics card can't read.
- Windows, Mac and Linux: Exports check for empty pictures. On some computers, mostly with older AMD graphics, an exported video was black at the start or all the way through wherever clips had no effects, although the preview was right. When the graphics card returns such an empty picture, the processor now draws it. Not covered yet: exports with Frame Interpolation or Motion Blur for the whole video.
- Windows, Mac and Linux: Clips that play faster than normal, for example at 3.4x, play smoothly. The picture stood still for a moment and then jumped. When a computer can't keep up, the picture keeps moving now instead of standing still.
- Moving through the timeline is much smoother in heavy projects. The preview gets lighter while you move and is sharp again as soon as you stop. Single steps stay sharp.
- Tracks timeline: a clip lands on the line where you drop it. When clips that follow each other shared a line, it landed further down and pushed other clips onto new lines.
- Android: The preview no longer jumps small into the top left corner for a moment when playback starts. This happened in the Compatible version and on phones that draw with OpenGL.
- Community effects now follow the lighter preview while playing. They were always worked out at full project size, so one heavy glow could bring playback down to 18 pictures per second. The same project now plays at 50 to 58 on the same phone. Pictures at full size and exports stay exactly the same.
- Android: The preview needs nearly 200 MB less graphics memory in heavy projects. 6.0 held on to memory that playing doesn't need. Exports still use it, because it makes them faster.

## [6.0.0]

### Added
- Edit from phone - open a project on the computer, choose File › Edit from phone, and scan the code with your phone (Import link or QR code › Edit computer project). One device edits at a time, and the other can take over. Both need the same Wi-Fi.
- AI apps (MCP) - on Windows, Mac and Linux an AI app can edit your projects if you turn it on in Settings › Playback. It is off by default. Based on a pull request by [krutkrutaya](https://github.com/krutkrutaya).
- iPhone and iPad: New app - rewritten in Swift with Apple's Liquid Glass on iOS 26 and newer, and a frosted look on older versions. Buttons and menus are where they were.
- iPhone and iPad: Swipe from the left edge goes back on every page.
- iPhone and iPad: VoiceOver reads the names of buttons, layers and panels, and says what is chosen.
- iPhone and iPad: Ask before using mobile data works on iPhone now.
- iPhone and iPad: Version history is there when a project cannot be opened.
- iPhone and iPad: Effect pack updates are shown when there is a newer version.
- iPhone and iPad: Text Physics works there now, with the same movement as on Android and computers.
- iPhone and iPad: Video Downloader in Tools saves videos, sounds and pictures from links, with a one-time 3 MB add-on.
- iPhone and iPad: Send to another device sends and receives projects over Wi-Fi.
- iPhone and iPad: Videos and GIFs folder and Sounds folder in Settings choose where exports are saved, and a shared project has Save in.
- iPhone and iPad: Create proxy in a video's menu makes a smaller copy for smoother editing. Exports still use the original. Make proxies of large videos in Settings does it by itself and is off at first.
- iPhone and iPad: Drop pictures, videos and links from other apps into the editor.
- iPhone and iPad: Classic bottom bar, a switch in Settings, brings back the bottom bar of 5.7.
- iPhone and iPad: Computer layout on iPad - with a keyboard or mouse connected, the editor and the home screen look and work like on a computer: preview, timeline and settings side by side, selecting several clips with a drag, and keyboard shortcuts.
- iPhone and iPad: Menu with File, Edit, View, Playback and Help in the iPad computer layout. Help › Keyboard shortcuts shows all keys and lets you change them.
- iPhone and iPad: Advanced controls in Transform, Stretch Timing for several clips and any background colour are in the iPad computer layout too.
- iPhone and iPad: Self-timer of 3 or 10 seconds in the camera.
- iPhone and iPad: Right-click in the iPad computer layout does what holding does.
- iPhone and iPad: More files open from the Files app: Final Cut, DaVinci Resolve, EDL, OpenTimelineIO, Lottie, Flash and Photoshop.
- Tracks timeline - clips that do not overlap share one line, like in a video editor. Choose Layers or Tracks for a new project, or later in the project settings under Advanced.
- Remove empty gaps closes the empty time between clips.
- Several clips added at once stand one after the other in a Tracks project.
- Named markers - hold a marker to name it, colour it or delete it.
- Markers From a MIDI File puts a marker on every note. Idea from [Schnitt](https://github.com/fleurdeur/Schnitt).
- Timeline row height - Normal, Tall or Extra tall.
- Solo hides all other layers, and a second time brings them back.
- Mute and Unmute several chosen layers at once.
- Hold Skip back or Skip forward to jump to the start or the end.
- Pinch out on a phone until the whole project fits on the screen.
- Show clip length in frames, a switch in Settings.
- Names on audio clips can be hidden in Settings, so the whole waveform shows.
- Photoshop files (.psd, .psb) with their layers, groups, masks and blend modes.
- Lottie animations (.json, .lottie), for example from After Effects.
- Timelines from Final Cut Pro (.fcpxml), DaVinci Resolve and Premiere (.edl, .otio).
- More video formats: Flash video (.flv), camera files (.mxf with XDCAM, DNxHD, AVC-Intra or XAVC), DVD files (.vob, .mpg), DV tapes (.dv), and CineForm, MagicYUV and HuffYUV videos.
- More sound formats: WavPack, TTA, Sony Wave64 and Sun AU (.wv, .tta, .w64, .au). On Android, open or share .wv, .tta and .w64 files to the app.
- Light & Shadow - put a lamp on the picture and drag it. The shadow of a cut-out falls to the other side and gets longer or shorter, on the floor or on a wall. You can choose the colour, the glow and a flicker, and put the light behind the subject.
- Audio React moves, turns, shakes or fades a layer with the volume, bass, mids or treble.
- Audio Spectrum draws bars, a line or a ring that dance to the sound. Community effects can use the sound too. Contributed by [Hada45](https://github.com/Hada45).
- 2D Bones - draw bones along an arm, leg or tail and bend the picture with them. Swing lets hair and tails move on their own, an idea from [Schnitt](https://github.com/fleurdeur/Schnitt).
- Gold Motion pack in More Effects: 86 effects such as gold foil, liquid chrome, crystal glass, holograms, a mirror corridor and anime flames. Inspired by Gold Motion and its creator, and written new for AbsentMotion.
- Popcorn, Flag Wave, Fisheye, Newsprint, Metaballs, Directional Echo and Quick Shake.
- 3D Book turns a group into a book: every layer is a page, also videos, and Page turns them with keyframes. 3D Phone, 3D Tablet and 3D Monitor show a layer on the screen of a device.
- Hollow Box has settings for each of its six sides: leave a side out, cut a square or round hole into it, keep only a square or circle of it, or move it outwards. Boxes from Alight Motion keep these settings.
- 3D shapes such as Box, Cube and Cylinder have more settings: Twirl for the picture on them, Orientation to tilt a shape that turns, and Repeat, Mirror, Angle, Offset and Crop now also with Fit.
- Raster Extrude has Width, Height, Interior for the colour of its sides, and Fade, which colours them towards the back.
- Larger GIFs on the timeline: up to 4096 x 4096 pixels, and long GIFs in Full HD or 4K. They are added faster and need less memory.
- Time Slice has an angle, a frame offset and soft edges, and works on plain video.
- Mirror has new modes that copy one side over or under the other. Contributed by [Hada45](https://github.com/Hada45).
- Animations - 10 new ones, most of them shakes, and a Handheld loop.
- Transitions - 12 new ones, such as Seamless Left, Seamless Zoom In, Card Turn and Impact Cut.
- Remove All Effects in the menu of the Effects panel.
- Stretch Segment has a Smoothness slider.
- Search by what an effect does - words like "trail" or "typing" find fitting effects.
- New effect pictures made with real photos and drawings, so you can see what an effect does.
- Auto reframe turns a wide video into a tall or square one that follows the subject.
- Extract Audio from videos with several sound tracks, for example game recordings with your microphone: choose which tracks you want, and each becomes its own layer.
- Fix with a brush - paint back what the AI cut-out took away, or paint away what it left. In videos the painted area follows the picture. It is in the Remove Background row of a layer's effects and in Cut-out Edge.
- Smooth Slowmo has a third choice, Quick (No AI): it works right away without a download. Two seconds of 1080p video at a quarter of the speed took about 10 seconds on a new phone. Standard and Pro are quicker on phones that work without the graphics chip.
- Split Voice and Music makes one layer with the voice and one with everything else.
- Depth Map makes a depth map, a heatmap or a 3D movement from a photo or video.
- Tools with their own AI model - a tool can offer a model to download. The app first shows its size, source and licence, and runs it on your device.
- Browse in the Media tab - a full-screen picker with albums, sorting, a video preview and Part to add.
- Mute videos when added, a switch in Settings.
- Use one picture for all missing pictures when media is missing.
- 3D view - turn the preview and look at the whole scene from any side. Based on a pull request by [Hada45](https://github.com/Hada45).
- Move, stretch and turn layers in the 3D view by dragging them or their dots. Tap a camera or a 3D model to choose it.
- Look at and Orbit around it for cameras. Based on a pull request by [Hada45](https://github.com/Hada45).
- Move along its own axes for turned and tilted layers. Based on a pull request by [Hada45](https://github.com/Hada45).
- Realistic materials for 3D models: metal, roughness, normal maps, glow and glass.
- Play the project while recording your voice, and the recording lands where you spoke.
- Beat Markers find the beats much more exactly, above all in phonk: right on the hit, with the right tempo and the first beat of every bar. Short clips and songs with live drums work too, and a talk gets no marks. It works offline.
- Even out loudness when exporting: brings the sound to −14 LUFS, the level TikTok and YouTube play at.
- 8D Audio, Harmony and Bass & Treble. Ideas from [krutkrutaya](https://github.com/krutkrutaya).
- Distortion makes a sound rough and loud, with Drive, Tone and Level.
- The Volume panel shows decibels.
- FLAC 24-bit export on computers.
- Adjust Text - sliders for weight, width and slant of variable fonts, with keyframes.
- Font previews show your own text, and the clock button next to the search lists the fonts you use most.
- Open fonts at the end of the font list: 49 free fonts to download. When DaFont does not answer or finds nothing, the search offers these and Google Fonts.
- More fonts on online-fonts.com - a button at the end of the font list opens the site in your browser.
- Spiral and Pill shapes.
- Bigger canvas in the drawing editor, a ring that shows the brush size, and smooth wheel zoom.
- Draw on Layer can paint past the edges of the layer.
- Shadows can go up to 500 % opacity.
- Delete all keyframes - hold the keyframe button.
- Save curve keeps your curves in a row above the graph. Idea from [Hada45](https://github.com/Hada45).
- Double-tap a speed curve to add a point.
- The Smooth switch is back in the speed curve, as you asked, and Smooth is a button in Speed › Normal again. It is also there while Remap is on. Smooth Slowmo stays in the AI tools.
- Curve editor - drag anywhere on the left or right side to move that handle. You no longer have to hit the dot.
- Group as frames puts each chosen layer on its own frame, to switch between them with keyframes.
- Frame pictures in the Frame panel, and named markers inside a group become parts that Loop or Play once.
- Folders for projects and assets - choose Move to folder in the menu of a project, or drag projects onto a folder on computers. They are part of your backups.
- Import link or QR code: hold the button, slide to an entry and let go to run it, like the three dots on a project.
- Recently deleted keeps deleted projects for 30 days. A restored project goes to the top of the list, dated today.
- Pin to top and Select in the project menu.
- Choose several projects on computers with Ctrl or Cmd and a click, or a whole row with Shift, and delete them together.
- From picture makes a new project in the size of a picture.
- Export only a range with Set in point and Set out point.
- Customize export menu - hide and reorder the cards. Also in Settings › Customization.
- Safe zones show where the buttons of video apps cover the picture.
- Copy frame as picture on computers.
- Background picture also on phones, and behind the timeline on computers.
- Colour picker - an eyedropper in the full picker.
- More themes - Select your theme has a new More page that shows every theme as a small picture. All your own themes are kept now, not just one, and you can import and delete them there. Light and Dark always stay.
- Themes can colour the keyframe diamonds.
- New first start - Select your theme shows the app as it looks on your device, and the pages fade into each other.
- Five more languages: English (United Kingdom), Portuguese (Portugal), Romanian, Tamil and Telugu.
- Always use the computer layout, a switch for tablets and iPads.
- TikTok and YouTube buttons at the bottom of the About page open the AbsentMotion pages there.
- Square cards for your projects: press the new button on Home, left of Sort by Date, to see projects, assets and folders as squares, two side by side on a phone. Press it again to go back to the list.

### Changed
- New effect pages - hold an effect in the library to see a big moving picture of it, its settings at a glance and more effects of the same kind. The picture fades out under the text while you scroll.
- Effect pictures loop without a jump, and many are drawn anew so you see at once what the effect does.
- Clip names on the timeline of phones and tablets have a dark ground, so you can read them on top of the pictures.
- Copies of a project get their own names: Copy, Copy 2, Copy 3.
- Smooth steps between screens: effect pages, the drawing screen and the text editor open and close with a short animation on phones and tablets.
- Updating inside the app on Android prepares the new version, so its first start is about a third faster.
- Lower processor use - after you moved through a video and stopped, the app kept the processor busy. Now it rests.
- Several videos at once on phones and tablets play much smoother. A test project with four videos on an older tablet went from 21 to 40 pictures a second.
- Many videos or effects at once on Mac play smoother. A test project with 60 clips on screen went from 32 to 51 pictures a second.
- 4K and HDR videos from phones on Windows and Linux play in real time, because the graphics card converts the colours. A test video on a small Windows PC went from 20 to 30 pictures a second, which is its full speed.
- H.265 (HEVC) videos on Windows play on the graphics card even without Microsoft's paid HEVC extension. Many phones and game recorders make such videos, and without the extension the processor had to decode them alone. A test project with such videos on a PC with an NVIDIA RTX 2060 went from 2 to 59 pictures a second.
- Jumping around in a video shows the new picture sooner on computers, iPhone and iPad.
- Many layers at once on Windows and Linux play smoother, because the next picture is drawn while the last one is still on its way. A test project with 60 clips on screen went from 37 to 45 pictures a second on a small Windows PC.
- Effect browser on computers needs about half as much processor time, and none while its window is in the back.
- Playing a project on Android needs less processor time: parts of the editor and pictures that did not change are no longer drawn again.
- Effects library on phones and tablets needs about a third less processor time.
- Transparent projects draw their checkerboard in one step instead of square by square.
- A paused project on Android hardly uses the processor any more.
- Light copies of big videos are made in the background with one or two processor cores instead of nearly all of them.
- Projects with many large pictures play smoothly on computers without pre-rendering first. A test project with 30 picture parts and two videos went from 1 to 29 pictures a second on a Windows laptop chip.
- Glow, blur, Electric Edges and nearly 200 other effects are quicker while you play, scrub or drag, most of all with Preview quality on Half or Quarter. A test project with Glow and Electric Edges on an older tablet went from 5 to 20 pictures a second. When you stop, you see the full picture, and exports stay the same.
- Pre-rendering and exporting such projects is much faster too. Pre-rendering a 6 second test project on a Mac took 3 seconds instead of 56.
- Dragging layers in big projects with many groups is smoother: about 20% more steps a second on an older tablet.
- Faster playback with moving Motion Blur, Zoom Blur, Repeat on groups and borders.
- Exports use less memory on all phones, so Android closes them less often. Partly contributed by [Hada45](https://github.com/Hada45).
- Exports with Motion Blur are many times faster. An edit with 17 videos went from 231 to 29 seconds on a new phone, and a shared Alight Motion project with 597 effects that took over half an hour is done in a minute and a half.
- Exports larger than the project are sharper: 3D thickness, copies and groups with a border are no longer drawn small and enlarged.
- Heavy projects with Tiles, Mirror and Copy Background export up to a third faster and need less memory, because effects only draw what can be seen. On phones and tablets with 4 GB of memory such projects are up to a third faster again.
- Zoom with a shake and Motion Blur no longer overloads the graphics chip. It could freeze or flicker the whole computer.
- Projects from Alight Motion look much closer to the original: shakes, easings, glows, tiles, stripes, dithering, text effects, blend of see-through layers, cuts that are exact to the frame, and all settings that a project from an iPhone leaves out.
- Importing from a link or QR code shows what is missing, such as fonts, before you open the project.
- Motion Blur blurs only the way the layer moves, like Alight Motion. A flash, a zoom inside Tiles or movement inside a group stays sharp now, also while the layer moves.
- Speed in steps of 0.01 - type it, or on phones hold the speed ruler and drag.
- Effect packs say how many effects you get, right at the top.
- Track Motion holds on much better: through fast movement, turns and things that pass in front. When the spot comes back into view, it finds it again.
- Older phones play videos smoother: heavy clips get a light copy more often, and a clip that is too heavy keeps moving instead of stopping.
- The first start after an install on Android 12 and older is about twice as fast.
- Play starts sooner in projects with many sounds.
- The home page and its import buttons fit small phones.
- HDR videos on iPhone, iPad and Mac play with much less processor time, because the graphics chip converts the colours.
- Tracking, stabilizing and face search read big videos faster.
- Big vector pictures with thousands of paths open quickly. Partly contributed by [krutkrutaya](https://github.com/krutkrutaya).
- Borders on pictures and groups are drawn faster and sharper.
- Motion Blur on zooms and turns shows while playing again, where the device is fast enough.
- Opening a project loads the pictures you see first ([Mandrusian](https://github.com/Mandrusian)) and covers the preview until the first frame is ready ([Hada45](https://github.com/Hada45)).
- Parent list shows small pictures of the layers.
- Sample pictures in My Presets and the Glitch tile are real photos now.
- Media tab opens with the album you used last.
- Add Effect on computers starts in the search field, so you can type right away.
- Camera, light and 3D model settings use the full height on tablets.
- 2D Collider fits itself to the picture and has dots to drag its size.
- iPad and tablets have trim and split beside the play bar.
- Settings on the home screen follow your finger when you pull them open or closed.
- Tools can add effects and sound effects, set the volume, and reach layers inside groups. They still ask for the same permission.
- Effect pages: the star is now beside the effect's name, + Standard Settings is the big button at the bottom, and the name and description are below the picture instead of on it.
- Drawing on tablets, iPads, computers and phones held sideways now has its tools at the sides, so the canvas is bigger. The button in the top bar brings the old panel back, and the app remembers it.
- iPads with a keyboard or mouse now open in the computer layout. Turn off Computer layout with a keyboard or mouse in Settings › Customization to keep the touch layout.
- Phones held sideways show the timeline beside the preview instead of under it, where it was cut off.
- Editing text on a phone held sideways: the text box is now beside the preview instead of under it, so the preview is about twice as big with the keyboard open.
- Renaming a project or layer on a phone keeps the preview at its size. The keyboard now covers the tools, which come back when you close it.
- Typing in a text setting of an effect on a phone hides the timeline until you close the keyboard, so the preview stays bigger.
- Phones held sideways: the tabs and sorting on the home screen scroll with the projects, which had no room before.
- Paste in the Media tab is half as high, with Browse under it.
- Access to only some photos: the pictures you picked now come first in the Media tab, and Choose More is behind them. Before, they were hidden to the right.
- Delete moves a project to Recently deleted first. Delete now there removes it for good.
- Current Frame as… on the export page now names its format, for example Current Frame as JPEG. The arrow beside it still opens the other formats.
- Holding Skip back or Skip forward jumps to the start or the end and no longer shows the name of the button.
- Shadow opacity no longer stops at 100 % when you drag it, because it goes up to 500 %.
- Beat Markers on Light start on the first beat of the bar now.
- Motion Blur looks different from 5.7: it blurs only the way a layer moves. For a blur of everything, also of effects that move, use Shutter Blur.
- Projects imported from Alight Motion earlier are read by the new rules too, so some of them look a bit different now, closer to Alight Motion.
- 3D view: a drag that starts on the chosen layer moves the layer now. Drag beside it, use two fingers or the wheel to look around.
- Clips on network drives on Windows (addresses that begin with \\\\server) count as missing in imported projects until you pick them once. A project file can no longer make the app contact a server on its own.
- iPhone and iPad: the bottom bar of the home screen is a floating glass bar now, with + inside it. Classic bottom bar in Settings brings back the bar of 5.7.
- iPhone and iPad: the font list has a Back button beside its menu button.
- iPad computer layout: the new menu button sits left of the search field on the home screen, so the field is a bit narrower, and right of the Exit button in the editor, so the project name starts a bit further right.
- iPhone and iPad: opening a video, picture or sound from another app now asks whether it goes into a new project or one you have.

### Fixed
- Hexagonal Prism, Star Prism and Heart: no more grainy speckles on the sides.
- Linux: the app gives memory back after each export. Several exports in a row used more and more of it.
- Playing no longer leaps ahead of the sound for a moment after pressing play on computers.
- 60 fps projects no longer show some pictures twice and skip others on 60 Hz screens.
- Edits with many short cuts no longer freeze again and again the first time you play them. The small pictures in the timeline now wait while the preview cannot keep up, and the next two clips are prepared instead of one.
- The light copy of a big video is now also made while the preview hangs on computers. Before, the app waited until you stopped playing, so the preview stayed stuck.
- Some H.265 (HEVC) videos no longer have slightly wrong colours on Windows and Linux when the processor decodes them.
- Videos that change midway, such as joined clips, calls and recordings of a window, play normally on computers, iPhone and iPad. The preview used to hang or stand still on Mac, iPhone and iPad, showed only a corner of the picture on Windows and could show broken pictures on Linux.
- Heavy projects on slower devices no longer freeze for a second or two each time you press play. A preview that falls far behind gets less sharp sooner, and the same project starts that way the next time.
- Effects with a position, an offset or a size in pixels look the same when you zoom into the preview or export larger than the project.
- Pictures on 3D models stay straight when the model is tilted, while playing and in exports.
- 3D models no longer miss parts or show parts that should be hidden.
- 3D models that stand on a floor or beside a wall are no longer covered by it.
- Tilted text with a shadow, a blend mode, Glow or Motion Blur keeps all its lines. Before, the far ones vanished.
- Groups inside a turned group no longer flicker, vanish or lose their border when something in them has a shadow or a stroke, and a tilted group with an effect is no longer cut off.
- 3D Scatter and 3D Fracture no longer jump in the first picture in which a camera turns.
- Layers with physics bones no longer get slower towards the end of the project.
- Text that bounces off a shape follows changes of that shape.
- Mac, iPhone and iPad: a video no longer shows a later frame for a moment when the graphics are busy, in the preview or in an export.
- Zooming far into layers with Motion Blur, for example with a null, no longer fills the memory until the app closes or the device hangs.
- Android 9: videos and sound no longer stop in the middle of a clip.
- A clip that your device cannot show at all now says so instead of staying black.
- A project that you open while the last one is still closing is shown at once.
- Videos with few full pictures, such as many AVI files, no longer lag when they are played backwards.
- Long menus can be scrolled, so every entry can be reached on phones held sideways and on tablets.
- Chroma Key and Color Key show their result after you pick a colour, and the big colour wheel picks from the clip and not from the keyed picture.
- Split into layers finds hair, clothes and other parts it used to leave in the background, and works on cut-out pictures.
- Bone dynamics no longer smooth a movement twice after Bake.
- Shadows above 100 % keep the opacity of their colour.
- Remove Object and Enhance work on pictures and videos from Alight Motion projects.
- The timeline stays on your layer after Split Voice and Music.
- Borders of groups reach around arrow ends.
- Gaussian Blur, Directional Blur, Edge Glow and Sharpen no longer draw a faded or bright edge where a layer hangs over the picture, and Long Shadow of a layer outside the picture is there again.
- Text Transform: a positive Alpha hides the letters outside the range.
- 3D camera: a floor or wall that reaches behind the camera is drawn whole, and a layer no longer vanishes while a part of it is still in front of the camera. Layers with Tiles, Mirror, Noise, Glitch and some other effects vanish as before, and an effect looks a little softer right in front of the camera.
- Small clips no longer show thin lines at a cropped edge.
- Small texts and flat layers can be dragged at their middle.
- Imported shakes with the older Oscillate effect go in the right direction. Across and up were swapped.
- Pasted moving layers stay where they were.
- A camera that looked at a deleted layer moves normally again.
- A clip with a speed curve opens on the Curve tab again.
- Taking Smooth Slowmo off a clip brings back its speed curve or remap.
- Changing the length of several transitions keeps the kind of each one.
- Muting several layers keeps their volume keyframes.
- The colour picker in the drawing editor changes the brush again after you choose another layer.
- Choosing a colour works when the picker is under the window's buttons on Windows.
- Text Physics: text lands on a shape you chose even when that shape is locked. It fell past it before.
- Volumetric Clouds and Noise Displace no longer show hard edges between blocks on some phones and tablets.
- Clips with Smooth Slowmo that you cut or moved keep showing their own part.
- Swiping an effect away always deletes it.
- Your zoom stays while you crop.
- A new effect opens at its name and first setting when the list was scrolled down.
- The preview of Try a Preset keeps its size after you typed a name.
- Undo calls a cut Split at playhead instead of adding a layer.
- The effects library no longer goes black or loses pictures for a moment when you come back to it or switch the category.
- The box for object tracking stays visible after you move through the video.
- The Text Physics button in the effect browser is greyed out on layers without text. Tapping it there did nothing.
- Fill Behind and Noise reduction look the same in the preview, zoomed in and in exports of another size.
- Sound no longer turns robotic or stutters with some files.
- Extract Audio and Trim on Android 11 no longer stop with "Nothing was made" when they keep the original sound of an MP4 or MOV file.
- Volume keyframes that jump no longer click.
- Projects with many sounds move more smoothly on computers.
- Sound plays on computers whose output needs another rate.
- Exports go on when one frame of a clip cannot be read.
- Laptops with two graphics chips use the right video encoder, and NVIDIA cards encode H.265 directly.
- Computer exports check more frames for black pictures.
- An export range that ends before it starts is pointed out before the export.
- Damaged old video files no longer hold up the app for a long time.
- Damaged H.264 files no longer freeze the app.
- Damaged HEVC videos no longer freeze the preview on Windows and Linux.
- Linux inside Windows (WSL): playing videos no longer crashes the app. The processor does the video work there now, so HEVC export is not available there.
- Mirrored clips from front cameras are no longer upside down.
- Long GIFs keep their whole length in the GIF tool.
- Exports no longer lose a big picture when the memory is tight.
- Exports keep their sound after you used Smooth Slowmo.
- Exporting MP3 no longer closes the app when a clip has broken sound.
- Exporting AV1 works in projects with one picture a second.
- Linux and Windows: some clicking or very loud sounds no longer close the app during an export.
- Files picked with From Files or the full-screen picker are added again after you used it in another project before. Until the next start of the app nothing happened.
- Light copies of videos are made again after you cleared them.
- Restore also brings back the version history.
- Tapping Restore twice no longer closes the app.
- The project list starts at the top when you switch between Projects and Assets.
- A big photo as home picture no longer uses too much memory.
- Damaged files and files made to do harm show a message instead of closing the app or using up all memory.
- Saving or importing a template says so when its folder cannot be made.
- Long names in buttons, tiles and captions are no longer cut off or torn apart, in all languages.
- Sending a project to another device can no longer be blocked by somebody else in the same Wi-Fi.
- Stop also works while a backup is uploading.
- Android: Strokes of the Soft, Airbrush, Pencil and Chalk brushes and of brushes you added are visible again on phones that draw with Vulkan, which most newer phones do.
- Android: Effects such as Linear Wipe, Cylinder Lens and Pixel Mosh from the Community packs no longer close the app on phones that draw with Vulkan. If the graphics chip refuses an effect, the app now carries on without closing.
- Android: The Compatible version no longer says that a new phone isn't made for Enhance, AI Smooth and other heavy features. On Android 13 and newer it only warns when the phone's graphics can't handle them.
- Android: The preview no longer goes black when you open or close Freehand Brush, or when you start or finish editing a text.
- Android: The screen no longer goes dark for a moment when you close a tool on the Tools page.
- Android: Stretch Timing for several clips is back on phones and tablets, as the last entry of More actions. It could not be reached there since 5.0.2.
- Android: In the computer layout, a second tap on a project opens it on touch screens.
- Android: The app no longer closes when Android gives it no computing time for many seconds, for example on a phone that is out of memory.
- Android: Phones with a faulty graphics driver switch to OpenGL again. This had stopped working in 5.6 and caused boxes, speckles and crashes.
- Android: The app no longer gives up on the light copy of a big video when the video decoders were busy a few times. On such a tablet a project with four videos played at 12 pictures a second instead of about 40.
- Android: Projects with text open several seconds faster on Android 10 and 11, where the app used to read every font of the phone first.
- Android: Phones with the Adreno 610 chip start with OpenGL.
- Android: Phones without Vulkan 1.1 can install the app again.
- Android: Smoothing works on phones whose video encoder refuses very high frame rates.
- Android: AI tools use the processor when the graphics chip draws a wrong picture.
- Android: Memory is freed when you open another project right after closing one.
- Android: Sharing a text file to the app works while it is open.
- Android: The background name in New Project is no longer cut off when the phone uses larger text.
- Android: Notes on the export page are no longer cut off when the phone uses larger text.
- Android: The side menu, the import buttons on the home screen, the tiles in the Media tab and the texts around a finished export are no longer cut off when the phone uses very large text.
- Android: A new project has its picture on the home page even when Android closed the app while you were in the editor.
- Android: Android 11 and older: exporting works again after a video with the same name was deleted by another app.
- Android: The picture no longer stands still for a moment right after you press play in a project with sound.
- Android: The editor follows at once when you turn a tablet.
- Android: Auto Captions on tablets shows the hint and Cancel after Select different source.
- Android: Smooth Slow-Mo in Tools names the folder the video was really saved in.
- iPhone and iPad: A Google font that could not be downloaded before is fetched the next time the project opens, instead of the text keeping a different font.
- iPhone and iPad: Exports go on after the app was in the background.
- iPhone and iPad: The preview has sound again and no longer pops.
- iPhone and iPad: The app no longer freezes when memory runs low.
- iPhone and iPad: The playhead moves even when the sound cannot start, for example during a call.
- iPhone and iPad: HEIC, AVIF and TIFF pictures from Files and from linked folders can be added.
- iPhone and iPad: Numbers are rounded the same way as on Android.
- iPhone and iPad: Pausing a voice recording really pauses it.
- iPhone and iPad: Compress, Trim, Merge and Extract Audio in Tools work. They stopped with an error before.
- iPhone and iPad: Version history, Collect media and Share preset in the menus do something now.
- iPhone and iPad: The keys for zooming and fitting the timeline work on iPad.
- iPhone and iPad: The export page shows the right time left.
- iPhone and iPad: The backup message says where the backup really is.
- iPhone and iPad: Tapping a template inside an open project now adds it. Before, nothing happened.
- iPhone and iPad: Earlier versions inside an open project now opens the list.
- iPhone and iPad: The weekly backup now really runs.
- iPhone and iPad: Sounds in a linked folder now show in the Audio tab.
- iPhone and iPad: Paste adds the layer you copied last, not an older picture from the clipboard.
- iPhone and iPad: After a crash, your unsaved changes are offered again.
- iPhone and iPad: A project with effects you don't have now says so when it opens.
- iPhone and iPad: The app can check for new versions, and asks first.
- iPhone and iPad: The tutorial shows where to pick an animation in the iPad computer layout.
- iPhone and iPad: The app now knows which video formats and sizes your device can export, and says so on the export page before you start.
- iPhone and iPad: playback pauses when you unplug headphones, instead of going on through the speaker.
- iPhone and iPad: a voice-over pauses when a call comes in or you switch apps, instead of running on without sound, and the screen no longer locks while you record.
- Computers: The app starts on Macs that refused it before.
- Computers: When the graphics driver crashes while drawing, the next start draws without the graphics card and says so, so you can keep editing. It is slower.
- Computers: Crash reports now say what was being drawn when the graphics driver crashed.
- Computers: Use the graphics card is now always in Settings › Playback, below the other switches.
- Computers: The lines between the areas of the window stop at their limits instead of sliding out of it and bouncing back.
- Computers: Intel Macs no longer close when you add media.
- Computers: Windows: large 10-bit H.264 videos, for example 3840x1600, no longer close the app.
- Computers: Windows: updating works when your account name has a curly apostrophe.
- Computers: An exported XML file no longer contains your account name.
- Computers: Compress, Merge and Reverse: Cancel works and the progress moves on while nothing changes in the video.
- Computers: Stopping a tool really stops it, also in the middle of a long calculation.
- Computers: Windows and Linux: small clips without colour information keep their colours in light and compressed copies.
- Computers: Linux: camera recordings keep their brightness and colours.
- Computers: Linux: the picture no longer runs ahead of the sound after you jump or change the speed while playing.
- Computers: Windows: updating no longer stops because files are in use, and the setup also installs when Windows refuses to rename the program folder.
- Right-to-left languages: What's new is in English and now reads from left to right.
- Right-to-left languages: The floating tool panel and the menu in Split into layers follow your finger.
- Right-to-left languages: Layer pictures and menus in the timeline sit where they belong.
- Right-to-left languages: The dots of 2D Collider sit on its outline.

## [5.7.1]

### Added
- Time Remapping, Normal: speed keyframes. Tap the keyframe button, move the playhead and change the speed; the clip ramps between keyframes. On a speed curve the ruler changes the speed at the playhead.
- Layer menu: Ignore Camera keeps a layer fixed on screen while the camera moves.
- Android, Settings > Customization: switch to turn the computer layout off.

### Changed
- Adding a big video no longer waits for its copy into the project: the clip shows at once and switches to the copy when it is ready.
- Imported XML projects made on the same phone find their gallery media.
- Android: timeline thumbnails of long videos show faster.
- Computers: the first project after starting shows sooner, and opening a project loads the clips under the playhead first.
- Android: crash logs include graphics memory.

### Fixed
- Playback with Motion Blur on zooming, turning and glowing layers draws the blur once per frame again (5.6.3 speed); paused frames and exports keep the full blur.
- Playback no longer slows down when the preview is bigger than the project; effects turn sharp on pause.
- Animated 3D models, 9 or more Text Physics layers and Palette Map, Retro Dither or ASCII edits no longer slow playback or editing; Text Physics plays faster on computers.
- Tiles with a very high Crop shows smooth tiles instead of a noisy texture.
- Tiles no longer shows thin dark lines between tiles on a turned or swinging layer.
- GIF exports play in the export preview on computers, and GIFs above 50 fps play at the right speed.
- Android: video clips no longer freeze or stutter while playing.
- Android: reversed clips no longer flash or skip frames, and export faster.
- Android: exports with Tiles and Motion Blur use much less graphics memory on phones under 6 GB.
- Android: phones low on memory no longer freeze every 15 seconds; 6 GB phones get their full graphics memory again; OpenGL phones no longer skip preview frames.
- Android: a pen no longer switches a tablet to the computer layout.
- Computers: the error box names the problem instead of saying Unknown error.

### Removed
- Tools: Add from file. Get tools from Community.

## [5.7.0]

I want to make 6.0 a big update. Because of this, there will be 1 single patch for 5.7, with there being a week delay before it reaches the 6.0 update. There will be no 5.8. I hope everyone enjoys this version and reports back any bugs in the <ins>[Discord](https://discord.gg/absentmotion)</ins>, or on the <ins>[Form](https://forms.gle/6bY8KBPMKc2iUypV6)</ins>.

Join the Discord here if you have any recommendations for the 6.0 update or bugs you've found! [discord.gg/absentmotion](https://discord.gg/absentmotion)

### Added
- Text Physics effect: letters fall onto the screen edges (default), a floor or a chosen layer and break apart, with gravity, direction, bounce, rotation, scatter force, friction and fade out. Built on physics code by [skybord32222](https://github.com/skybord32222/AbsentMotion) (dyn4j 5.0.2).
- 2D Collider now also works as a wall for Text Physics.
- Recording: pause and resume, redo, and after finishing a Play button with a seek bar to hear the take.
- Paste Style options like Alight: tap Paste Style to paste with the current choices, or open the seven toggles (Color & Fill, Border & Shadow, Blending & Opacity, Move & Transform, Edit Text, Effects, Speed); turned-off toggles stay off until a new copy. Based on the selective Paste Style work by [dexkaua](https://github.com/dexkaua).
- Hot Color colour wheel like Alight's.
- Emoji Style: Custom, using your own emoji font file.
- Android: computer layout and shortcuts with a hardware keyboard or mouse.
- Downloads and imports continue in the background with a progress notification.
- Editor settings, Advanced: Timeline auto-scroll on or off.
- Looping previews for the newest effects.

### Changed
- Colour wheels move relative to the drag, slower, instead of jumping to the finger.
- Oscillate sliders drag like Alight's.
- Effect packs (.abmfx) can hold up to 200 effects instead of 20.
- Effect rows keep the effect name still while opening and closing.
- The New effects category label is animated.
- Shortcuts accept the mouse wheel with any modifier, and Ctrl on Mac.
- Time Remap played backwards uses a preview copy so every frame shows.
- Faster export with AI effects.
- Signed tools can be added from a file again.
- Timeline previous/next keyframe buttons removed.
- iOS release builds no longer include sample projects.

### Fixed
- Keyframes on the first frame of a split or trimmed clip hold their value.
- Trim start and Trim end icons point the right way.
- Moving a keyframe no longer deletes neighbouring keyframes.
- Pivot on a still layer no longer adds Position keyframes.
- The Presets tab lines up with the Projects and Assets tabs.
- Size values stay right when jumping between keyframes.
- Optical flow exports keep their bitrate per frame.
- Android export check catches black video.
- Volume changes ramp instead of clicking; Underwater preset without the resonant peak.
- Desktop video decoders retire off the render thread.
- Preview quality drops sooner on 15-24 fps projects.
- Less memory on big SVG/XML projects; Android frees caches on project close and low memory.
- XML import relinks media by title and file type; Missing media Find on device; Collect media reports missing files.
- Displacement Map (Layer Below) inside groups with other effects.
- Bend no longer wraps at 180 degrees.
- Tile scale up to 20.
- 3D model depth sort no longer corrupts split planes.
- Effects reorder by drag in the desktop side rail.
- Keyframes dragged onto a frame land on its start, not half a frame late.
- Windows: a lone Alt press no longer enters menu mode and blocks Ctrl/Shift wheel.
- Speed curve Reset no longer erases a custom curve.
- A failed export no longer deletes an existing file with the same name.
- 6 GB phones use the low-memory export path.
- Computers no longer keep a broken export as finished.
- Compress no longer overwrites earlier results with the same name.
- Volume dips between keyframes go silent.
- No empty frame between Alight-imported clips.
- Reversed clips no longer repeat an old frame where a frame is missing.
- Clearer message for a video without a picture track.
- Version restore stops if the project could not be saved first.
- Opening a project link on a computer no longer skips unsaved changes.
- Tiles edge lines on large layers.
- Stabilize results no longer land on the wrong effect.
- Cancelled freehand strokes are no longer drawn.
- Flattening a group keeps its tilt.
- Brush import skips a broken brush instead of failing.
- Frame preview crash after the editor closes.
- Smooth Slowmo: Back while applying no longer deletes the file in use.
- Computer home keeps Settings visible in narrow windows.
- Windows: uninstall no longer deletes user files when the install list cannot be read.
- Many smaller fixes from a full code review.

## [5.6.5]

### Added
- Home: Presets tab next to Assets, listing every preset, with a picture or video picker at the top that previews all presets on it, Back up presets (one .absbackup file with only presets) and Load presets (a presets backup, a full backup or one preset file).
- Try a Preset: theme-coloured Apply button and Load presets beside Save preset.
- Editor settings: Advanced section with Preview Quality, including Auto, which lowers the preview while frames take too long and returns to full when it keeps up or the view is still.
- Inside a group, Export becomes Export Group and exports only that group (group name as file name, unused media left out).
- Time Slice effect (slit-scan) for video, pictures, text and shapes.
- Timeline: previous/next keyframe buttons, keyframe position readout, filled active keyframe; phone clip end arrows and J/K on computers jump between keyframes.
- Media Missing: Don't show again for each project.
- Computers: drag effects into a new order with the mouse.

### Changed
- Searching Radial Blur finds Zoom Blur.
- Paste Style works with several layers selected.

### Fixed
- Smooth Slowmo, Remove Background (video), Enhance and Remove Object process only the trimmed part of a cut clip; Smooth Slowmo's Before preview plays only that part.
- Android playback holds a decoded video frame until the playhead reaches it, so the next shot of a cut clip no longer flashes at its end.
- Motion blur shows during playback on rotating and scaling layers and on layers with Glow and other effects that read what is behind them.
- Groups: inner layers extend when a group is trimmed longer, and the main project preview syncs when leaving a group. Contributed by [Mandrusian](https://github.com/Mandrusian) (#150).
- Windows: exports no longer fail with error 5 when the finished file cannot be renamed; it is copied instead.
- Custom effects using the old sample() call run again.
- Linux: hardware video encoders are probed in a child process, so a crashing driver no longer freezes the app. Contributed by [sanzydev](https://github.com/sanzydev) (#146, #143).

### Removed
- Settings > Advanced (computers: Settings > Updates): the Allow unsigned tools switch. To try a tool you made, use AbsentMotion Tester, a separate app with unsigned tools allowed, from [AbsentMotion-Testing](https://github.com/Comett1225/AbsentMotion-Testing/releases).

## [5.6.4]

### Added
- DaFont search in the font browser: preview cards with author and licence, Add downloads and imports the zip, Added picks the font, a Top list when the search is empty, and Open on dafont.com as a fallback.
- Speed > Remap: Time Remapping graph (source time over the clip; drag points in time and value; add or delete points; Normal, Reverse and Scrub presets).
- Missing media dialog lists each missing file once by name with how many layers use it; Replace fixes every layer whose missing file has that name in one undo step, and Swap media file on a missing layer does the same.
- Settings > Advanced (computers: Settings > Updates): Allow unsigned tools, which asks first; Tools then shows Add from file and unsigned tools run.
- Rotation dial shows full turns, fills the ring past 360 degrees and snaps to 45 degrees with a haptic tick; Legacy rotation dial setting. Contributed by [Mandrusian](https://github.com/Mandrusian) (#139).

### Changed
- Effects render at the real zoom when the canvas is scaled up (preview past 100%, exports larger than the project): 172 of 251 effects, with pixel-size settings scaled so the look matches 100%; noise, grain, 1-pixel-step and history effects, layers in groups and layers on a 3D camera plane keep the stretched path.
- Unsigned tools use the same package limits as signed ones (no 2 MB cap); unsigned tools with the switch off say they are not signed instead of changed.
- Copy Background after Flip records the layer with tight bounds instead of a canvas-sized margin (heavy Alight arrow packs export about 1.4x faster on computers, same look).
- Computers: the sound buffer grows when playback runs dry, from 39 ms up to 8192 samples, keeping the playback position.

### Fixed
- Computer exports with Flow smoothing no longer fail with "Required value was null" when a frame can't be read.
- Computers: preview sound tries other sound devices when the default line won't open.
- Fast volume keyframes (Bounce) inside one export block keep their shape.
- Android export: after an encoder failure the retry also copies frames through buffers; the codec error no longer blames other apps (#142).
- Text Spacing with keyframed letter spacing is no longer rounded to whole pixels in pixel layout.
- Layers whose only effects are Crop without Feather are drawn directly, so they stay sharp when zoomed.
- Shadow on masked Copy Background text follows the letters.
- Tiles and Tile have no seam lines at Half and Quarter preview.
- 3D models are depth-sorted so tilted models keep the right parts in front (#141).
- iPad with a hardware keyboard: typing in search and text fields no longer triggers editor shortcuts.

## [5.6.3]

### Added
- Six effects: Volumetric Clouds (3D raymarch at reduced resolution with Quality and Resolution choices; Alight's Volumetric Clouds now imports to it with camera, density and fill), Sprite Corruption, Code Disintegration, Pixel Sort (conditional sorting of real pixels by brightness, hue or saturation, native), Bitwise Corruption and Vaporize (Dust and Lines).
- Move pad: optional XYZ rotation mode (position X/Y/Z and rotation X/Y/Z on one pad, keypad entry, keyframe target per axis), switched on from the pad's menu. Contributed by [Hada45](https://github.com/Hada45) (#134).
- Path points of pen-tool shapes take per-keyframe easing (the existing e= attribute) with the graph on phones, tablets and computers.

### Changed
- Desktop memory: closing a project frees the GPU cache, preview surface and the engine's frame, mask, trail and datamosh lists; the Java heap has a soft limit of one eighth of RAM; Macs with 8 GB or less keep a 256 MB GPU cache and 192 MB of motion-trail frames.
- Selection outline and handles shrink on objects under 120 reference pixels (down to 45%; touch areas unchanged); graph control points are drawn smaller.
- Side handles of rounded rectangles change the size property instead of scale, so corners stay round; corner handles still scale.
- Playback lowers preview resolution only downwards while playing (fresh frames only, reset on stop); on Android with Vulkan, frames drawn before a surface resize finishes are placed at the right scale.

### Fixed
- Windows: FFamp retries the finished-file rename for up to 10 s when antivirus, OneDrive or Explorer holds the file, and the app's own final move does the same; output write errors name the failed step and the system error.
- Desktop export: a failed direct read is redrawn (then drawn on the processor) instead of failing with "Frame 0 could not be drawn"; a result that does not look like the drawn frames is exported again with direct reads before other encoders are tried.
- iOS export: the stall check sees native work, the screen stays awake during export, a late continued-processing task completes at once, and the task registers only when Info.plist permits the bundle's identifier (re-signed copies).
- iOS: .absbackup is a declared type and */* pickers allow public.data, so Recover from backup can select the file.
- Copy Background layers with Mask To Layer, Effects Reach Outside and a blend mode clear the whole blended layer before drawing, so Add or Screen no longer adds the whole picture again (stacked Alight CC presets went white).
- Imported Alight effects (locallyApplied="true") are no longer dimmed in the effects list; Hexagon Array uses the effect scale for its cell size; Electric Edges and Hexagon Array imports get Alight's defaults for omitted properties.
- Community XML presets and stored presets are migrated, so foreign text-transform effects apply; multi-layer presets pick the matching layer with effects; "Preset applied" is not shown when the edit was refused.
- Background removal: far, faint haze goes to zero in the cut-out clean step, and the Absent BG matte gets the same cleanup and a low-alpha floor, on every platform.
- 3D models: triangles crossing the near plane are clipped instead of dropped, bounds include the crossing points, layers are culled only when fully behind the camera, mirroring counts negative size and a flipped canvas, and skinned glTF winding is decided per vertex.
- Bone Dynamics: single-key bones are no longer treated as driven, Live follows layer motion, Bake works a second time, the sheet uses saved Live settings and any keyed axis and shows the bone's name.
- Wide layout: the rail's keyframe and graph buttons use the layer at the playhead, so the graph button no longer jumps back to the first segment.
- Swap media: a video whose old trim starts after the new clip's end drops the trim, so the new video plays.
- Android pre-render no longer frees and cancels itself through the export setup.
- Android: AI frame interpolation rejects NaN or infinite model output and falls back to optical flow (black blocks in Smooth Slowmo).

## [5.6.2]

### Added
- 2D Sprite Controller effect: sprite states for standing and walking in four or two directions, a controller page with a joystick, Record writes position keyframes for the recorded range at walk, run or sprint speed with a short ramp; arrow keys, WASD and Shift on computers; the state follows the movement. Recorded keyframes carry gen="sprite"; recording again replaces the controller and other keyframes in the recorded range, and an older controller take that ran past the stop point is moved to continue from the new end. The controller page has a time bar with a scrubber that marks recorded parts, a drag handle that resizes the joystick area or hides it completely (tap to toggle), and a pixel-style thumbstick. Four-direction walking picks the side walk on diagonals and up/down only when vertical speed is over 1.25 times the sideways speed.
- 2D Collider effect: square, triangle or circle walls on any layer (nulls included) that a steered character slides along; the outline shows only in the editor.
- Transparent background export: WebM with VP9 alpha (alpha stream in BlockAdditions) and MOV with ProRes 4444, using FFamp's new ProRes 4444 encoder; software encoders first; ProRes on 64-bit Android phones.

### Changed
- Community: the section bar wraps to two rows of three when one row would shrink the names (phones); computers keep one row up to 640 dp wide.
- Desktop: media dropped onto a timeline row is placed at that row in the layer stack (one undo step), with a line showing where it will land.
- Pack effects in categories: a pack's page has a three-dots menu that shows the whole pack, or one of its categories, inside the built-in effect categories, each pack in its own titled section after the built-in effects; an added effect's Show in places just that effect in its pack's section; the built-in effects no longer sit under a Default heading.
- Community has a Themes tab: theme cards drawn from the theme's colours, Apply installs it as the custom theme; theme files are checked with the same parser as Import theme and limited to 64 KB. The submission form takes themes.
- Reduce Noise: a Quality / Fast choice (Fast splits the clip across up to 8 cores with a 2 s warm-up per piece, Quality keeps the single-pass result), and only the clip's used range plus 1 s on each side is decoded and cleaned.

### Fixed
- Bend stopped bending at a curvature of 2 / the layer's short side (about 115 to 145° depending on the picture shape) and at ±180°; it now bends up to ±360° and the curled end wraps past the start, matching Alight on pictures (Tune Head and Tune Tail have no effect on pictures in Alight either).
- Pasting effects onto null and camera layers did nothing.
- Raster Extrude in its Alight-matched style (used by imported Alight Extrude) drew no side walls for shapes, text and cut-outs; it now marches through transparent pixels to find the outline.
- ProRes 4444 alpha was dropped on Android import.
- Swap media file kept a picture fill when the new file was a video (it showed one still frame), and a video fill when the new file was a picture.

## [5.6.1]

### Changed
- More Effects gets one AE pack tile that installs AE Studio, AE Compositor and AE Classic together and places their effects inside a single AE folder; added official packs get a folder named after the pack.
- Rebuilt Beat Markers on SuperFlux onset detection and librosa-style dynamic programming beat tracking for much better accuracy across genres, drops, tempo changes and long audio.
- Beat Markers sheet redesigned: a scrolling waveform with Play, Add beat / Delete beat at the playhead and Auto-generate with a Light to Intense slider; Frequencies, Mode, Sensitivity and Clear are removed from it (Beat Link keeps the first three).
- Beat Markers sheet: markers stay on the beat instead of slipping onto the offbeat, each step from Light to Intense keeps the markers of the step below, new ½×, 2× and Shift buttons halve, double or move the beats by half a beat, markers you add or delete stay when the slider moves, and noise or speech no longer gets a tempo.
- Computers: Beat Markers and Beat Link are in the Edit menu and the clip right-click menu.
- Settings > Editor > Show More Effects in categories: downloaded pack effects also appear in their effect category, under a heading per pack, with the built-in effects under Default.
- The Page Curl effect picture curls up and back down instead of jumping back to the start.
- The Object Tracking effect picture is a real clip (public domain) followed by the app's own tracker, replacing the drawn cartoon.
- Drag past the screen edge (Settings > Editor) is available on Linux X11 sessions; it stays hidden on Wayland, where apps cannot move the pointer.

### Fixed
- Computers: a canvas click no longer clears focus while the text panel is open, so typing in a text layer after clicking or dragging it on the canvas stays in the text box instead of running single-key shortcuts (#128).
- Linux: a reused audio line that returns 0 from write after Pause is started and the write retried, so playback no longer goes silent on every other Play (#126, #127). Contributed by [sanzydev](https://github.com/sanzydev).
- Music no longer ducks under an overlapping sound effect: the master limiter that lowered the whole mix above -1 dBFS is removed, clips add at their own volume and only peaks past full scale are clipped (preview and export).
- Phones with less memory no longer default to a Half/Quarter preview (the lighter preview defaults stay on computers); weak-phone preview copies, cache and audio settings are kept.
- Beat Link keeps Cancel and Apply pinned below its scrolling settings.
- Remove Background (video) processes at least one frame, so freeze frames work on computers and iPhone.
- Captions sheet loads its preview font in the background.
- Computer exports: a blank decoded frame against a drawn frame now fails the after-export check (next encoder, then software), and a blank GPU readback restarts the export reading frames directly.
- Computers and iPhone: Reverse checks free space first; Smooth Slowmo shows why Apply to clip failed.
- Computers: the Export button in the video export dialog stays visible at narrow window widths and long translations instead of being clipped off to the right.
- Beat Markers and Beat Link: clearing beat markers keeps manual bookmarks, unlinking removes beat keys across split targets without erasing pre-existing markers, duplicating a Beat Link source together with its target links the copies, the sheets no longer re-read the audio after an edit that does not change the sound, and Beat Link markers land on the same frames as Beat Markers.
- iPhone & iPad: enabled synchronization locks across synced desktop standins to prevent export-cancel native handle crashes, eliminated full-resolution intermediate copies in photo and thumbnail decoding, wired thermal state monitoring, fixed audio interruption teardown races, paused Metal rendering cleanly when backgrounded during export or playback, fixed low-memory headroom detection, and hid unsupported export-folder picker rows.
- Tablets: sliding between categories on the Add panel's side rail no longer vibrates when Vibration is off.
- Tablets and phones: mouse wheel scrubbing on the timeline settles in the right place.
- iPhone & iPad: big photos, QR scans from pictures and pasted pictures are decoded at a smaller size so they no longer close the app; a memory warning frees the preview cache; picking many HEIC photos at once uses much less memory; Smooth Slowmo keeps fewer full-size frames.
- Memory: the large picture on a Community item page is capped at 1600 px; the Higher precision captions model is only offered on devices with 5 GB of memory or more; 3D models too big for the free memory are refused before loading; restoring a backup no longer holds projects already on the device in memory; Split into layers caps its undo history at 64 MB; deleting a project with many saved versions uses much less memory.
- iPhone & iPad: the Media tab no longer crashes when a folder and one of its subfolders are both linked; a project whose last save failed stays open with Try Again; unsaved changes are offered back after an unexpected close; a project that cannot be opened shows a message; emoji are saved correctly; backups with files over 4 GB are written correctly and restored projects keep their dates; pictures that fail to copy are no longer added and lost a day later.
- iPhone & iPad: playback stops for calls, Siri and alarms and when the app goes to the background; the screen stays on during playback and long tool jobs; Help opens in the right language for Portuguese (Brazil), Spanish (Spain) and Chinese; Copy in Crash logs works and crash logs are written; an export is no longer cancelled when iOS ends the background time and carries on when the app returns; iCloud photos that stop downloading no longer stall the preview; Text to Speech can no longer wait forever and says when there are no offline voices; iPad uses one window; files opened from other apps no longer pile up in Documents; sharing an export whose file was moved shows a message; sharing more than 500 pictures says where they are saved; missing media is no longer relinked to an unrelated photo; the sample projects retry next start if they cannot be copied; startup no longer waits on linked folders; downloads are read as they arrive; the Graphics setting and Send to another device, which iOS cannot use, are hidden.
- Exports: an export is no longer stopped as stalled after the device sleeps or while it waits in the background; on computers and iPhone an export that hangs no longer leaves its unfinished file behind; the GIF and Image Sequence size estimates no longer try sizes too big for memory.
- Beat Link: unlinking or re-applying one target keeps other targets' beat keys, split or duplicated sources no longer keep stray links, the target row shows every layer and keeps your choice, and picking beats no longer slows the sliders; Beat Markers in a clip's first partial frame can be cleared.
- Editing: Extract Audio keeps Keep pitch; Text Blips no longer rebuild endlessly after a failed sound; splitting a base layer keeps its clipping masks in time; clip speeds stay in the range playback supports; Loop on very large animations no longer freezes the editor; recorded pivot moves only change the recorded span; the Easing pause slider reaches 85%; hold-then-drag fine mode works in the Move and Pivot pads on computers.
- Tools and files: a failed custom tool install or Theme Maker save shows a message instead of closing the app; custom tools can no longer save runnable files; Theme Maker keeps per-device colours; FLA imports with fractional frame rates stay in sync with their sound; font zips that fail partway list the fonts that were added; the AE pack page's effect count is translated.
- Computers: Windows setup never deletes your own files when the install folder links to another drive, puts the Apps entry and shortcut back if it fails while replacing an older MSI install, and no longer takes a double click as a choice on the next screen; files with non-English names open from Explorer on drives without short file names; settings fall back to their backup copy; Swap media file opens the right picker; closing the camera while it starts stops it; the effect ruler stops at its limits; Help links open at the right heading; Show in Explorer works with commas in the path on Windows.
- Android: Add Media, Files and Add Sound keep working after text is shared into the app; an old Alight link no longer opens its dialog again when the screen is recreated.
- Video files: 1080i H.264 videos in MP4 and MOV open much faster; MPEG-2, AC-3 and H.264 film grain decoding fixes; VP9 and AV1 no longer close the app on older iOS versions; iPhone exports recover after the app comes back from the background; NVIDIA hardware encoding uses the NVIDIA card on laptops with two graphics chips and needs driver 12.2 or newer; Windows AAC audio that changes format at the start plays correctly.

## [5.6.0]

### Added
- Smooth Slowmo - smooth AI slow motion from any clip: 0.5x to 0.1x, at 30, 60 or 120 fps, with a Standard or Pro model. Pick part of the clip and compare before and after. It replaces the old Smooth clip switch.
- Split into layers - AI finds the parts of a picture and puts each on its own layer. Hold a part to touch it up with an Add and Erase brush.
- Remove Background - a new Standard model cuts out people, anime and cars much more cleanly. It downloads 17 MB once.
- Reduce Noise - a new AI model (DPDFNet) gives clearer speech with less noise left behind.
- Captions - choose the spoken language from 31 languages.
- Dozens of new animations - In, Out and Loop animations with blur, glow, glitch and shake, sorted into categories including the new Aggressive, Glitch and 3D, with twitch shakes and a photo for each kind.
- Transitions - new transitions and a picker with categories: Basic, Slide, Wipe, Zoom & Spin, Blur, Light & Colour, Shake and Glitch.
- Beat Markers - rebuilt with a live waveform, BPM, Beats or Hits, bass, mid or high, and a sensitivity slider. Works on videos too.
- Beat Link - rebuilt: link beats to Size, Shake, Rotate or Flash, several at once, with Unlink all.
- Loop controls for cyclic easing - Repeat, Ping-pong, Alternate and a Pause, in one row that folds away.
- Quick Effects - on computers, Shift+Space opens a search to add any effect or AI tool.
- Volume up to 500% - 100% sits in the middle of the slider.
- Cube - works and looks like Alight Motion's Cube, with its light and shading settings.
- Assets - take a picture or gradient fill, and Edit Group opens them to change what is inside.
- Frame Grab is built into a project's Tools: copy or save the frame at the playhead at full size.
- Customize tools - choose and order the tools in a project, in Settings › Customization.
- Snapping in the timeline - turn snapping off in Settings › Editor.
- The preview shows a spinner while a paused frame is still drawing. Contributed by [krutkrutaya](https://github.com/krutkrutaya).
- Paste in the Media tab of the add menu adds a copied picture, GIF, video or link as a layer.
- Computers: mouse side buttons slide the timeline, Ctrl+Shift+D splits (Ctrl+B still works), T, R, S, L, G and P open the Transform tabs, plus about 30 more shortcuts you can assign.
- Object Tracking - drag a box around a cartoon or anime character, a car or anything else, and the video keeps it in frame, like Face Tracking.
- Bass Boost audio effect, with Amount and Frequency.
- Light Sweep gets Speed and Position: set Speed to 0 to place the light anywhere.
- Hold the frame arrows in Object Tracking, Face Tracking and Track Motion to play at normal speed; tap to step one frame.
- Three new official effect packs in More Effects: AE Studio (247 effects), AE Compositor (147) and AE Classic (69), built from an effect list by [krutkrutaya](https://github.com/krutkrutaya).
- Tutorials - new Keyframes and Shakes tutorials in Settings › Tutorials.
- Import from link or QR code - paste a link, scan QR codes from up to 10 pictures in Photos, Files or the camera, or paste a picture with QR codes, then watch the import and Open it. Only Alight links paste on their own.
- Custom tools can bring sounds, open as a small window in the editor, read video frames and make videos.
- Check for Update in the computer's Help menu.

### Changed
- Smoother editing on weak phones - phones with little memory or an older graphics chip get a lighter preview and use less memory.
- Playback no longer freezes on heavy projects, and Tiles shake projects play up to 3x faster.
- Faster exports - heavy projects with groups and glows export up to 2x faster, and now finish on phones with little memory.
- Faster effects - colour correction, glows, blurs, Lens Blur, Spin Blur, Zoom Blur, Long Shadow, Unsharp Mask and Fractal Warp.
- Big projects open faster and use less memory. Contributed by [krutkrutaya](https://github.com/krutkrutaya).
- Many speed-ups in the timeline, preview, audio and project list. Contributed by [krutkrutaya](https://github.com/krutkrutaya).
- Exports pause less for heat on phones and computers.
- Smooth Slowmo uses the graphics chip on iPhone, iPad and Mac, so it is much faster there.
- 210 Alight effects now look the same, including Grunge, Clouds, Bump Map, Ribbon, 360º Viewer, Spherize, Mosaic, Halftone and Hexagon Array. Turbulent Displace is very close.
- Roughen Edges tears only the edges, like Alight Motion (Keep the inside is under Advanced).
- The export page shows only the settings that matter, gives a size at once, and offers XML from the editor.
- Computers try the graphics card's encoder again before falling back to the slow one.
- Updates: big downloads resume after a dropped connection.
- New dialogs everywhere, and tapping outside a window closes it (you can switch this off).
- What's new shows after each update, followed by a short setup screen.
- Settings are grouped into cards.
- Effects library: pull down to go back a page; an official pack is one tile.
- Graph editor: the loop panel folds into one row, so the curve keeps its space.
- Object Remove and Remove Background have a simpler model choice and show download progress.
- Palette from a picture keeps up to 256 exact colours.
- Phones stay in portrait unless Allow landscape is on.
- Drag past the screen edge is off by default, so slider drags keep the mouse where it is.
- Community stays signed in for 24 hours.
- Left rail buttons for Keyframe, Easing and More, a timeline you can resize, and the easing editor as a floating bubble.
- Effects rows can be swiped away or dragged to reorder, and settings rows are bigger.
- Border & Shadow has Stroke, Border and Shadow tabs.
- In the Add panel, hold a category and slide to jump between them.
- 4K and 10-bit HDR clips import, play and export on iPhone.

### Fixed
- Video clips no longer freeze while playing busy or 120 fps projects.
- Glow, Edge Glow and other multi-pass effects no longer vanish on some graphics chips.
- Effects on groups no longer cut off parts of the group.
- No freeze when leaving the preview.
- The preview no longer dims with a spinner while it catches up.
- Closing a project no longer crashes on some Samsung phones.
- AI tools no longer crash on new phones like the Galaxy S26.
- Exports no longer crash on TECNO and other PowerVR phones.
- Fewer out-of-memory crashes on big projects.
- iPhone, iPad and Mac: exports no longer run out of memory when the video encoder falls behind, and heavy projects slow down instead of closing.
- iPhone, iPad and Mac: heavy projects use far less graphics memory, so long exports stay fast, and Motion Blur on layers with effects renders faster.
- A media file that cannot be read shows unsupported instead of crashing.
- Computers: no crash from the More menu after removing a layer, when stopping an export, or when a video cannot be decoded.
- Linux: the AppImage, .deb and .tar.gz builds no longer switch the graphics card off at every start. Contributed by [sanzydev](https://github.com/sanzydev) (#123).
- Exports no longer fail with "Failed to build unique file".
- Exports and sound exports no longer hang on a stuck encoder or on Cancel.
- Very heavy phone exports are no longer stopped as "made no progress".
- Long exports with the screen off keep going.
- Cancel in the export notification stops the export.
- iPhone and iPad: exports finish in place.
- Edits inside an asset stay after you open the project again.
- Stabilized projects no longer report a missing file, and a replaced clip no longer gets the old clip's stabilizing.
- Trimming or splitting a looped layer keeps its loop pause.
- Changing a value while playing no longer adds a first keyframe to a setting without keys.
- Paste Effects pastes onto every chosen clip, and never clears effects. Contributed by [krutkrutaya](https://github.com/krutkrutaya).
- Particles after Copy Background no longer vanish, several Copy Backgrounds on one layer work, and Tiles after them cover the right area.
- Elastic Bounce and Swing really bounce and keep their easing after reopening.
- Mark beats keeps the bookmarks you placed.
- Color Dodge, Linear Dodge, Color Burn and Linear Burn no longer wash out see-through layers.
- Ellipses and imported shapes keep their outline, and arrows draw at full width.
- Tiles in a group with a warp no longer leave gaps.
- Wipe and Radial Wipe follow the layer when it moves, scales or turns.
- Camera mode turns off when the project's camera is removed.
- Elements made from a layer keep their length and see-through background.
- Text animations count letters correctly in every alphabet.
- Effect rows keep their state when reordered.
- Pinch then drag, the point editor arrows and drawing near the screen edges work again.
- Frame Grab and Smooth Slowmo show a message instead of failing when copying or applying goes wrong.
- Keyframed spins keep turning instead of running backwards.
- Imported layers no longer show one extra frame at the end.
- Arrow packs draw correctly.
- Wipe angle, Chroma Key, Deep Glow, Extrude, Flicker and Turbulent Displace settings come across better.
- Electric Edges glow, Mosaic edges and Hexagon Tiling at scale 0 are fixed.
- Waveforms update when the sound file changes, and broken waveforms are rebuilt.
- Unplugging headphones and other apps' sound are handled safely on Android.
- iPhone and iPad: sound comes back after a call or other interruption.
- Big font zips import every font.
- A QR code with several texts opens the project link.
- One bad keyboard shortcut no longer wipes the others.
- Old temporary files are cleared.
- The safety copies list no longer loads huge versions to draw thumbnails.
- Sending a big project to another device uses less memory.
- The camera screen opens again after you close it.
- Shortcuts no longer fire behind open dialogs, and Space can be typed in text boxes while a viewer is open.
- Side panels no longer break in narrow windows, and the smallest window size follows the UI scale.
- Settings are saved with a backup.
- Windows: files with #, [ ] or non-English letters in their names or folders open.
- Closing a project no longer waits forever for its thumbnail.
- The Linux title bar works again.
- In right-to-left languages, menus open on the right side and arrows point the right way.
- iPhone and iPad: switches and menus no longer show through dialogs, Tools no longer lists Send between devices, and Tutorials and Smooth Slowmo open.
- Very big projects no longer run out of memory after a long editing session.
- Exports no longer keep closing the app on some tablets like the Xiaomi Pad 5.
- Windows: a project can always be closed, even after a long session.
- Computers: see-through videos stay see-through while playing after you reopen a project.

## [5.5.4] - 2026-12-07

### Added
- Beat Link: select an audio clip and link its beats (All, Bass, Mids or Treble) to another layer's Size, Rotation or Position, with optional bookmarks on the beats; the link is kept with the project, Unlink removes only its keyframes and bookmarks and brings the old value back, and Unmark beats removes every link of the clip. Contributed by [krutkrutaya](https://github.com/krutkrutaya) (#66).
- Loop: a layer's keyframed property repeats its animation 2 to 8 times as Repeat or Ping-Pong, with an optional pause between cycles and an elastic settle; one Undo brings the original keys back. Contributed by [krutkrutaya](https://github.com/krutkrutaya) (#67).
- Shapes: Star 4, 6, 8 and 12, Pentagon, Octagon, Decagon, a polygon triangle and Multifoil 3, 6 and 12 in the shape library. Contributed by [krutkrutaya](https://github.com/krutkrutaya) (#70).
- Windows: Hardware interpolation on NVIDIA RTX cards (20 series or newer) with NVIDIA's NvOFFRUC library installed: the GPU adds a frame between each pair, so a 30 fps project becomes a 60 fps file without rendering twice as many frames. Contributed by [krutkrutaya](https://github.com/krutkrutaya) (#77, FFamp #1).
- Light Sweep effect (Drawing): a soft band of light sweeps across the layer over and over, with Angle, Width, Softness and Intensity. Contributed by [krutkrutaya](https://github.com/krutkrutaya) (#78).
- Bone Dynamics for rigged models in the Pose panel: Bake writes a damped spring (stiffness, damping, delay) on a bone axis, and Live makes unkeyed bones such as hair and tails trail their parents, giving the same pose for the same time whether the project is played, scrubbed or exported. Contributed by [krutkrutaya](https://github.com/krutkrutaya) (#71).
- Live loop: a keyframed property can repeat or ping-pong while it plays (Live and Off in the Loop sheet), without copying keyframes; Motion Blur and the shown value follow the loop. Contributed by [krutkrutaya](https://github.com/krutkrutaya) (#80).
- The Loop sheet also loops keyframed effect settings (mesh, physics, 3D and others). Contributed by [krutkrutaya](https://github.com/krutkrutaya) (#75).
- Cyclic easing has Repeat and Ping-Pong buttons on the graph. Contributed by [krutkrutaya](https://github.com/krutkrutaya) (#74).
- Backup to WebDAV: Settings > Backup can upload the full backup to a WebDAV folder (Nextcloud, ownCloud, Box and others); the password is never stored. Contributed by [krutkrutaya](https://github.com/krutkrutaya) (#76).
- Bump Map 2: six built-in surfaces (canvas, crumpled leather, cracked earth, rough plaster, wood planks, stucco wall), colouring (black, the layer's colour or a chosen colour), texture scale, stretch, angle, crop and mirror, and full lighting (direction, depth, intensity, shine, specular, ambient, light and shine colours). It can also take its bumps from the layer's own brightness. Alight Motion's Bump Map imports with every setting. The textures are AbsentMotion's own.

### Fixed
- Computers: the timeline's bottom scrollbar can be dragged with the mouse. Contributed by [krutkrutaya](https://github.com/krutkrutaya) (from #73).
- Big projects with hundreds of layers, pictures and SVGs open again (they could close the app since 5.5.1).
- iPhone and iPad: the app no longer freezes when the + menu opens or when the photo library changes, frees memory when iOS warns that it is low, and no longer closes on phones set to languages that write decimals with a comma.
- Ease opens when the playhead is outside the keyframes, and says which tab holds them when they are on another one.
- Export page: measuring the file size no longer makes the page stutter.
- Motion Blur blurs only the layer's own movement (position, scale, rotation, parents and moving effects such as Auto Shake), like Alight Motion: movement inside a group, a moving Transform effect and other animated settings are no longer blurred. Groups and layers that do not move are drawn once instead of once per blur sample, so heavy projects render much faster (an imported Alight project with many blurred groups exports about 2.7 times faster).
- Alight import: Radial Wipe with an offset of 90 or 270 degrees showed the opposite part of the layer.
- Big projects with many effects inside groups (for example Edge Glow on shapes in large Alight groups) no longer run out of memory while playing or exporting: the engine sends its GPU work in smaller parts and waits for the GPU now and then, also inside groups, and effects in a group work only on the part of the group you can see. Edge Glow is also faster.
- Export page: on very heavy projects it no longer encodes a long sample in the background to guess the file size (which made scrolling lag and could run out of memory); it estimates the size from the settings instead when sampling would take too long.
- Alight import: a font the creator imported in Alight (such as cinzel_bold.ttf) is taken from Google Fonts when it has the same name, instead of being reported as not installed.
- Alight import looks closer to Alight Motion for many effect settings (measured against Alight's own exports, average match up from 34.2 to 36.7 dB over 109 settings): Edge Glow with Blend above 1 draws clean thick outlines, Glow Scan keeps its white outline, Soft Glow's boosted highlights wash out instead of turning saturated, Pixelate in screen space lines its cells up with the frame, Gradient Overlay without a saved opacity uses Alight's 75%, two-way Radial Wipe feathers both edges, Four Color Gradient blends like Alight at high Blend, Chroma Key on black keeps the right parts, Tiles with Mirror, Flip moving in depth, Gradient Map with see-through colour stops and Smooth Bevel's light direction. Simple Starfield from Alight draws Alight's sparse, blocky stars of mixed size and brightness (new Blocky style) instead of a dense field of round dots. The settings these need sit under Advanced and keep AbsentMotion's own look by default.
- Edge Glow imported with Blend above 1 skips a glow pass it does not use, so such projects play and export faster.
- Export page: the export time is measured on frames that are already set up, so the first visit no longer shows minutes for a project that exports in well under a minute, and the file size of short projects is measured again in that case.

### Changed
- Windows: Media Foundation video encoders count as hardware encoders (FFamp lists them only when the computer has a GPU encoder). Contributed by [krutkrutaya](https://github.com/krutkrutaya) (#72).
- Phones can turn to landscape without a keyboard and mouse. Contributed by [krutkrutaya](https://github.com/krutkrutaya) (#69).
- The easing graph handles and the text insertion dot are smaller, so they cover less of small content. Contributed by [krutkrutaya](https://github.com/krutkrutaya) (#68).

## [5.5.3] - 2026-12-06

### Added
- Speed panel: Shrink end to playhead and Stretch end to playhead buttons under the speed ruler change the layer's length to the playhead and speed its content up or down to fit, keeping keyframes, speed ramps, time remap and group timing in step (one Undo step). Contributed by [krutkrutaya](https://github.com/krutkrutaya).
- Building from source: `-PamTest=true` builds a test copy (`app.absentmotion.test`, AbsentMotion Test) that installs next to the normal app with its own data.

### Changed
- Opacity & Blend: blend categories open and close smoothly, and the arrow turns instead of jumping.
- Computers: picking another layer in the Layers list keeps the open panel (Transform, Opacity & Blend, Effects, Frame & Shadow, or any panel when both layers are the same kind), the same as picking it on the timeline or the canvas. Contributed by [krutkrutaya](https://github.com/krutkrutaya) (#51).

### Fixed
- Projects with thousands of layers: the editor no longer stops responding while scrolling the timeline or duplicating many groups; layer icons are made off the UI thread, timeline icons compare cheaply, the scene is scanned once per change when it goes to the engine, and copied layers get their ids from one set. Contributed by [krutkrutaya](https://github.com/krutkrutaya) (#58).
- Chroma Key and the other key effects: picking the colour of a second key with the eyedropper no longer picks the background left by the first key (which removed most of the layer); the preview shows the layer without the earlier keys while you pick.
- Chroma Key and Advanced Chroma Key: a black, white or grey key colour now compares brightness as well, so a grey object stays visible next to a black key (two keys on one layer, such as green and black, no longer remove the whole layer). Green and other coloured keys work as before.
- Editor speed and memory: keyframes, effects, media and easings are read from caches, easing curves are worked out without a trip to the engine, the engine scans a scene once per change, snapping remembers its targets, long sessions no longer grow font, waveform, video and project caches without limit, and big projects autosave less often. Contributed by [krutkrutaya](https://github.com/krutkrutaya) (#64).

## [5.5.2] - 2026-12-06

### Added
- Crop tool: a second page (swipe the bottom area) crops the picture itself instead of adding a crop effect; the layer becomes the cropped part, keeps its place, and Reset or Undo bring the whole picture back.

### Changed
- Customize quick settings saves only with Save and asks before leaving with unsaved changes; reorder handles move after a hold (a mouse still drags at once); Customize tools > In a project shows the editor's Tools box.
- Alight import: Noise Fade (noisefade), VHS Distort (vhsdistort) and Lens Blur (lensblurobs) from preset packs import as the Toji Motion effect when installed, otherwise as the closest built-in effect; Contour Gradient keeps Fill 100.

### Fixed
- Phones: an export with a very heavy frame was stopped after 60 seconds while the frame was still being drawn.
- Computers: the preview could freeze on one frame while playing a clip the computer cannot decode in real time (for example a 144 fps video in an 18 fps project).
- Computers: a saved theme (Dark, a custom theme or any other) showed light when the app started.
- iPhone and iPad: on/off switches were cut off, drawn on a black square, or placed off the screen in effect settings.
- iPhone and iPad: Alight QR codes and links imported as templates that could not be opened; they import as projects and templates open in the template editor.

## [5.5.1] - 2026-12-05

### Changed
- iPad: the editor is laid out like Alight Motion on iPad, with the left rail in the theme's bar colour, the project name next to Settings and Export, a 320 dp side panel, and two projects per row on the Home screen in landscape.
- iPhone and iPad: the app's own bars and buttons as on Android; only on/off switches use the iOS look. Check for updates says when a new version is out and opens absentmotion.com.
- Themes: a theme file can have phone, tablet and computer sections that change only the colours they list; Light Green has a darker side panel on tablets.
- Tools, Community and custom tool pages open without the window animation.
- Add > Templates fills left to right, top to bottom.
- Timeline: dragging one of several chosen layers up or down moves all of them as one block.
- Alight presets: DeepGlow Enhanced (deepglow2), Transform Offset (transform2), Drop Shadow+ (dropshadow), Smooth Bevel+ (smoothbevelnew) and 3D Extrude PointLight (extrudepoint) are converted to Deep Glow, Transform, Drop Shadow, Smooth Bevel and Extrude instead of staying faded.
- Preview: the flat-scene check stops at the first 3D layer, effect drawing finds the layer below directly, a scene keeps its video and sound tracks between frames, and Windows and Linux convert 1440p video frames on each clip's own reading thread.

### Fixed
- Exports on computers could stay at one percentage forever when the video encoder stopped taking frames; a frame write that takes over 60 s now stops that try, and a stalled hardware encoder is replaced by the software encoder.
- A start-up crash when the update check ran ("Reading a state that was created after the snapshot was taken").
- Projects with thousands of layers froze or stopped responding: a scene keeps its layer list and id lookup.
- Tiles on a group whose layers are linked to a scaling Null turned everything outside one corner black.
- Group & Mask and Group & Exclude could put the blend on a Null, camera, light or sound; such blends are removed when a project opens.
- Crash reports: a watchdog saves where the screen was stuck when the app stops responding, and the report names a likely cause when the project is very heavy or the device is low on memory.

## [5.5.0] - 2026-12-05

### Added
- iPhone and iPad: AbsentMotion for iOS 17 and later, the same app as on Android and computers, with iOS's own glass bars, Photos and Files, the camera, the Music library and export notifications; shipped as an .ipa file to sideload.
- Custom tools: tools from Home > Community > Tools, each checked and signed by AbsentMotion (unsigned or changed tools are refused); tools can add buttons next to Crop and AI, forms, an editor label, a Home background gradient, vibrations, keyframes and AI upscaling; Home > Tools lists added tools to turn on or off, set up or remove; first tools Text Physics, Background Gradient, Build Timer and Frame Grab.
- Drawing: a top row above the brush size with Undo, Redo, Eyedropper, Layers (move layers up and down, tap one to draw on it), Mask Brush and Cut Selection to New Layer.
- Brush library: Brush type > More brushes… with built-in, installed and Community brushes and a sample stroke each; imports Photoshop .abr, Procreate .brush and .brushset, Krita .kpp and .bundle, GIMP .gbr, .gih and .vbr, MyPaint .myb and PNG, JPEG or WebP pictures as tips.
- Editor: the open panel stays open when you switch to another layer that can use it (#51).
- Preview: a project with a camera shows the view through the camera while editing; Camera view can still be turned off.
- Audio effects can have keyframes.
- Home: Import link or QR code is a button next to Import project on every device; iPhone and iPad read QR codes from photos and files.
- Timeline: while a clip is trimmed or moved, the top of the timeline shows its Start, End and Duration, its In and Out points in the source, and the Change in length.

### Changed
- Licence: 5.5 and later are released under the Apache License 2.0, with a NOTICE whose credit ("Based on AbsentMotion by the AbsentMotion authors") must be kept and shown by anyone who builds on AbsentMotion. 5.0 to 5.4.6 stay under GPL-3.0. FFamp's own code is Apache-2.0 too; its FFmpeg-based decoders, LAME, mpg123 and libde265 stay under the LGPL.

- Export: FFamp's own H.264 encoder replaces x264 where a device has no encoder of its own; the graphics card's encoder is used first everywhere; Linux exports H.264 on the graphics card (VA-API); H.265 / HEVC uses only the device's own encoder and the app says when there is none; FFamp's own MPEG-4 Part 2 (DivX, Xvid) and MPEG-1/2 decoders replace Xvid and libmpeg2.
- The Edit Drawing panel opens taller and slides up and down.
- Turbulent Displace and Warp Blur: Stretch works like Alight Motion, so a small Stretch gives fine streaks.
- Imported Alight projects keep the Difference, Add and Luminosity blend modes.
- Add > Tools fills left to right, top to bottom; pasted layers that would land off the preview move to its centre.
- Colour picker on computers and tablets: compact tabs, and Done no longer sits under the window's buttons.

### Fixed
- Fast back-and-forth drawing strokes no longer break apart.
- Projects with hundreds of SVG or imported XML layers no longer run out of memory or close on Export (#52, #54).
- Exports with projects inside projects no longer stop with "no progress for 60 seconds" (#45).
- Fonts import again from network folders on Windows (#39).
- Engine crashes when reading some projects (#37).

## [5.4.6] - 2026-12-03

Optimisations and features contributed by platinumcm. Join their Discord: [discord.gg/devizon](https://discord.gg/devizon)

### Added
- Windows setup: a language step first, set to Windows' display language, with 27 languages in their own names (right to left for Arabic, Persian, Urdu and Hebrew) and the choice carried over to the app; the folder step shows how much AbsentMotion needs and how much is free, with the reason when a folder cannot be used; running the setup over an MSI install takes it over and removes the MSI; the MSI is no longer built.
- Draw on Layer: the freehand tools paint straight onto an image, video, shape or text layer (a Draw on Layer tile after the layer's other tools); the strokes move, scale and fade with the layer, stay inside its box, and the eraser removes the layer's own pixels.
- Brush types for the freehand Brush: Classic, Digital Pen, Hard, Soft, Airbrush, Dip Pen, Felt Tip, Pencil and Chalk, with Spacing, Flow and Grain under Advanced; soft, airbrush, pencil and chalk strokes build up, pencil and chalk have a paper grain, pens follow pressure or speed; drawings made before draw exactly as they did.
- Mask Brush: paint to hide part of any layer and Restore to bring it back, with soft edges, the brush types and an On/Off switch (at the end of Opacity & Blend, and inside the Draw tool); Cut Selection to New Layer puts the painted part in its own copy of the layer at the same place; hidden parts are not picked when tapping.
- Mask Brush: a Smart Edge brush type that follows the edges in the picture while you paint, also for Restore (platinumcm).
- Media tab: long-press a photo or video to pick several (each shows its number, across albums and searches), then Add (n) adds them in that order; a plain tap still adds one at once.
- Null layers can be scaled: X and Y percentages in the Size tab (ruler, typing and keyframes) and a frame with handles in the preview; children follow.
- Fonts: WOFF2 import (font browser, .zip files and project packages); a Weight row under Show All Fonts (any weight of a variable font, with keyframes, or the installed weights of a family); other variable font axes such as Width, Slant, Italic and Optical Size under Advanced.
- Broken Glass: a Shatter style that cracks from a draggable impact point and then flies apart (Pieces, Force, Spin, 3D Tilt and Gravity; crack settings under Advanced); new Broken Glass effects use it, saved ones keep the Classic look unchanged.
- Added effects can have colour wheel settings (hue, amount and brightness on a small wheel with a draggable dot) that keyframe like a point.
- Computers: Q trims the start and W trims the end of the chosen clips to the playhead, also in the Edit menu, changeable in Settings and listed on the keyboard shortcuts help page.
- Settings: Proxy storage limit (1, 2, 5, 10 or 20 GB; 2 GB as before) (platinumcm).

### Changed
- Computers: the preview shows the proxy while playing or scrubbing and the original a moment after it stops, so a paused frame is sharp; the Proxy/Original switch still works (platinumcm).
- Proxies an open project uses are never deleted to make room for others (platinumcm).
- Faster editing: the pre-rendered preview keeps its frames when picture or video layers are added or removed and is redone only when a file really changed (phones and computers); each font is looked up once per text pass; video speed ramps are worked out once per clip instead of every frame; computers remember video probes and small thumbnails. Optimisations contributed by platinumcm.
- Computers: holding the playhead at the timeline's edge scrolls faster the longer it is held (up to 32 times), so going back through a zoomed-in project no longer crawls.
- More Effects: Ultra Motion has a square tile with its logo next to Toji Motion.
- Preview copies (proxies): changing Proxy size makes them again at the new size; Create proxy goes before waiting automatic copies; copies wait while the preview plays instead of competing with it; Android 13 and later make automatic copies of HDR clips when the decoder gives SDR; on computers copies seek faster (a key frame every quarter second, no B-frames, one encoding pass) and the original video rests while its copy is shown; the phone closes the full-quality decoder 1.5 s after its paused frame.
- Computer camera: the preview shows the camera's frames directly, photos are full size, and the project shape, a grid, a timer and the camera's reason for a failure show like on the phone.
- 3D camera: Add Camera is greyed out inside a group; in Camera View a drag moves the picture with the finger (also for a turned camera) and pinching out zooms in; Orbit circles the point a turned or tilted camera looks at; Zoom works for orthographic cameras.
- The new settings and help texts are translated into every language.

### Fixed
- Video frames turned solid green on some Android phones and tablets: on OpenGL after a zoomed-out picture layer (also on Adreno 610) or when the driver refused a frame, and on Vulkan with reused decoder buffers.
- Tiles on a layer tilted in 3D left black wedges; a layer zoomed past the 4096 px capture limit lost the edge of its picture, so a shake or a high Crop showed black bars.
- Camera: X or Esc while recording on a computer threw the take away without asking; the computer shutter worked while the camera reopened and the recording time started early; Discard after Close left the phone camera open; a parented 3D camera moved the wrong way when dragged; a streak on the frame where a layer comes out from behind the lens; the focus plane number of a parented camera; Create proxy did nothing on HDR clips on computers (now greyed out).
- A pinch or drag that started on a layer shrunk to a point grabbed a handle that did nothing.

## [5.4.5] - 2026-12-03

### Added
- Remove All Bookmarks in the clip's ••• menu and the timeline's right-click menu.
- Computers: drag a value past the screen edge and keep going (macOS and Windows; Settings > Editor), type any number with one click (project size, value boxes, effect values, Freeze Frame, numbers beside sliders), mute button after zoom in on the play bar.

### Changed
- More Effects: the Toji Motion pack is a square tile with its logo and name instead of a row.
- The New effects (Broken Glass, Stabilizer, Warm Glow) have thumbnails and effect pictures made from free-licence art: Pepper&Carrot by David Revoy (CC BY 4.0) and Big Buck Bunny by the Blender Foundation (CC BY 3.0).
- While Move, Rotate, Scale or another property is open, the layer's other keyframes show as dim diamonds (before, only with an effect open).
- The logo has smooth rounded corners everywhere like the logo inside the app: Windows icon (app, taskbar, title bar, setup file), computer notifications, site icons, store icon and README.
- Tiles fill the whole frame on cropped clips and groups (also turned, cropped or fixed-size groups); the Crop tool keeps the tiles; Offset and Offset Vertically shift every other row or column like Alight Motion; tiles inside scaled and turned groups line up with Alight Motion; Tiles, a warp and Tiles again leaves no holes.
- Closer to Alight Motion: Zoom Blur and Zoom Streaks blur length, Electric Edges light over the clip, Copy Background without a see-through hole, Motion Blur past the first and last keyframe and on clips with Glow or Copy Background, old Wave Warp sizes and Screen Space, Auto-Shake Speed ignored on import.

### Fixed
- Effects: Copy Background raised the alpha of see-through footage; a Crop after Tiles on a group changed the tile pattern; Tiles on a tilted layer bigger than the frame were cut at the frame; Electric Edges on see-through layers came out too bright; motion blur with Glow left dotted trails and redrew the whole frame for every sample (4K CPU export 1.6 s -> 0.65 s a frame).
- Ungroup kept clips linked to a null inside the group and the size of Parenting Helper clips in scaled groups; old projects with repeated layer numbers open the same way every time and keep their randomness; clicking away from Freeze Frame froze the clip; the Frame tool of a group did not show that a frame was picked; ungrouping a group stretched one way moved layers linked to a turned null; layers pasted from a project of another size landed outside the frame; dragging several animated layers added a move keyframe to each instead of moving their whole animation; confirming an unchanged colour number changed the colour.
- Export: MOV with PCM checks free space, shows progress and cancels; MKV and WebM seek from the start; a renamed export is saved again; computers never overwrite another file while writing and keep normal file permissions; the phone export check counted an empty sound track as sound; GIF size and frame rate; sound timing of short exports.
- Computers: arrow keys and Enter on Home after closing a project; export preview of turned videos; non-Latin file names cleaned up on Windows; motion blur with frame smoothing matches the phone; HEVC on Windows falls back to x265 when no software HEVC encoder is listed.

## [5.4.4] - 2026-12-02

### Added
- Remove Object (AI): tap or paint over a person or thing and fill it with background; Light (MI-GAN) and Strong (LaMa) models, video uses background from other frames, macOS subject finder for tapping.
- Discord status on computers (Rich Presence with the AbsentMotion logo), switch in Settings > Editor.
- Computers: double-click a value box to type the number in place; the number pad only for touch input.
- Windows: one setup .exe download, AbsentMotion's own launcher (starts from any folder name, also with Arabic letters and on Windows 10 before 1903 through the folder's short name), JetBrains-signed runtime files.
- Settings > Editor > Playhead sticks to bookmarks (phones scrub freely again by default).
- Customize quick settings shows a pretend drawer; the AbsentMotion card stays first and a cog at the bottom opens Settings.
- Presets screen: a Save Preset pill at the top saves the selected layer as a new preset (same as ••• > Save Preset).
- Paste (Ctrl/Cmd+V) a copied picture, GIF, video or https link, and drop pictures and videos from a browser or folder onto the Media panel (list only), the timeline (at the drop time) or the preview; Android: keyboard paste and drops from other apps.
- Timeline: Shift+drag draws a selection box also when it starts on a clip, Cmd/Ctrl+drag adds to the selection.
- Computers: the engine draws with OpenGL when Vulkan does not start (Windows, Linux), before falling back to the processor.
- Playing at 0.5x or 0.25x (hold Play > Speed) plays the sound slowed in real time, the same as the export of a slowed clip (Keep pitch respected); the speed can change while playing without a gap.
- MOV exports hold uncompressed 16-bit PCM sound (sowt) and start with it when MOV is picked; AAC stays a choice; MP4 stays AAC (32-bit Compatible build: AAC only).
- Settings > Playback > Lighter preview for this computer (on for 2 cores, 8 GB or less, or no graphics card).

### Changed
- Paste Style also pastes the transform with its keyframes, like Alight Motion.
- Auto Beats place beats along the music's local tempo (no gaps in quiet parts or after tempo changes).
- Effect previews of downloaded and Community effects use real CC0 photos; moving effects are animated.
- Windows setup: repair, antivirus and free-space messages, file-by-file update when a file is held; the first screen shows the install folder with Change… (default unchanged), checks a chosen folder and moves an existing install there; an old MSI that cannot be removed no longer stops the update.
- Faster: keyed Swing/Spin/Pulse Size on long clips, Windows AI tools, effect search, preview, 4K exports, project open and delete.
- Fonts: engine check on import, Symbol and Mac Roman fonts get a Unicode map, colour fonts per glyph, uppercase previews, safer font names.
- Import from link follows redirects (Dropbox, Google Drive, GitHub) with every hop checked; bigger own projects import back.
- Low-end computers: background preview pacing on computers, CPU drawing in place, one reader per timeline strip with key-frame tiles, drags drawn at most every 16 ms, fewer decoded frames kept, preview copies of 1080p clips with the lighter preview.

### Fixed
- Copy Background cleared the canvas outside the layer; Ungroup breaking the look of groups with 3D content (now greyed out for them); transition removal re-trimming clips; masks left outside groups.
- Computers: the Done screen's looping preview and the media viewer made a new picture every frame (memory grew ~45 MB/s until the computer slowed down); cancelling an export waited for a stuck encoder; Media Foundation encoders and decoders are shut down when closed and a stalled hardware encoder times out; graphics memory freed around exports; Java heap capped at 35% and returned after 30 s; exports run below normal priority and software encoders leave one core free.
- "Frame N could not be drawn" on computers; background exports not saved after the app was closed; 540p H.264 hardware encoder; exports needing twice the space.
- Windows: the JVM could crash at start on a damaged start-up archive (app-*.jsa); the archive's checksums are now checked, only the first AbsentMotion process for a folder writes it, an empty one is removed, and after a start that died before the app ran the launcher removes it and starts without archives (off for that version after a second time).
- Crash reading unreadable gallery videos on Windows; 5.1 sound too loud on computers; Linux camera drift; memory kept after exports and closed projects.
- Phones: MOV exports were relabelled MP4 files whose AAC sound Apple's players refused (silent in QuickTime, Safari, iPhone); FFamp now writes real MOV files (64-bit builds). AAC packet times wandered up to 23 ms (drift and clicks in some players); they now follow the sample count.
- An export (video, GIF, picture) that finished while the app was out of sight was lost when the app was swiped away afterwards although the notification said Export finished; it is saved at once now.
- Cloud backup stopping after big exports; linked folders losing access; voice-over silence when the screen times out.
- Pose panel bones missing when the model loaded after the panel opened.
- Bounce easing: the last arc that does not fit before the end keyframe is drawn cut off, like Alight Motion, when a third of it fits and it is at least a tenth of the transition (GitHub #47).
- No Back button in the Audio (volume) panel on computers.
- Computers: background (white) flash between clips while playing when a clip's first frame took over a second; with the lighter preview, several layers of one video showing none.
- Computers: exports with a clip FFamp cannot read came out black with only the sound (KB-sized); the background export now uses the clip's ready preview copy, otherwise stops with the clip's name and reason; first and middle frames of the written video are compared with the drawn ones (next encoder on a mismatch); an MP4/MOV whose video track got no pictures fails instead of being written sound-only.

## [5.4.3] - 2026-12-01

### Added

#### Effects
- **Alight Motion's categories** - effects are grouped like in Alight Motion: **Color & Light**, **Drawing & Edge**, **Blur**, **Distortion/Warp**, **Procedural**, **3D**, **Move/Transform**, **Repeat**, **Matte/Mask/Key**, **Opacity/Visibility**, **Text** and **Other**. Downloaded and Community effects move to their new category on their own.
- **Effect packs** - **Add** opens right away with a progress bar, each pack shows a **cover picture**, and packs say **Add this effect pack**.

#### Editor
- **Paste Transform** - in **Paste Style**, paste a clip's position, scale, rotation, pivot, skew and tilt, **keyframes included**, onto other clips.
- **Mute** - a button next to **+** in the play bar silences the sound while you edit; exports keep their sound.
- **Level meter** - the number shows the **highest peak** of what you hear and stays after you stop, and the meter no longer jumps.

#### Phone
- **Quick settings** - **Theme** is back in the slide-out quick settings, and **Settings › Customization › Customize quick settings** shows, hides and reorders its options.

#### Computer
- **Pivot** - **double-click** the Move pad, or use **••• › Pivot**, to move the pivot, like on phones.
- **Keyboard shortcuts** - **Help › Keyboard shortcuts** opens a page with every shortcut for **macOS**, **Windows** and **Linux**.
- **Skip buttons** - **↑** and **↓** skip to the selected clip's **start**, **end**, **keyframes** and **beats**.
- **FFamp everywhere** - AbsentMotion's own media engine now reads, exports, merges, shows music covers and records from the **camera** on every computer, and **FFmpeg is gone**: the Windows download is about **30% smaller**.
- **Linux** - AbsentMotion for **Linux** (x86_64) is back.
- **Background picture** - choose a picture behind the main pages in **Customization**.

### Changed

#### Export
- **Exact sizes on Windows** - H.264 exports and **Compress** keep to the chosen bitrate or size.
- **Compress** fits the asked size on very noisy videos on Mac too.
- **Export folder** - when the Windows Videos folder can't be used (for example inside OneDrive), exports go to a folder that works and the done screen shows where.

#### Media
- **Media fill** - the **Media** tab in **Color & Fill** waits for you to press **Select media**.
- **FFamp** is the default media engine on phones that never chose one.

### Fixed

#### Preview
- **Pre-render** - playback no longer freezes and flashes frames of other clips.

#### Export
- **Exports stopping after 60 seconds** with several layers of the same video.
- **Black video** in exports of clips that use a proxy.
- **Frame could not be drawn** - the frame is drawn again instead of stopping the export.

#### Effects
- **Cube** - imported Alight Motion cubes keep their **Height** and **Depth**, and 3D shapes on a rotated layer no longer fall apart.
- **Particles** - with **Depth** on, keyframed 3D rotation turns the whole cloud.
- **Motion Blur** - groups blur smoothly and show whole on their first and last frames.
- **Tiles** - effects after Tiles no longer show black past the screen edge.
- **Move Along Path** - move effects after it move the layer around its place on the path.
- **Tilt** - pictures and videos on tilted layers no longer vanish at some angles.

#### Computer
- **Coloured specks** with Motion Blur on AMD graphics.
- **Slow mode** - a slow first start no longer keeps the app drawing on the processor, and **Settings** has **Use the graphics card** to switch back.
- **Files with emoji** in their names read back after export, and very **long folder paths** work on Windows.
- **Graphics card resets** - when the graphics card stops responding again and again, the preview switches to the processor instead of resetting it over and over.
- **Effect packs** - **Cancel** while a big pack loads closes for good.

## [5.4.2] - 2026-11-30

### Added

#### Audio
- **Record your own voice** - tap **Record** in the **Audio** tab to record straight into your project.
- **Text to Speech** moved to **Objects & Assets**.
- **View all** - **Albums**, **Artists** and **Folders** show as tiles with their covers.

#### Editor
- **Proxies** - **Create proxy** and **Remove proxy** on video clips, **Create proxies for all videos**, a **360p / 540p / 720p** proxy size, a **Proxy / Original** switch in the preview and a badge on clips with a ready proxy. Exports always use the **original** videos.
- **Select media** - in **Color & Fill**, replace a layer's picture or video **in place**.
- **Edge scrolling on computers** - drag the playhead to the **left or right edge** of the timeline and the timeline keeps moving, also on tablets with a **mouse**.

#### Home
- **Add project and asset files** - import project files (XML included) and asset files from **Add**, or **drop** them on the window.

#### Effects
- **Toji Motion pack** - **129 more effects** work (**272** in all) in **More Effects**.
- **Stretch Segment** - imported Alight Motion projects look the **same**.

#### Computer
- **Tutorial** - the computer tutorial **dims the screen** and points at the controls to use, like on phones.

### Changed

#### Editor
- **Go back after a skip** - when **Skip back** or **Skip forward** moves the playhead far, tap the note that appears to **go back** to where you were.
- **Layer names** - long names are **cut short** on the clip, so the waveform and trim handles stay visible, and clearing a name brings back the layer's **default name**.

#### Export
- **Sounds in nested projects** mix about **14 times faster**.
- **Free space** shows **Calculating** while it is measured.

#### Crash logs
- **Crash logs** include device facts, the **last actions**, a project summary and memory use, so reports are easier to fix.

#### Projects
- **Deleting a project** also deletes the **proxies** no other project uses.

### Fixed

#### Computer
- **Black frames at cuts** - the next clip is ready **before the cut**, so the preview no longer goes black.
- **Windows installer** - the **.msi** no longer runs any program from the package, so antivirus or **Smart App Control** can't stop it with **error 1723**.
- **Older Macs** - a clear **needs macOS 11** message instead of bouncing in the Dock.
- **Windows export folder** fixed.

#### Editor
- **Phones** - the timeline keeps scrolling at the screen edge while **trimming**, moving a **lifted clip** or dragging a **row handle**.

#### Export
- **540p H.264** exports work on encoders that need **16-pixel** sizes.
- **Deep Glow** is faster.

## [5.4.1] - 2026-11-29

### Added

#### Editor
- **Snap to bookmarks on phones** - while you scrub the timeline, the playhead **sticks to a bookmark** it passes, with a small vibration. On computers, **Alt+Left** and **Alt+Right** still jump between bookmarks.

### Changed

#### Export
- **Storage full** - the message now says **which storage** is full, how much space is **free** there and how big the export is. Free space is measured on the storage you **export to**.

### Fixed

#### Effects
- **Tile in a group** - a group with **Tile** whose layers also have Tile no longer turns the screen **black**.
- **Copy Background with warps** - **Wave Warp**, **Flip** and other warps after Copy Background no longer show the **original footage underneath**.
- **Copy Background + Tiles** - tiles repeat the **copied screen** and keep their **mirrored edges** through later warps.
- **Effect pictures** - scrolling the effect list no longer shows **another effect's picture** on a tile.

#### Editor
- **Transitions** - a transition between two clips with a **gap** no longer pulls **trimmed-off footage** across the gap.
- **Preview** - no more **old video frame** when playback leaves the part of the preview that was already prepared.
- **Missing clips** - a color or gradient layer with an **unused image** left over from Alight Motion is no longer marked **Ø**.
- **Auto Captions sources** - the picker no longer **covers the bottom clip**, **locked clips** can be picked, and tapping **Done** with nothing picked goes back to **Whole project**.
- **Font search** - the keyboard no longer **hides the last results** on phones.
- **Installed fonts** - no more **Delete** prompt that did nothing, and the font **filters** apply to them too.
- **SVG to My Assets** - a saved SVG keeps its shapes **loose** instead of inside an extra group.
- **Presets and templates** - their preview no longer **flashes over** the project preview.

#### Settings
- **Settings page** - taps on empty space no longer reach the **Home screen** behind it, and swiping no longer opens the side menu over it.
- **Desktop mode (DeX)** - starting the **tutorial** from Settings closes Settings, and **Ctrl+N** no longer starts a project behind it.

#### Computer
- **Cuts** - the preview no longer **flashes a frame** from another part of the same clip at a cut.
- **Font import** - fonts picked from folders with **#** or **%** in their name import properly.

## [5.4.0] - 2026-11-28

### Added

#### Effects
- **Stabilizer** - steadies a **shaky video**: pick **Low**, **Medium** or **High**, the clip is measured once and the picture moves against the shake.
- **Warm Glow** - a soft blur that keeps the **darker** colors, with **Level** and a **Mask** (Rectangle, Ellipse or Polygon).
- **Broken Glass** - shatters the picture into **shards** with cracks from the impact point; **Debris** sets how many.
- **Vibrato** and **Ring Modulator** - two new **audio effects**: a wavering pitch, and a metallic, robot-like sound.
- **Toji Motion pack** - **143 effects** by the modders **Toji Motion** and **Tanryu**, at the top of **More Effects** and in the **Community**. It downloads only when you tap **Add**, opens to **categories** like the Effects Library, and offers an **Update** when new effects are added.

#### Editor
- **Speed for text, null and group layers** - like in Alight Motion: the layer gets shorter or longer and its animation plays at the new speed.
- **Missing clips** - when a project uses files that were **moved or deleted**, it tells you when it opens, and those clips turn **grey with a Ø** on the timeline.
- **Installed fonts** - fonts **installed on your computer or phone** now show up in the font list on their own, right under your imported fonts, with every weight. No need to import them one by one.
- **Auto Captions: Select different source** - pick the clips to caption **right in the editor**: clips without sound are greyed out, tap one or hold several and tap **Done**.

#### Settings
- **New Settings page** - tiles for each part of the app, with the less used settings under **Advanced**. The **slide-out menu** keeps the important ones, and a **gear** on Home opens the page.
- **Create theme** - make your own theme **color by color**, starting from any built-in theme or an **imported theme file**, then save or export it. A new **Themes** help page lists every color.
- **Selection colors** - themes can set the **selected clip's border** and **trim handles** on the computer timeline (**SelectionBorder**, **SelectionHandle**).

### Changed

#### Effects
- **More Effects** - the **Added** category is now **More Effects**. Folders with many effects open to **categories** first.
- **Box** and **Flip** look **the same** as in Alight Motion.

#### Editor
- **Smoother text editor** on phones: no jumping when it opens or closes, and the **✓** first closes an open color, font or size panel.
- **Changelog button** next to the menu button on Home.
- **Clip names** on the computer timeline are **bolder**.

#### Updates and data
- **Lighter update checks** - the app asks the server only whether something changed, so a check with nothing new costs **almost no data**.
- **Clearer crash reports** - a crash in the video engine now lists **the part that crashed first**.

### Fixed
- **SVG layers** - an imported SVG made **longer** on the timeline no longer disappears after its first 2 seconds.
- **Remove Background on phone videos** - clips saved **sideways** (most portrait phone videos) are cut out properly.
- **Tile and Tiles** - no more see-through gaps or **dark lines** between tiles.
- **Eyedropper** - Chroma Key and other effect colors pick the **layer's own color**, not the clip behind it.
- **"Apply to children"** - the right words in French, Spanish, Portuguese, Persian, Filipino, Indonesian and Malay.

## [5.3.3] - 2026-11-27

### Added

#### Editor
- **Keyboard and mouse on phones** - connect a **keyboard and a mouse** and the app turns to **landscape** too (a message says **Landscape unlocked**); the editor's **keyboard shortcuts** work with any keyboard.
- **Samsung DeX** - on a big screen the app now has the **computer home screen** and the **menu** (File, Edit, Playback, Help) with its **Ctrl** shortcuts, like the computer app.
- **Keep Pitch** - in **Speed**, the sound of a faster or slower clip keeps its **pitch** and is **stretched** to the new length instead.

### Changed

#### Effects
- **Procedural** and **Opacity** - two new categories in the Effects Library with the **30 effects** Alight Motion puts there, such as **Clouds**, **Lens Flare**, **Starfield**, **Blink** and **Fade In/Out**. Each effect also stays in its own category.
- **Font Weight on Roboto** - the default font now goes from **thin** to **heavy** with **Font Weight**, also with keyframes. Text you already made looks the same.

#### Alight Motion import
- **Now the same** - **Linear Streaks**, **Glass**, **Energy Beam**, **Contour Strips**, **Streak Strips**, **Lens Flare**, **Tunnel**, **Page Curl** and **Turbulence** look **the same** as in Alight Motion.
- **Closer** - **Hexagon Array**, **360º Reorient Sphere**, **Hexagon Tile Rotate**, **Glow Scan**, **Cube**, **Three-axis Cross**, **Mosaic**, **Omino Glass**, **Spin Streaks** and **Zoom Streaks**.
- **191** effects look the same, and **7** are very close. **Your saved projects keep their look.**

#### Projects
- **Import many at once** - pick **several files** in **Import**, or share a **zip of XML projects** from Alight Motion: every project in it is imported, up to **1000** at a time.

### Fixed
- **Graphics driver crashes on computers** - on Windows and Linux the first start of each version **tests the graphics card in a separate process**, so a driver crash no longer closes the app: AbsentMotion then draws **without the graphics card** and says so.
- **Keyframe curves** - a handle now follows your finger from the **first touch**, instead of sometimes not moving at all.

## [5.3.2] - 2026-11-26

### Added

#### Effects
- **Face Tracking** - pick a **face** and the video **moves and zooms** so it stays in place. It is tracked once and kept until you change its settings. Searching **face motion** finds it too.
- **Text Spacing** - **letter spacing** and **line spacing** for text, with keyframes.
- **New effects** - **Advanced Chroma Key**, **Box Blur**, **Gaussian Blur**, **Hue Shift**, **Saturation / Vibrance**, **Spectral Map**, **Stroke Color**, **Streak Strips** and **Ring**, each with Alight Motion's settings.
- **Lens Flare** - the old **Light Flare**, now with **Shine**, **Points**, **Alpha** and **Blending Mode** and a new look.
- **Glow Scan** and **Star Polyhedron** - rebuilt with Alight Motion's settings.

#### Community
- **New** - the first page shows everything that was added, **grouped by day**.
- **Effects included** - shown as **tiles**, each with its picture and name.
- **Thumbnails** - every Community effect has **its own picture**, still or moving.

### Changed

#### Effects
- **Deep Glow** - a smoother, richer glow built in light from several sizes, with new **Exposure**, **Threshold** and **Threshold Softness** settings. Projects you already made keep their glow.
- **Find effects like in Alight Motion** - effects also show in the **category Alight Motion uses**, and every effect is found by its **English name** in any language.
- **Alight Motion's names** - **Time Quantization**, **Color Tune**, **Hot Color**, **Exposure / Gamma**, **Highlights and Shadows**, **Find Edges** and **Halftone Dots**. Searching the **old names** still finds them.

#### AI tools
- **Reduce Noise** - a much stronger clean-up that removes **hiss**, **fan noise**, **traffic**, **chatter** and some **room echo** while voices stay **natural**. Its model downloads **once** (4.1 MB), and a new **Amount** slider sets how much is removed.

#### Editor
- **Paste Style** - also pastes the copied layer's **effects**, **animations** and **transitions**.
- **Fonts install by themselves** - fonts a project needs **download on their own**. A weight Google Fonts doesn't have uses the **closest one**.
- **Tool row** - with the playhead past a clip, **Extend end** comes first, then **Move to the playhead**.
- **What's new** - sections **slide** open and shut.
- **Paste Style on computers** - in the **Edit** menu and when you **right-click** a clip, with every part like on the phone.
- **Added** is always the **last category** in the Effects Library.

#### Export
- **Export again at once** - exporting an **unchanged project** again with the same settings shows the **finished video straight away**.
- **Windows** - videos keep to the **bit rate you chose** on AMD graphics, and **size estimates** match the real size.

#### Alight Motion import
- **3D shapes** - **Cube**, **Box**, **Ring**, **Cylinder**, **Torus**, **Ellipsoid**, **Hexagonal Prism**, **Octahedron**, **Pyramid**, **Star Prism**, **Spherize**, **Hollow Box** and **Three-axis Cross** use Alight Motion's **camera and light** and look **the same**.
- **Now the same** - **Auto-Shake**, **Swirl**, **Pixelate**, **Unsharp Mask**, **Radial Shadow**, **Polar Coordinates**, **Kaleidoscope**, **Curl**, **Star**, **Radial Rays**, **Dark Glow**, **Glow Scan**, **Halftone Dots**, **Halftone Lines**, **Fill Behind**, **Stroke Taper** and the **Linear**, **Radial**, **Grid** and **Along Path** repeats.
- **Closer** - **Tunnel**, **Page Curl**, **Heart**, **Raster Extrude**, **Lens Flare**, **Streak Strips**, **Contour Strips**, **CMYK Halftone Dots**, **Energy Beam**, **Zoom Streaks**, **Vortex Blur**, **Random Jitter**, **Flicker**, the **old Cube** and the **Tile** and **Hexagon** effects.
- **Settings and keyframes** - imported effects keep far more of Alight Motion's settings and their **full keyframed range**, such as **Inner Blur** and **Box Blur** Iterations, **Spin Blur**'s centre, **Luma Key**, **Invert** and the **Swirl**, **Pinch/Bulge** and **Ripple** centres.
- **Drawings** - pen and brush strokes are no longer **thicker** than in Alight Motion.
- **Sharp edges** - pictures and videos keep **sharp edges** when turned or scaled, like Alight Motion.
- **181** effects look the same, and **12** are very close.
- **Your saved projects keep their look.**

### Fixed
- **3D layers** - **Wipe** and other effects work on 3D layers that are **turned**, following the layer's own surface.
- **Split sound** - the second piece of a split or separated sound no longer stays **silent** until you pause and play again.
- **Fonts** - the **Fonts not on this phone** message is gone; fonts that can't be downloaded are tried once more on their own.

## [5.3.1] - 2026-11-25

### Added

#### Tools
- **Merge** - join **videos** in the order you choose. Videos that match are joined **without re-encoding**; others are fitted to the **first video's size**, with silence for clips without sound.
- **Convert Image** - turn pictures into **PNG**, **JPG**, **WebP** or **GIF**. Animated **GIF** and **WebP** stay **animated**.
- **Tools page** - starts with **Compress**, **Trim**, **Extract Audio**, **Video Downloader** and **Send between devices**. The highlighted **Add more tools** at the end lists the rest.

#### Captions
- **Import SRT** - turn an **.srt** subtitle file into caption layers with the look you chose, from the **Auto Captions** sheet.

#### Export
- **Same as source** - a project that is **one video** can keep that video's **bit rate**.
- **Export folders** - choose a **Videos and GIFs** folder and a **Sounds** folder in **Settings > Projects**.

#### Look
- **Light Green** theme - navy editor with mint highlights and a light grey home, in **Settings > Theme**.

#### Editor
- **Other keyframes** - while an effect is open, the layer's **other keyframes** show as **dim diamonds** on the timeline, and keyframes you drag **snap** to them.

### Changed

#### Auto captions
- **Far more accurate** - **Standard** now uses a **264 MB** model and **Higher precision** an **874 MB** one, instead of two small models.
- **Faster** on newer phones.
- **Cleaner** - repeated and made-up lines are left out, captions **end with the speech**, and lines split at **natural pauses**.
- The **old caption models** are deleted to free space.

#### Export
- **Exact size estimates** - every estimate is **measured from your project** with the codec, quality, size, frame rate, **Smooth** and **AI Smooth** you chose. It shows **Calculating…** for a moment first.
- **Bit rate kept** - videos come out at the **bit rate you chose**, no longer far bigger.

#### Alight Motion import
- **Layers with a pivot** stay where Alight Motion draws them.
- **Groups** longer than what's inside them **hold the last frame**.
- **Screen**, **Lighten**, **Darken**, **Hard Light** and **Soft Light** layers blend with their opacity like Alight Motion.
- **Text** - **Drawing Progress** draws text outlines in, and **Text Transform** eases each letter in and out like Alight Motion.
- **Wave Warp** - angled waves move like Alight Motion's.
- **Page Curl** - the page **rolls up** like Alight Motion's, with its shine and shadow.
- **Gradient Map** - new **Squeeze** setting, kept on import.
- **Find Edges**, **Time Quantization**, **Move Along Path**, **Lens Blur** and **Chromatic Zoom Blur** now look **the same**.
- **Rays**, **Pixelate**, **Offset**, **Circular Ripple**, **Inner Glow**, **Repeat Along Path** and **Spherize** are closer.
- **Effect settings like Alight Motion's** - about **30 effects** show Alight Motion's **names**, **numbers**, **ranges** and **order**.
- **Measured more strictly** - every effect is now checked with **varied settings** too. **155** look the same, and **15** are very close.
- **Your saved projects keep their look.**

## [5.3.0] - 2026-11-24

### Added

#### Dutch
- **Nederlands** - AbsentMotion now speaks **Dutch**: the whole app, every effect's name, settings and description, and the help pages. Pick it in **Settings > Language**, or it starts in Dutch when your device is set to Dutch.

#### Send between devices
- **Send between devices** - send a project from your **phone to your computer**, or back, on the **same Wi-Fi**. Open **Tools > Send between devices** or a project's **•••** menu > **Send to another device**.
- **Scan to connect** - the other device **scans the code** with its **camera**. No account, nothing goes online, and the code **works once**.
- **Sending back** - a project that comes back **replaces the original** if you didn't change it there; otherwise **both are kept**.
- **Receive** from **Import** on computers or the **link dialog** on phones.

#### 3D models
- **Textures panel** - **replace**, **tint** or **remove** the picture of each material.
- **Missing pictures** - **add the pictures** a model lost on import.
- **Pose panel** - models with **bones** (glTF or GLB) show **every bone** on the preview, including in-between and end bones. Pick one and **turn it** on X, Y and Z, with **keyframes**, or **Reset pose**.

#### Drawing
- **Brush settings** - **Smoothing**, **Opacity**, **Hardness** and **Pressure** (Off, Stylus or Speed) for Freehand.
- **Zoom and pan while drawing** - with **two fingers**, the **mouse wheel** or a **middle-button drag**.
- **Eraser** - keeps its **own size** and can erase **whole strokes**.
- **Pen tool** - tap the **first point** to close a path, and **double-tap** a point to switch **sharp** and **curved**.
- **Hold to straighten** a stroke, and **tap with fingers** to undo and redo.
- **Keys on computers** - **Space** to pan, **Alt** to zoom, **[ ]** for size, **B P F E** for tools, **1-0** for opacity, **Alt-click** to pick a color, **Shift-click** for straight lines, **Shift** for 45° lines, **Alt-drag** for handles, and **Enter**, **Esc** and **Delete** in the Pen tool. The brush shows its **outline**.

#### Effects
- **New effects** - **Cartoon**, **Channel Mixer**, **Color Adjust**, **Difference**, **Difference Matte**, **Outline**, **Vortex Blur** and **Warp Blur**.
- **Color Balance** - new **Keep Brightness** switch.
- **Chroma Key** - new **Luma** setting.
- **Drop Shadow** - new **Spread** setting.
- **Edge Detect** - new **Color** setting.
- **Polar Coordinates** - new **Radius** that cuts a hole in the middle.
- **Zoom Blur** - **Center**, **Strength** and **Adaptive**, like Alight Motion.
- **Squeeze** - **Strength** from **-2 to 2**.
- **Warp Blur** and **Turbulent Displace** - **Offset**, **Stretch**, **Seed** and **Parallax** shape the noise.
- **Style row** - effects that now match Alight Motion have a **Classic / Standard** style, so **saved projects keep their look**.
- **Recommended learns from you** - the three suggestions show up to **two effects you use most** on that kind of layer (video, photo, text, shape, group or 3D model) and at least **one that fits the layer**. Old habits fade, and effects you keep passing over make room for others.
- **New** lists only the effects added in **this version** (5.3 and its updates).

#### Timeline
- **Extend to the playhead** - with **several clips selected**, **Trim end** also **extends** the shorter clips, so **every selected clip ends at the playhead**. Videos stop at the end of their footage.

#### Import and projects
- **Fill / Fit / Stretch** - choose how a **picture or video fill** sits in its layer.
- **QR codes from pictures** - **Import project from link** reads **Alight Motion** and **AbsentMotion** QR codes from your **gallery** or **files**, **several at once**.
- **Alight Motion importer** tool - keeps **links** and **QR codes** in one place.

#### Export
- **Save video** - a finished **video**, **GIF** or **image** waits on **Ready to save**: **Save video**, **Save GIF** or **Save image** keeps it, **Share** sends it without saving, and **OK** leaves it unsaved. Exporting the **same unchanged project** with the same settings again shows it **at once**, without exporting it again.

#### Home and tools
- **Select several projects** - **hold** a project to select it, then tap others. **Select all**, **Duplicate** and **Delete** work on all of them at once; **Export** and **Send to another device** on one.
- **Customize tools** - choose which tools show, and in which order, on the **Tools page** and **inside a project**. Open it from **Settings > Tools** or the **sliders button** on the Tools page. It replaces **Change layout**.
- **Every tool in a project** - **Enhance Image**, the **Alight Motion importer** and **Send between devices** (which sends the open project) join the Tools in the **+** menu.

#### Community
- **Download counts** on every item.
- **Effects included** - see which effects a project or preset uses.
- **Details beside the picture** - creator, description, tags, effects and downloads, on wide screens; on phones they show **without scrolling**.

### Changed

#### Alight Motion import
- **156 effects look the same** as in Alight Motion, **measured frame by frame** against Alight Motion's own frames (5.2.3 had 67). **14** more are **very close**.
- **25 more Alight Motion effects** and effect versions from older projects now import.
- **Your saved projects keep their look** - only imported projects and newly added effects use the new looks.
- **Values past the usual range** - keyframes **above 1** or **below 0** are no longer cut off, so sweeps move like Alight Motion's.
- **Text** - lines, letter spacing, edges and centring are placed like **Alight Motion**.
- **Missing fonts** - opening or importing a project **downloads its Google Fonts** first.
- **Pictures** in imported projects are drawn **as sharp** as in Alight Motion.
- **Text Transform** - ranges count **letters without spaces**, with **Square**, **Smooth** and **Triangle** shapes, **Ease In**, **Ease Out**, **Overlap**, **Contour** and **anchor** pivots. **Random Order** shuffles like Alight Motion for **every seed**, and **Offset** imports as **Position**.
- **3D solids** - **Box**, **Cube**, **Cylinder**, **Ellipsoid** and **Tri-Prism** are **lit** like Alight Motion.
- **Blink 2** - keyframed **Frequency** keeps the right speed.
- **Box Blur** (first version) - same **spacing** and **edges**.
- **Channel Map HSV** - **Luminance** choice matches.
- **Checker** - **Amount 0** fills the layer, and the first version's **cell size** matches.
- **Chroma Key** (first version) - keys the **same colors**, with the same **feather**.
- **Color Tune** - **Gamma** acts on **shadows and highlights**, like Alight Motion.
- **Colorize** - **tint** comes across.
- **Contour** - **line width** and **Count** match.
- **Counter** - same **digits** and **placement**.
- **Contour Gradient** - reaches the same **width** past the layer.
- **Cube 2** - **edge size**, **light**, **ambient** and **face pictures** match.
- **Displacement Map 1, 2 and 3** and **Polar Displacement** - same **channels** and **offsets**.
- **Echo Keyframes** - same **copy count**, copies **before the clip** keep moving, and **Composite** comes across.
- **Edge Glow** - same **edges**, **smoothing**, **spread** and glow **outside the layer**.
- **Fade** - same **easing**.
- **Feather** - same **softness**.
- **Fill Behind** - background **zoom** and **edges** match.
- **Flip Layer** (first version) - same **size**.
- **Four-Color Gradient** - same **point positions** and **blend**.
- **Glow** - reaches as **far** as Alight Motion's.
- **Grid** and **Grid 2** - same **spacing**, **line width**, **smoothing** and **edges**.
- **Halftone Dots** and **Halftone Lines** - **closer** dot sizes and line widths.
- **Highlights & Shadows**, **Vibrance**, **RGB Separation** and **Sharpen** - same look.
- **Hollow Box** - same **face pictures**.
- **Inner Glow** - same **radius**, and no glow where a layer **meets the frame edge**.
- **Inner Pinch/Bulge** - same **radius** and **feather**.
- **Light Glow** - same **threshold** and **glow**.
- **Long Shadow** and **Radial Shadow** - same **shadow length**.
- **Luma Key 1, 2 and 3** - same **thresholds**.
- **Luma Stamper** - stamps the color **by brightness**, with the same **gamma**.
- **Matte Fringe** - no fringe where a layer **meets the frame edge**.
- **Mirror**, **Solid Color** and **Solid Matte** - **Alpha above 1** works like Alight Motion.
- **Motion Blur** - the blur is **centred** on the frame, and the **first frame** blurs too.
- **Move Along Path** - circle paths **start at 12 o'clock**.
- **Oscillate 2**, **Pulsate 1 and 2** and **Pulse Opacity 1 and 2** - same **speed**.
- **Page Curl** - the back shows the picture tinted by **Back Color**, closer **flap size**.
- **Palette Map** - **Alpha above 1** works like Alight Motion.
- **Parenting Helper** - same look.
- **Pinch/Bulge** - **Strength below -1** comes across.
- **Pixelate 1 and 2** - **square** cells, **Size 0** and **edge** cells match.
- **Plus**, **Star Polygon** and **Heart 2** - closer **size** and **position**.
- **Polar Coordinates** - same **mapping**.
- **Posterize** - same **levels**, and **Step Count below 1** works.
- **Random Displacement** - same **noise**, within 0.2 px.
- **Rays** - same **reach**, and short rays **glow** like Alight Motion's.
- **Repeat**, **Repeat Grid**, **Repeat Line**, **Repeat Radial** and **Repeat Along Path** - copies **stack** and **space out** the same way.
- **Replace Color** - same **threshold** and **feather**.
- **Ridges 1 and 2** - same **noise**.
- **Smooth Bevel** - same look.
- **Soft Glow** - same **glow** per color.
- **Spectral Map** - small **Repeat** values work.
- **Spin** - keyframed **RPM** matches.
- **Spin Blur** - same **edges**.
- **Squeeze** and **Zoom Blur** - same look.
- **Stretch** and **Stretch 2** - same **edge smear**, and **Scale 0** shows nothing.
- **Stretch Segment** - same **direction** and **distance**.
- **Stripes** - same **layout**, **width** and **smoothing**.
- **Swing** - same **speed** and **angle**.
- **Text Progress** - types the same **letters**, centred the same way.
- **Timecode** - shows **MM:SS:FF** like Alight Motion.
- **Transform** - same **edges** when zoomed out.
- **Tunnel** - stays inside the **layer's ellipse**, closer mapping.
- **Turbulence 1 and 2** - same **noise**, **intensity** and **stretch**.
- **Turbulent Displace** - same **noise**, and **X**, **Y** and **R** directions come across.
- **Vignette** - **Strength above 1** keeps darkening.
- **Voronoi** (first version) - same **cell size**.
- **Warp Blur** - same **noise field**.
- **Wave Warp** - same **damping**, **direction**, **spacing** and **edges**.
- **Wipe** - works in the **layer's box**, like Alight Motion.

#### Effect controls
- **One tap on a value** opens the **keypad**.
- **Sections** you can **fold**, like Alight Motion's, for Text Transform, 3D Light Source, Texture Mapping and more.
- **Choices as pills** - 2 or 3 choices show as **pills**, more as a **list**.
- **Sliders** where Alight Motion has sliders, with a **mark at the default**.
- **Ruler steps** per setting, and a **vertical swipe** on a ruler **scrolls the panel**.
- **Keyframe mark** on every row, and values show with Alight Motion's **degrees** and **decimals**.
- **Short panels** fit their last row.

#### Editor and app
- **Pill buttons** - every dialog button is a **pill**: the main action in color, the other in grey.
- **Video preview** shows the **full-quality frame** as soon as playback stops.
- **New text** uses **whole-pixel** letter spacing like Alight Motion. **Older projects** keep their layout.
- **Sharper pictures** when they're shown smaller than a quarter of their size.
- **Text on computers** has the **same weight** as on phones.
- **Community** - **shimmering placeholders** while the page loads, and **bigger cards** on wide windows.
- **Send between devices** keeps the phone's **Wi-Fi at full speed** during a transfer.

#### Computers
- **Windows** - installs from the old **.msi** move to the **faster updater** with the next update, and the **desktop shortcut stays** where you put it.
- **Windows** - when **Smart App Control** or an **antivirus** blocks part of AbsentMotion, the app names the **blocked file** and says **how to allow it**.
- **Mac** - the install help has the **Terminal command** that lets AbsentMotion open.

### Fixed

#### Editor
- **Puppet** applied to a group whose layer already has a puppet **keeps the whole picture**.
- **Bent layers** inside a group can reach **past its frame**.
- **Fill & Color** on a **group** colors the **whole group**.
- **Elements** with depth or tilt **no longer shift** when saved.
- **Group & Mask** takes the size of **what the mask shows**, so Tiles and other effects on the group leave **no gaps**.
- **Camera layer** view in the preview shows **only the project frame**, like the export.
- **Spin** and other speed effects move the **right way** before a layer starts.
- **Text Transform** letters sit on the **right baseline**.
- **Easing** works when two keyframes sit at the **same time**.
- **Drawing** - only the **left mouse button** draws, and **hold to straighten** follows the **vibration** setting.
- **Easing** page stays open when the playhead is **on a keyframe**. On the first keyframe it shows the curve to the next one.
- **Pose** remembers the **bone** and **axis** you picked when you come back from another page.

#### Effects
- **3D shapes** with Soft or Direct lighting no longer **glow** through see-through parts of the picture.
- **Outline** in Fill style draws its **color** at the right strength.
- **Echo** follows a **turned or scaled parent** before the layer starts.
- **Broken numbers** in an effect fall back to the **default** instead of spoiling the picture.

#### 3D models
- **Textures** are found when names have **quotes**, another **case** or a **copy number**.
- **.mtl files** are found the same way.
- **glTF** picked without its **.bin** says **which file is missing**.
- **Small textures** no longer **crash** on Android.
- **Picture names** that start with **digits** show **in full** in the Textures panel.

#### Send between devices and Community
- A **cancelled** connection is **closed** properly.
- The code **keeps working** when a phone **drops off** mid-connection.
- **Damaged replies** are reported instead of failing silently.
- **Cancelling** while a project is being **packed** leaves **no file** behind.
- **Community** download counts no longer go **empty** after leaving the tab.

#### Export
- A **failed save** at the end of an export is reported as an **error**.
- **Dither** strength can't go **too high**.
- Export **cleanup** no longer clashes with a running export.

#### Alight Motion import
- **Colorize** hue sweeps no longer **stand still**.
- **Flip Layer 3** only shines when its **light is on**.
- **Four-Color Gradient** keeps its **fourth point**.
- **Luma Key 3** High Threshold **1** keeps the **whole picture**.
- **Echo Keyframes** Composite and **Channel Remap (HSV)** options come across.
- **3D Cube** edges are the **right size**.
- **Lens Blur** is no longer **four times too strong**.
- **Spherize** (first version) no longer shrinks to **5%** at Z Distance 0.
- **Swing** no longer runs **twice as fast**.
- **Blink 2** no longer **doubles** its speed with keyframed Frequency.
- **Stretch Segment** no longer stretches the **wrong way**.
- **Move Along Path** circles no longer start at **3 o'clock**.
- **Directional Blur** keeps keyframed angles **past 360°**.
- **Vortex Blur** and **Chromatic Vortex Blur** keep their **centre** in the middle of the layer.
- **Cube** and **Hollow Box** faces no longer get **dark edges**.
- **Linked settings** in imported effects keep their **animation**.
- **Spin**, **Swing** and **Pulse** blur correctly **before a layer starts**.
- **Emoji** in animated imported text keep **clean edges**, and turn on their own in **Contour** mode.
- **Text on a path** places letters that are cut into pieces correctly.
- A **turned-off Text Transform** no longer changes how imported text is placed.

## [5.2.3] - 2026-11-21

### Added

- **Import projects from links**. Preview public Alight Motion shares before importing. On Android, open supported links with AbsentMotion or Alight Motion.
- **Recommended effects**. The Effects browser opens with three effects picked for the selected layer from its type, its animation, its current effects, Recents and Favorites. A green or blue screen in the clip or picture brings Chroma Key first, beat marks bring a Beat effect, a quick clip in a longer edit brings Shake, a cut-out picture brings Drop Shadow and dark footage brings Exposure.
- **Added effects**. Add effects other people made from an `.abmfx` pack or `.json` file in Effects > Added, on phones by opening or sharing the file and on computers by dropping it on the window. The app shows each effect on a sample picture and checks it works on the device first. Hold an added effect to remove it, and a project that uses an added effect you don't have says which one is missing. Added effects stay in Effects > Added, one folder per creator, with an added badge on every tile and in the layer's effect list. Hold an effect to show it in the category its creator chose (built-in categories only), or hold a creator folder to show it as its own category at the bottom of the Effects Library. Effects update by version, and Fun Pack by AbsentMotion is the first Community effect pack.
- **Community effects**. The Community tab has an Effects page next to Projects and Presets, and the Community guide explains how to make and share an effect.
- **Drag to reorder Tools**. In Change layout, hold a tool and drag it anywhere in the list, alongside the up and down arrows. The list scrolls when you drag near its top or bottom.

### Fixed

- **Alight Motion import** preserves more settings and animations in older projects, including Oscillate, Move Along Path, 360° Reorient Sphere and Blur.
- **Grouping** has a labeled Group button. Mask and Exclude are in Group options.
- **Preview audio** stops promptly when paused and stays in sync when the audio buffer runs low.
- **Effect colors** can open the full picker or sample the preview with the eyedropper.
- **Vignette** shades visible corners when a layer fills the project and extends beyond the frame.
- **Settings menu on Android**: the dark area beside it blocks every tap while the menu is open, opening or closing, and a tap there only closes it.

## [5.2.2] - 2026-11-20

### Added

- **Background updates on Android**. Leave the app or hide the card while it downloads. Notifications show progress with Cancel and tell you when the update is ready or stopped. When notifications are off, the card asks you to keep the app open.
- **Change layout in Tools**. Open More options to move tools up or down, reset the order, or save it for next time.
- **Share to AbsentMotion on Android**. Copy videos, pictures and sounds into the open project as top layers. From Home, choose an existing project, create one from the clip, or cancel.
- **Drive or folder on Android**. Link a USB drive, SD card or folder from Media or Audio to browse its clips alongside the phone's library.

### Changed

- **New project**. Tap the dark area around the sheet to close it.
- **Add menu**. A light shadow marks the edge of the tab row when more tabs are hidden.
- **Projects and Templates search**. The search bar opens and closes more smoothly, and matching results ease into place.
- **Timeline padlock**. The padlock column appears while clips are selected. Locked layers keep a small padlock on their thumbnails. Hold a locked clip to open its lock menu.

### Fixed

- **Community bundle and export fields** scroll above the keyboard as you type.
- **Current Frame as...** is selected when tapped. The arrow opens its page.
- An **import error** no longer reappears every time the app is reopened.

## [5.2.1] - 2026-11-20

### Added

- Layer locking: a padlock beside the eye on every timeline row (phone, tablet, computer and Samsung DeX). Tap locks or unlocks; holding it or right-clicking offers Lock layer, Lock timing only and Unlock. A locked layer cannot be selected or changed (canvas taps go to what is below it, its eye and padlock still work, a locked group cannot be opened); a timing-locked layer stays editable but cannot be moved, trimmed, split, stretched or nudged. The lock is saved with the project and survives undo, copy, duplicate and bundles.
- The Community tab asks before it connects to the internet and loads nothing until Connect is pressed.
- Right-click a button or menu item that has a keyboard shortcut (computer app and Samsung DeX) for Change shortcut, Remove shortcut and Reset to default; the Keyboard shortcuts page has a Remove button on each row, so a shortcut can be left empty.
- Ask before using mobile data (Settings > Projects and media, on by default): Community, AI model, caption model, font, video downloader and app update downloads ask once per app start before they use mobile data instead of Wi-Fi. Automatic update and link checks skip mobile data instead of asking.

### Changed

- Samsung DeX uses the same keyboard shortcuts as the computer app, read from the same list, including changed and removed ones (it used to know only a fixed set).
- Recording keyframes while playing also starts keyframes on a property that has none yet, for drags and slider changes; single taps still change the value without keyframes.

### Fixed

- A 3D model with Scatter Field could crash the app by running out of memory: the copies are now drawn from one picture of the model per frame, and copies at other times (Copy Delay) are limited to one million triangles.

## [5.2.0] - 2026-11-19

### Added

- Community library: the Community tab lists projects and presets shared by other people, with search (title, creator, tags), Newest first or A to Z sorting, tags to include or exclude, details and Add. Downloads are checked by size and SHA-256. Open form at the top of the tab links the Community submission form: upload the file to any file host (anonymous, Google Drive or MEGA) and send the link. Presets are shared from Templates > My Presets > Share to Community as a .absproj preset bundle (at most 20 MB) with a placeholder picture or video; My Presets cards show each preset on its placeholder, and opening a preset bundle adds it to My Presets.
- Community guidelines (COMMUNITY_GUIDELINES.md): the Community bundle checklist asks to confirm they are followed and opens them inside the app.
- AI Enhance for images (Realistic or Anime and cartoon, Max quality on computers with Real-ESRGAN x4plus models), Tools > Enhance Image, and a before/after slider after every image enhance.
- Record keyframes while playing, with a count-in and playback speed (hold Play), Overwrite while recording (hold the keyframe button), keyframe thinning and one undo step per recording.
- Font search also lists Google Fonts families when online, under a Google Fonts divider, with source chips (All, Imported, App, Device, Google Fonts); device fonts are listed too. A "Find more fonts on DaFont" link opens dafont.com in the browser, and Import Fonts accepts .zip files (up to 50 fonts and 50 MB).
- Computer layout in Samsung DeX (experimental): the editor turns the desktop layout on by itself in Samsung DeX and off when DeX ends, with the project kept open; there is no setting.
- Phones open, preview and export AVI (DivX and Xvid), WMV and videos with AC-3 sound they could not play, plus 10-bit and 4:2:2 H.264, ProRes and DNxHD, through FFamp's own decoders. Files the phone plays stay on the phone's reader.
- FFamp media reader (experimental) on every platform: the first start asks once whether to try it, with this device's measured speed-ups; Settings > Playback > Media reader changes it.
- Double-tap to type: one tap on a number selects it for the ruler or slider, a double tap (double-click on computers) opens typing with the whole value selected.
- Theme color and App font in Settings > Editor: an accent colour (presets or your own) and a font for the whole app.
- Current Frame as... has its own export screen on phones and its own window on computers.
- Text Blips: a Skeleton voice and Custom Sound, which plays a sound file you pick.
- Keyboard shortcuts page in desktop Settings: every action with its keys, rebinding with conflict checks and reset; new shortcuts copy and paste keyframes, jump between keyframes and add bookmarks.
- Hold an icon-only button on a phone to see its name; letting go does not press it.
- Undo and redo notes name the change (for example "Undid: Add Blur"); tap a note to go to the change, swipe it down to close it.

### Changed

- Alight Motion import: many more effects look the same as or very close to Alight Motion (blurs, tiles and patterns, colour and key effects, shadows and glows, warps, wipes, easing curves). New settings added to match always go after the existing ones.
- Landscape tablets and computers: pages and tools use the width and open as wide cards instead of a phone-shaped frame.
- Export with AI Smooth shows Downloading AI Smooth as its own stage, and the time left follows the measured speed.
- Computers: right-click a finished export's preview to copy the file; the export time estimate says Calculating until it knows; a timeline selection box keeps its corner while the timeline scrolls.
- Phones get the big Create project button in New project.
- GIF, Image Sequence and Current Frame as... export pages work like Video: the resolution dropdown, the frame rate slider and an Export bar that starts the export from the page.
- Every favourite star (fonts, effects, effect presets) is one shared button with a short pop when it turns on, in a new Favorite theme colour.
- A left-to-right swipe anywhere in the font list opens its side menu, and a swipe back closes it.
- Every new text and help page is translated into all 24 languages.

### Fixed

#### Editor

- Add to project from the Tools tab no longer crashes when storage is low.
- Flip, fit and paste style during playback no longer cut keyframes down to one key.
- Live recording keeps writing the held finger position after playback loops.
- Edit, undo and redo no longer move the playhead back one frame at the end.
- Frame screenshots of time-remapped clips now capture the right video frame.
- Grouping a layer after a screenshot no longer deletes the screenshot from your gallery.
- Pasted keyframes are no longer silently dropped on other layers.
- Live recording of Center and Stretch effect points now keeps the shape of the motion.
- Flip, link to parent and fit during playback now keep all their keyframe changes.
- Dragging the pivot no longer turns one bounce into two full bounces.
- Parenting and grouping no longer make a child's scale or rotation jump with Parenting Helper.
- Retiming a clip very fast no longer crashes when its sound plays or exports.
- Duplicating layers now selects the right layer when ids clash.
- Snapping to a playhead parked at the end now lands on the right frame.
- Layer thumbnails in the thumbnail picker now sit on the correct side in right-to-left languages.
- Timeline thumbnails of portrait 4K videos are no longer sideways.
- The Animate button no longer shifts left, and Back no longer seems to do nothing.
- Editing points or drawings now jumps to the first frame where the layer shows.
- Dragging a value ruler after undo or redo no longer crashes the app.
- Palette pictures up to 64 MB now load, and oversized SVGs show a clear message.
- Pasting layers copied from a deleted project no longer brings missing media.
- Adding a linked element that fails to load no longer crashes the app.
- Trimming a layer no longer moves its In/Out animation effect to the bottom.
- Groups slowed below 0.05x are no longer shortened when a project loads.
- Adding a speed key in a stepped segment no longer rewrites both halves as linear.
- Layer menu actions like Mark beats now finish even if the menu closes.
- Swap media file on a missing video now opens a video-only picker.
- A Preview drag no longer edits the wrong layer if the selection changes.
- Solo mode can now be turned off after deselecting.
- Pressing Done on the camera zoom keypad no longer changes the view angle.
- A media fill no longer accepts a video of unknown length that shows only one frame.
- Dragging an effect point now follows your finger on scaled or rotated layers.
- Typing a size on a layer at scale 0 no longer sets a guessed size.
- The speed curve keypad now accepts only the 0.1x to 10x range the graph covers.
- Pressing Done on the speed keypad without typing no longer re-times the clip.
- Unanswered crash-recovery edits are now kept in Version history.
- Preview copies of 1080p and 720p videos no longer look blurry.
- Closing the editor now returns to Home without waiting for the thumbnail.
- The Settings help page now covers System default, Theme color and App font.
- Swiping right on New Project no longer opens Settings on top of it.
- Settings model and downloader rows now refresh after downloads from Tools.
- Template preview now plays with sound.
- First-run setup now resumes at the Look step if it was stopped earlier.
- The Undo tutorial step no longer finishes after a single Undo.
- The Keyframes tutorial step now always finishes.
- Restarting the tutorial no longer leaves an extra practice project.
- Layer placement now uses the project's frame rate instead of 30 fps.
- Urdu text is now laid out right-to-left across the app.
- The camera frame outline and selection now follow camera tilt.
- A cropped layer's frame and handles now follow the cropped part.
- Moving a keyed pivot between keys with Bounce, Elastic, Steps or a reversed easing no longer crashes.
- Linking or unlinking a layer with locked or weighted rotation under a tilted parent keeps it in place.
- Round corners now stop where the corners are fully round, and the ruler stops there too.
- Every favourite star (fonts, effects, effect presets) is the same button now, with a short pop and a brighter yellow.
- Playback no longer stops one frame before the end.
- 1080p and 720p videos with far-apart key frames no longer get a low-resolution preview copy.

#### Effects and rendering

- Video Feedback trails now show past frames, and 'Use layer transform' works when off.
- Duplicating an effect no longer moves its value links to the wrong copy.
- Keyframed on/off switches now flip at the same moment in the panel and the render.
- Animated switches no longer show one state in the panel and render the other.
- 3D models with small whole-number positions no longer look wrongly scaled.
- One double-sided part no longer turns off back-face hiding for the whole 3D model.
- Flip Layer's selection outline now follows the new Pivot settings.
- Layers with effects inside a Puppet group are no longer cut off at the group's edge.
- Some effect settings now show the same default that actually renders.
- Copy Background's spill now follows the current time, not time zero.
- Copy Background with Frame Rate no longer shows a stale or blank backdrop.
- Copy Background with Frame Rate now keeps its hold with animated text spacing or weight.
- Adding a keyframe to a palette no longer turns the palette black and white.
- Effects shared with Apply to children now stay in time with their parent.
- A clipping-mask base with Copy Background or Glass now sees the content below.
- Tiles on a turned layer now meet without gaps.
- Echo and Video Feedback copies now blend together instead of one by one.
- 3D models are now lit on the correct side when mirrored or stretched.
- Point lights now light Scatter and Fracture pieces where they really are.
- A border on a keyed layer now outlines the subject, not a rectangle.
- Copy Background with Frame Rate now updates when a video or 3D model finishes opening after the first preview.
- Frame Rate on Copy Background now holds the copied background for each step, so effects after it work.

#### Text and fonts

- Picking a font from the text editor's quick strip now downloads it.
- Text with vertical tab or form feed breaks no longer runs lines together.
- Closing font search no longer leaves a hidden source filter hiding most fonts.
- Importing a very large font zip no longer crashes the app.
- Font zips with unusual file names no longer fail as Corrupted.
- Japanese and Chinese font zips are no longer rejected as Corrupted.
- Chinese system fonts now use the right face instead of Japanese glyphs.
- App font now switches back to Default after its imported font is deleted.
- Right-to-left text on computers now starts in the right direction.
- Text on a path on computers no longer wraps at the wrap width.
- Japanese text no longer shows Chinese letter shapes.
- The font list on computers now finds fonts installed for one user.
- Punctuation Pause now works after Chinese and Japanese punctuation.
- A downloaded font now goes to the text layer it was picked for.
- In the font list, a left-to-right swipe anywhere opens the side menu, and a swipe back closes it.
- Many spaces in a row now wrap to the next line instead of running past the text box.

#### Audio

- The waveform now repeats on looping audio layers.
- Seeking past the end of audio no longer marks the sound as failed.
- A sound file that fails to decode no longer ruins the whole export.
- Text Blips typing now matches the sound's speed and pause settings.
- Text Blips edits no longer wait while another layer's sound renders.
- The waveform is no longer shifted when audio does not start at zero.
- Surround sound mixed down to 3 to 8 channels no longer loses speakers.
- Surround channels are no longer dropped when mixing down to fewer speakers.
- Sound with over 8 channels mixed down no longer keeps only the first channels.
- Speech speed and pitch changes now give the right length.
- Extreme speech speed or pitch no longer cuts off the voice or adds silence.
- Converted speech no longer clips when mixed down to mono or stereo.
- Very short sound clips are now sped up instead of being cut.
- Sound that starts near 0 ms no longer waits 1.5 seconds for the first audio to decode.
- 24-bit sound in camera videos is no longer missing on phones.

#### Export and sharing

- A stuck export is no longer retried in a way that hangs again.
- Project packages and Community bundles no longer reveal your folder names.
- Cancelling an export while its file opens no longer leaves a stray file behind.
- The export time estimate is no longer badly wrong on the second export.
- Export errors now show their real message instead of 'video encoder is busy'.
- Export time estimates are now measured again when the frame rate changes.
- A failed GIF size estimate now shows Unknown instead of Calculating forever.
- The Quality bitrate now shows what the encoder really uses.
- Failed exports show the real error, and memory errors no longer name the wrong size.
- The export time estimate no longer turns to nonsense on large projects.
- Closing the app again no longer breaks a running background export.
- An interrupted bundle save no longer leaves a broken project file behind.
- Export now uses a backup route instead of failing or turning black.
- Export smoothing and datamosh now use the right video frames.
- A stalled video encoder no longer freezes the app; the export fails cleanly.
- A big GIF export no longer deletes a good GIF when the check runs out of memory.
- Video and audio exports on computers now check disk space correctly before starting.
- GIF, Image Sequence and Current Frame as... now work like Video: a resolution list, a frame rate slider and Export right on the page.
- An export whose encoder stopped in the background now tries another encoder instead of failing.

#### Projects and import

- Imported Alight keyframes on combined position-style settings are no longer lost.
- Alight multiply and subtract opacity now also applies to layers inside groups.
- Old projects no longer get effect settings doubled or dropped when opened.
- Alight projects imported earlier with old Tiles scaling now show the re-import tip.
- Projects made in AbsentMotion no longer get Alight colour handling or the re-import tip.
- A damaged SVG file no longer hangs or crashes the app.
- Importing a large non-project file now says what the file really is.
- Media names differing only in capitals no longer overwrite each other.
- A damaged project package no longer uses up memory while importing.
- Running out of memory during import now says so instead of blaming a 16 MB limit.
- Weekly backup no longer fails when a project file changes while it runs.
- Duplicating or deleting a project no longer loses some of its media.
- Linked width and height now keep the aspect ratio when a side exceeds 4096.
- Version history dates now follow your language.
- Sort by name now follows your language, so accented titles sort correctly.
- An oversized project thumbnail no longer crashes Home on every launch.
- The project card now shows the real storage size.
- A deeply nested theme file no longer crashes the app.
- Importing a 3D model as a project now says it is a model and where to add it.
- Videos the phone has no decoder for, such as AV1, are flagged on import, and export says why.

#### Community

- The Community 20 MB size check now counts imported fonts.
- The default Community title is now cut to the allowed 80 characters.
- A bundle just over 20 MB no longer shows as '20MB / 20 MB'.
- Downloading the same item twice at once no longer breaks the file.
- A community list with duplicate entries no longer crashes the app.
- Two simultaneous downloads of one item no longer report a damaged file.
- Community presets now get the same media safety check as other imports.
- Some community presets that failed to open now open correctly.
- Audio, camera and light presets now show a placeholder icon, not an empty picture.
- Community thumbnails that failed once now retry instead of staying blank.
- An empty library no longer shows a useless Clear search button.
- A very tall, thin thumbnail no longer crashes the Community card.
- The privacy notice now mentions the Community tab and what it loads.
- The Newest sort now orders items added on the same day correctly.
- The share card at the top has Don't show, and a link to the form now sits under the empty text and at the end of the lists.

#### Tools

- Add to project now works for pictures compressed with the Compress tool.
- Fast trim now works on WebM and MKV videos.
- The Enhance Image picker no longer offers videos.
- Enhance Image on Home now shows the same risk prompt as the editor.
- Multi-item links now highlight Video and audio in the greyed save modes.
- Compress on computers now keeps the colour information of HDR and older videos.
- Compress errors on computers no longer show a doubled 'Could not compress'.
- A GIF made in the Tools no longer leaves an unused copy in the project.
- Enhance Image now only offers pictures to pick.

#### AI tools

- Before/after Compare no longer crashes on a bad image address in an AI mark.
- Compare zoom now resets properly after zooming in and back out.
- Photo cut-out subject taps now apply correctly to rotated pictures.
- Video background removal now downloads and checks its model first.
- The cut-out model can now be deleted on Compatible and OpenGL.
- Photo cut-out taps now land correctly on rotated photos.
- Chinese, Japanese and Thai captions no longer disappear mid-sentence.
- AI video jobs, AI Smooth and Reverse now open AVI and WMV clips.
- On OpenGL phones, GPU AI is no longer switched off by mistake.
- AI tools on computers now check the real memory of the computer.
- Remove Background no longer runs underneath a newer Enhance and loses it.
- AI Smooth on a looped clip no longer drops the start of the loop.
- Smoothing a looping clip now renders the right range and keeps the loop.
- AI Smooth now smooths short slowdowns inside long clips.
- Cut-out on computers now handles turned photos the way the phone does.
- Enhance on transparent images no longer leaves dark, jagged edges.
- Cancelling an AI model download no longer shows 'download failed'.

#### Updates

- The privacy notes now mention the README request made at launch.
- The changelog dot no longer stays lit after a patch update.
- When security software blocks the update helper, the report dialog can be closed again.
- Pressing Later while the update starts no longer quits and installs anyway.
- The update dialog's Quit button no longer freezes the window for seconds.

#### Phone and tablet

- Closing Presets no longer leaves the editor preview frozen.
- Image sequence export now stops before storage is full.
- Picked files no longer go missing after a restart when copying fails.
- Touch and stylus now work on the timeline in Samsung DeX.
- The Add panel search on wide tablets no longer hides under the keyboard.
- In DeX the Media and Audio library now asks for permission instead of staying empty.
- Narrow DeX windows no longer collapse the preview.
- Ctrl+1 and Ctrl+2 panel shortcuts in DeX now keep working after focus changes.
- Android no longer starts a second export while one is still running.
- The phone editor now avoids display cutouts in landscape multi-window.
- Closing Try a preset no longer leaves the editor preview frozen.
- Semi-transparent pixels in preview frames no longer look too bright.
- An unrelated crash while loading media no longer marks the GPU as crashed.
- Closing the preview no longer freezes the app while effects compile.
- A passing start failure no longer shows Unsupported phone on every project.
- A failed preview render no longer removes the cached frame too early.
- Editor shortcuts no longer act on the project behind open dialogs.
- Space now stops a count-in before recording.
- Held keys like volume and Tab now work again in the computer layout.
- The Z Flip cover screen no longer switches on the computer layout.
- Exports now work on graphics chips that lack a recording feature.
- Vorbis audio now plays in FFamp mode on Android.
- New project on phones slides up from the bottom again, with the pill Create project button.
- The Project / Asset switch in New project slides between its two sides.
- Saved sizes in New project are split into pages, so swiping back to the first page is easy.
- The Frame Rate and Background lists in New project open at the chosen value.
- The About logo is centred and larger.

#### All computers

- The Add Keyframe shortcut in Crop now keys all four sides.
- Choosing a thumbnail no longer allows real edits to the project.
- Closing the thumbnail picker no longer breaks dropping media onto the timeline.
- Scrolling the wheel during a clip drag or trim no longer shifts the clip.
- Shift+click range on the timeline now starts from your current selection.
- Closing the effect browser by clicking outside no longer sends the next Add effect astray.
- Cmd+1 and Cmd+2 no longer toggle panels behind open dialogs.
- Pressing Escape during a Frame or XML export no longer hides the result.
- Exporting Current Frame from the project list now previews the frame that gets saved.
- The XML export option no longer describes itself as a Project Bundle.
- Typed project and layer names are now saved before closing or quitting.
- The Templates tab now shows a template saved from Export right away.
- A custom size field no longer undoes the aspect preset you just clicked.
- The grid scrollbar thumb no longer jumps when a full-width header row is shown.
- The Downloader's Saved to message now names the right folder on Windows and Linux.
- The Downloader now ignores your own yt-dlp settings files.
- A quick second camera action no longer leaves the camera switched on.
- Pressing Enter twice while stopping a recording no longer damages the video.
- Arabic, Persian and Urdu now lay out right to left.
- Pressing Esc while typing a layer name no longer renames it.
- A video check with lots of error output no longer hangs the app.
- AVI, WMV and ASF videos from the picker now open in Tools.
- Choosing Keep exporting after Install and restart no longer drops the update.
- Open with now keeps the import report instead of skipping it.
- Arabic, Persian and Urdu on computers now switch the layout to right-to-left.
- Opening a file that is not media no longer leaves an empty project behind.
- Dropping a project file on an open editor now imports the project instead of adding a picture.
- Cancelling AI Smooth no longer leaves the preview without pictures or videos.
- Dates and numbers on computers now follow the chosen app language.
- Ctrl+N no longer opens a hidden New Project dialog under the Template editor.
- Previous Keyframe no longer jumps to a negative frame or to keys outside the clip.
- Pressing Ctrl on a Mac no longer runs the plain shortcut.
- Undo and Redo shortcuts now work while you edit points.
- The bookmark shortcut no longer removes an existing bookmark.
- Playback > Go to End now parks on the last frame like the End key.
- The mouse wheel over an effect ruler no longer changes the value while you scroll.
- Help tables with an empty header cell now show headings in the right columns.
- A failed Duplicate no longer reports success.
- The language page now keeps the restart hint until you restart.
- Effect names and guidelines now follow the system language when none was chosen.
- Arrow keys move the right way in the Projects and Assets grids in right-to-left languages.
- The full-screen viewer's scrubber seeks where you click in right-to-left languages.
- The export window can be closed with X or a click outside after the export finishes.

#### Windows

- yt-dlp updates now install on Windows instead of downloading again every time.
- The daily yt-dlp update now installs on Windows.
- Updating no longer force-closes a minimized AbsentMotion window.
- Some videos no longer show wrong colours at the bottom on Windows.
- The bottom of the colour wheel's degrees is no longer cut off.

#### Mac

- The Mac camera now finds its supported modes on cameras with many modes.
- Exports of RGB sources such as PNG sequences no longer have wrong colours on Mac.
- High 10, 4:2:2 and 4:4:4 H.264 videos now play on Mac.
- Professional H.264 videos that failed to open on Mac now decode.
- The Mac video decoder now recovers after an error instead of losing every later frame.
- Multi-cut MP4 videos no longer show wrong frames after a jump on Mac.
- Raw YUV9 and 4:1:1 videos now show a picture on Mac instead of empty frames.
- MP1 audio files now play on Mac.
- Microphones and external cameras are now found on macOS 11 to 13.

#### Linux

- Updating the AppImage no longer force-closes a copy you reopened.
- AV1 videos with film grain now show their grain on Linux.

#### Windows and Linux

- A damaged GIF with oversized frames no longer uses huge amounts of memory.
- Colours are now right when scaling full-range or BT.601 video on Windows and Linux.
- Videos starting with undecodable pictures no longer fail to compress or reverse.
- Interlaced H.264 videos now open quickly instead of reading the whole file first.

#### Video and sound reading (FFamp)

- Scrubbing Xvid, DivX and MPEG-4 videos no longer restarts decoding on every frame.
- Reversing a clip no longer crashes the app when it closes.
- 16-bit big-endian sound (AIFF, MOV, CAF) no longer plays as loud noise.
- Stepping to the next video frame no longer repeats the work of decoding the whole group.
- Thumbnails of rotated videos read by FFamp now appear upright.
- Videos read by FFamp now use the right colour standard.
- Videos with larger pictures than declared no longer lose frames in FFamp.
- Surround sound downmix now follows the file's real speaker layout.
- Thumbnails now show the closest frame, and the last one is no longer blank.
- AIFF, CAF and WMA sound files can now be imported.
- A video with no decoder now shows a clear message and warns on import.
- Scrubbing FFamp-read videos no longer queues long decodes.
- Scrubbing videos read by FFamp no longer piles up slow decodes.
- Some videos on computers no longer show a frame too early.
- Large video frames no longer silently vanish in FFamp mode.
- A damaged H.264 AVI file no longer freezes the app.
- A damaged AVI file no longer hangs the reader.
- A damaged H.264 AVI file no longer slows to a crawl.
- A damaged AVI with E-AC-3 sound no longer grows without limit.
- A damaged MP4 file no longer uses huge amounts of memory.
- A damaged MP4 with many edits no longer freezes or runs out of memory.
- QuickTime compressed audio, including MP3, now plays properly.
- FFV1 video in MOV files now opens and plays.
- A damaged fragmented MP4 no longer uses gigabytes of memory.
- A damaged MP4 with overlapping samples no longer hangs on open.
- Track length is now correct for late-starting MKV and fragmented MP4 files.
- Key frames in fragmented MP4 files are now found like FFmpeg does.
- Fragmented MP4 files with edits no longer get shifted timing on the wrong samples.
- Fragmented MP4 files without timestamps no longer restart at zero.
- Empty gaps in the middle of an MP4 edit list are now kept.
- Sound in some WMA/ASF files no longer comes out scrambled.
- Opening ASF files with variable-size packets is no longer extremely slow.
- Scaled videos with untagged colour info no longer show garbled colours.
- Video timing is now right for Matroska, WebM, fragmented MP4 and IVF files.
- Picture and sound no longer drift apart in files that do not start at zero.
- A damaged Matroska file with huge track lists no longer freezes the app.
- Opus sound in Matroska now starts cleanly when the file does not start at zero.
- Output files with capital letters in the extension, like .MKV, now use the right format.
- 8-bit sound copied into MKV, MP4 and MOV no longer plays as noise.
- WebM now refuses an unsupported codec at once, not after the whole export.
- Big-endian float sound can now be saved into .mka and .mkv files.
- .MKV, .WEBM and .MOV outputs with capital letters now get the correct container.
- High sample-rate sound in MP4 and MOV files is no longer refused when read back.
- 8-bit sound in MP4, MOV and Matroska keeps its correct sign.
- MP4 and MOV files now keep the creation date of the source.
- Interlaced ProRes videos are no longer labelled as progressive.
- H.264 and HEVC files with in-stream settings keep their original tag when rewritten.
- A damaged FLAC file no longer freezes the app for minutes.
- Compressed videos now keep picture and sound in step when trimmed.
- H.264 transport streams with open GOPs no longer lose their video.
- Transport streams with timestamp jumps no longer play frames out of order.
- H.264 transport streams now recover quickly after lost data instead of dropping video.
- A failed export no longer deletes an existing file at the same name.
- IVF videos with two frames at the same time now open.
- A cancelled or failed audio export no longer destroys the existing file.
- A crafted video file no longer makes opening it take seconds.
- Tools can no longer overwrite the source file through a different path spelling.
- A damaged DNxHD video no longer crashes the app.
- Interlaced DNxHR videos no longer show black or green lines.
- A damaged FFV1 video no longer crashes the app.
- Grayscale FFV1 videos now show the correct brightness range.
- Some FFV1 videos that were refused now open.
- FFV1 4:4:4 videos no longer show wrong colours.
- A damaged H.264 video no longer crashes the app.
- H.264 videos no longer show wrong frames after an intra-only first slice.
- 7.1 AAC sound no longer swaps its side and back speakers after a jump.
- Long HE-AAC files now use about half the memory.
- AC-3 sound that changes its channels no longer drops or silences them.
- E-AC-3 extra channels are now mixed in instead of being lost.
- Long gaps in sound no longer use gigabytes of memory.
- Transport stream sound now stays in sync after lost data.
- A damaged Cinepak video no longer crashes the app.
- Bright pixels in some H.264 videos no longer turn black on arm64.
- Film grain no longer shows a blank picture in some H.264 videos.
- A damaged 16-bit palette PNG no longer crashes the app.
- A PNG with a huge width is now refused instead of crashing.
- A damaged WMA Lossless file no longer uses gigabytes of memory.
- ProRes 4444 videos no longer show wrong colours.
- A damaged ProRes video no longer crashes the app.
- Damaged VC-1 videos now hide errors instead of showing garbage.
- VC-1 videos now report their colour information.
- VC-1 videos no longer deliver B-frames late or out of order.
- H.263+ videos no longer break after one PB picture.
- Damaged high-bit-depth H.264 videos no longer show wrongly mended blocks.
- Damaged H.264 videos no longer show glitches from threads reading too early.
- Large HapM frames now decode instead of failing.
- Damaged WMV2 pictures now hide the unfinished rows.
- YUV9 videos now show colours in the right rows.
- A damaged video with zero width no longer crashes the app.
- Damaged VC-1 B-pictures no longer show garbled slices.
- VC-1 videos with edge quantiser settings now decode correctly.
- WMV3 range-reduced videos no longer look washed out.
- A damaged WavPack file no longer crashes the app.
- AAC sound with a long gap after its first packet no longer fills memory with silence on Windows.

#### Developer tools

- One failed translation no longer throws away the whole run.
- Writing translations no longer crashes when a key changes between text and plurals.
- Community items with a missing or bad picture are now rejected before publishing.
- Damaged or oversized Community bundles are now rejected safely.
- Multi-layer presets are no longer accepted into Community.
- One damaged file no longer stops a whole Community batch.
- The full check no longer reports success when some checks were skipped.
- Two checks can no longer take the build lock at the same time.
- A leftover build lock no longer makes the check wait forever.
- Stopping the check with Ctrl-C now stops its background jobs too.
- The translation check now catches broken percent signs in strings.
- The privacy scan now also checks commits not yet pushed.
- Frame rates like 29.97 are no longer cut to 29 in the command line tools.
- Windows output paths in folders with a dot now get the right extension.
- Two reader types with the same name no longer clash in the build.

## [5.1.1] - 2026-11-14

### Added

- Named custom sizes: save as many sizes as you like, each with a name, on a second page of the size row in New project (swipe left). The tiles take the size's shape, long names scroll, and holding a tile offers Rename and Delete.
- Use anyway: features this phone may struggle with (Optical flow High, AI Smooth, AI Enhance, AI background removal 2.0 and export sizes the phone's encoder does not list) show a warning icon instead of being locked, and ask before each use.
- Snapping when you drag a layer on the preview: it holds at the centre lines and at other layers' centres and edges, with guide lines and a small vibration, like the Move pad.

### Changed

- Crop: a small crop box is zoomed in so it is easy to adjust, and the view fits it again after each drag.
- Alight Motion import: Mirror, Matte Choker, Luma Stamper and Glow look the same as in Alight Motion, and Chromatic Zoom Blur looks very close. Projects made in AbsentMotion look as before.
- Phones with an Adreno 735 graphics chip, such as the Poco F6, start with OpenGL, since effects, text and the selection outline drew wrongly with Vulkan.
- The app's links point to absentmotion.com.
- Compatible version: the About page says which features ask first, instead of calling them left out.

### Fixed

- Motion Blur on a layer with another effect cut the layer to the bottom right when playback stopped and in exports.
- The finished export screen stayed white in Dark mode.
- The selection outline stayed flat on layers turned by Raster Extrude or Flip Layer in 3D.

## [5.1.0] - 2026-11-12

### Added

- Light and Dark mode: Select your theme on the first start or later in Settings > Editor. System default follows the device live and waits for a running export or job to finish. Dark covers the whole app, Home included, and switching fades smoothly.
- Vibration: the app's haptics also work when the system touch vibration is off, while Vibration is on in AbsentMotion.
- Time Remap: a Remap tab in Speed keyframes which moment of a video shows, to speed it up, freeze it or play it backwards inside one layer.
- Tools inside the editor: a Tools tab in the + menu, and Tools in the left rail on a computer. Compress, Trim, Extract Audio, Make a GIF and the Video Downloader add their result to the project.
- Video Downloader on Windows, Mac and Linux, with a one-time add-on.
- Video Feedback Frame by Frame: each copy shows the layer one frame earlier, videos included, so movement leaves trails. On a video the nearest copies stay sharp, and phones with more memory keep every copy sharp.
- Page Curl and Scatter Repeat effects. Page Curl's Follow Shape curls a round picture or a 3D model from its own edge.
- 3D Text: a tile in the 3D and Text effects that adds Raster Extrude, which turns a text layer into solid 3D letters.
- Turn 3D effects on the preview: with a 3D effect's settings open, drag on the preview to turn it; two fingers twist it.
- Effect previews: an effect's page opens with a big, sharp preview. Moving effect pictures play at 30 fps (12 fps on the Compatible build).
- Community bundle: Project Bundle in Export adds a title, a thumbnail picked with Choose thumbnail, a description, tags and a name. The thumbnail is square, with smooth scrubbing and a square you move and resize on the picture.
- Bundles folder: pick a folder once and every project bundle saves there.
- Hold to pick: hold the three dots on a project, slide to an entry and let go to run it, with a small vibration for each entry you pass.
- Bottom bar: a soft highlight when a tab is pressed, and hold and slide along the bar to switch tabs, with a small vibration for each one.
- Community tab on Home. Sharing arrives in 5.2.
- Favourites show a filled star with a small pop.
- Alight Motion import: Page Curl, Scatter Repeat and Ring (as Torus).

### Changed

- Tablet layout: in landscape the editor has tool rails on both sides and a side panel that stays in place, Home has a bottom bar with a round +, and New project and Export open in a centred card with a pill button. In portrait the same rails run full height with a fixed panel under the timeline. Move & Transform shows the numbers on top and a bigger pad, dial or ruler below, Media and Audio are grids, Home shows one row per project, and pressed buttons get a soft rounded highlight.
- Smaller app: the Android download went from about 80 MB to 62 MB (Compatible: 72 MB to 52 MB). Other languages unpack when picked, and background removal downloads on first use.
- Simpler Transform: four tabs on phones and tablets, double-tap Move for the pivot, and 3D rotation in the Rotate menu.
- Smoother menus: the effects panel and effect pages slide in from the right, and projects open with a soft zoom.
- Clearer Settings: an open section is shaded.
- Font filters: a cleaner filter menu in the font picker, with a Popular / Alphabetical switch and a proper language menu.
- 3D models: the 3D effects category is greyed out for them, since a model is already 3D.
- Updates on a computer: they install themselves after the download and close every open window first, and the next start says what went wrong when one fails.
- Windows updates: AbsentMotion's own installer, about 12 times faster than the Windows installer (about 11 seconds instead of about 2 minutes 15 seconds).
- Windows installer: keeps files you added to AbsentMotion's folder, names the program that keeps a file in use, and asks before an older version replaces a newer one.
- Mac updates: the app replaces itself.
- Optical flow frame interpolation: sharper at every level.

- Faster video export on a computer: the next frame is drawn while the graphics card finishes the last one (about 90 to 104 fps with effects on an M4 Mac), with the same frames.
- GIF export uses every core: a 1080x1920 GIF of 75 frames takes about 0.7 s instead of 3.1 s, with the same file.
- Image sequence export uses several cores: PNG about 4.5 times faster and JPEG about 3 times.
- Particles, ASCII, Palette Map and Retro Dither keep their fixed pictures on the graphics chip on Android, so they draw about 12% faster.
- Moving or scaling many selected layers is about 3.5 times faster, and the editor redraws less while a project plays.
- Android: projects open faster and stutter less right after the start, with a start-up profile for the app's own code.
- Mac: the app starts faster with Java's start-up class archive, like on Windows and Linux.
- Windows: PCs without a graphics-card video encoder export H.264 and HEVC with x264 and x265, for better quality than Windows' basic encoder.
- Computers: picker thumbnails read big photos at a reduced size, HDR, 10-bit and see-through video frames convert on several cores, and a video the graphics card refuses opens faster.
- Computers without a graphics card: frame blending, optical flow, motion-blur smoothing and Datamosh run on the processor instead of failing.
- Phones narrower than 384 dp: layer panels and the colour picker are drawn slightly smaller so they fit.
- Project checks and release tools: the quick check takes about 30 s instead of 140 s, the privacy check is stricter, and the release script stops early on a missing key or a failing check.

### Fixed

- Pre-render: pressing the button while it renders stops it and keeps the frames, and pressing again continues from where it stopped. A finished pre-render turns off and on with a press, a red (outdated) one clears with a press instead of staying red, and a copy Android frees in the background no longer leaves the button red.
- Export button on tablets: no white rectangle on the round orange button when pressed.
- Selected layer: tapping or clicking it again drops its focus.
- Parenting: a child stays attached when the parent turns or is resized, also when the pivots differ.
- Fonts on a computer: fonts with a space in their name can be used and deleted again, and Google Fonts such as Open Sans no longer turn into Roboto.
- Text: the preview can zoom out while a text box is edited.
- Tools: after a tool on the second page of a layer's tools, the tools stay on that page.
- Tools in the + menu: closing a tool returns to the Tools tab, and Back closes the tool instead of the project.
- Block Noise, Block Dissolve, Dissolve, Static, Glitch, Beat Glitch and Datamosh: the block size changes each block in place instead of zooming the whole pattern.
- Frame Interpolation: thin lines no longer break up into patterns with Optical flow at Medium.
- Smoothing a Time Remap clip: a trimmed clip keeps the right moments, and a clip played backwards keeps its motion blur.
- Rigged 3D models: a rigged GLB model now comes in standing up; models already in projects keep their orientation.
- 3D models with effects: Pixelate, Vignette and other effects no longer cut off or darken a turned 3D model.
- Effects panel: no white flash when it opens.
- Motion Blur: fast moves blur into one smooth streak that trails behind the layer, and the paused preview shows the real blur.
- Press highlights on phones: rounded buttons, tabs, switches and chips light up in their own shape instead of a white rectangle.
- Small phones (360 dp): every layer panel, the colour picker and the Add menu fit on screen.
- Long languages such as German and Russian fit in the editor's tabs, chips, headers and labels.
- Dark theme: the export progress bar, the heat warning, Cancel and the Done seek bar are readable, and a few switches and checkboxes are visible again.
- Visibility: the eyedropper ring, the save-colour +, the fog swatch marker, the NEW and AI badges, the active speed chip and the "Still working" overlay are easier to see.
- Screen readers: about a dozen buttons that had no label now have one.
- Motion tracking: no crash when the point count changes while a tracker box is held.
- Saving: a save that runs out of memory is kept and retried, with a warning, instead of being dropped.
- Pre-render: a resumed render's percentage carries on, and turning a partial copy back on is instant.
- Tablets: selecting several layers no longer blocks the bottom of the timeline.
- Turning a 3D effect on the preview is undone when the system cancels the gesture.
- Auto captions: the font browser shows "Loading font" while a font downloads.
- Tools: the Video Downloader add-on card no longer freezes at "Downloading" after switching tabs.
- Tutorial: Start and Continue no longer go dead after a double tap, and leaving it no longer restarts it at step 1.
- Effect settings: Keyframe and Easing no longer start on a hidden setting.
- Community bundle: with 8 tags the other tags dim, and a typed tag is kept.
- Import: big bundle thumbnails and huge Adobe Animate (FLA) library pictures no longer risk running out of memory.
- Import on Android: running out of memory after reading a project shows "Import Failed" instead of closing the app.
- Home: the changelog button stays in place when switching tabs.
- Japanese and Thai: the theme step's footer no longer says "language".
- Theme: the device theme is only followed with System default, and picking System default applies it at once.
- Status bar on Android: readable on the Export screen and after rotating, split screen or changing the font size.
- Navigation bar with three buttons: it follows the app's colours (Android 8.1 showed white buttons on white).
- Android 8: the keyboard no longer pops up over the editor when you come back to the app.
- Android 14 and newer: preview and thumbnail caches are freed again when memory runs low.
- Video Feedback on three or more video layers: every layer shows its trail (the third showed none and decoded every frame again).
- Export: one failed export no longer keeps later exports on the slow software encoder until a restart, and the check after export no longer calls a good file wrong when the decoder is busy.
- Damaged projects: an extremely deep project file or an absurd particle burst is refused instead of crashing or hanging the engine.
- Android 8 (Compatible): a small memory leak when a video surface cannot be made.
- Linux: no crash on the first hardware-decoded video frame on Ubuntu 22.04 and 24.04, Debian 12 and Mint.
- Auto Captions on a computer: no crash on processors without AVX2.
- Exports on a computer: large exports to slow or external drives no longer fail with "stalled" at the end.
- Mac: webcams that report 30 fps start.
- Quitting during Compress, Reverse, GIF or a download no longer leaves ffmpeg or yt-dlp running.
- Windows installer: reinstalling over a leftover folder works, a busy app is never force-closed by an update, the app opens again after a failed update, new and network folders work, and damaged files and files in use get clear messages.
- Updates: "Not now" on a ready update no longer shows "the update was stopped" on the next start.
- Computers: opening a stray .xfl file no longer zips its whole folder first, and a rare crash at start is gone.
- Computers: hardware video decoding keeps enough frames and falls back to software when frames cannot be copied, a video with an unknown frame rate plays past its first frame, and Frame Blending on High no longer starts a new decoder for every frame.
- Linux install: Ubuntu 24.04 and Mint 22 use libasound2t64.


## [5.0.4] - 2026-11-10

### Added

- Changelog: the notes icon on the Home screen, the button on the About page and What's new in Settings open the full list of changes at any time.
- Compact Settings: the version, Check for updates and What's new are at the top, and Report issue and Suggest a feature sit side by side.
- Frame for groups: the new Frame tile picks which frame of a group or asset shows, with keyframes, like the Frame Picker in Adobe Animate.
- What's new lists every fix: the section and group headers stay at the top while you scroll, so you can close a long list at any point.

### Changed

- Edits and drags: finishing an edit or a drag no longer writes out the whole project on the main thread, so big projects stay smooth.
- Closing the editor: the project is saved once, in the background.
- Edits with effects: edits that change no effects skip the effect and link checks.
- Text on Android: the project is no longer read back after every edit.
- Many layers at once: an edit on a multi-selection does one pass instead of one per layer.
- Playback with a layer selected: the tools, top bar, panels and handles no longer redraw on every frame.
- Timeline: keyframes, cuts and labels are worked out once instead of on every frame, and the hover highlight follows a wheel scroll.
- Video scrubbing on Android: scrubbing forward over a video keeps up instead of freezing.
- Video playback on Android: one render per new video frame instead of two, and one picture copy less with Vulkan.
- Animated text spacing: no longer rebuilds the scene on every frame.
- Groups: their contents are shared instead of copied for the camera, 3D and copies.
- Project list: opens without reading every project file first.
- Home: loads the list once, keeps the thumbnails, and keeps its scroll position after you close a project or switch tabs.
- Effects browser: keeps its scroll position when you come back from an effect or swipe between categories.
- Timeline pictures: the layer picture no longer blinks during a colour, effect or point drag, and video strips stay during a pinch zoom.
- Effect tiles on Android: show at once instead of after a blank frame.
- Big photos: a larger graphics cache, so they are not uploaded again on every frame.
- HDR video: tone-mapped on several threads.
- Media tab: video lengths are read in parallel and picture sizes from the file header.
- Window resizing: smoother.

### Fixed

- Pixelate, Mosaic, Pixel Tiles, ASCII and Halftone: they cover the whole layer: blocks at the edge no longer vanish, so the layer no longer looks cropped and zoomed in, and nothing sticks out past the layer.
- Tile Shift, Tile Rotate, Hexagon Tile Shift and Hexagon Tile Rotate: tiles at the edge of the layer no longer leave holes.
- Adobe Animate (.fla): a moving object comes in as one layer with keyframes, so moving it no longer snaps back to where the file had it, and several symbols or pictures on one Animate layer each keep their own layer.
- Animate rigs: graphic symbols keep every frame (mouths, eyes, hands), and the frame the file picks is keyed on one layer.
- Alight Motion colours: wide-colour (Display P3) photos in imported projects look as they do in Alight Motion.
- Old Alight Motion imports: a project imported with an older version shows a one-time tip to import it again for the latest look.
- Timeline zoom on desktop: resizing the window, dragging a divider or switching to the wide layout no longer resets the zoom to fit and 0:00.
- New project on desktop: the timeline fits the first clip instead of staying fully zoomed in.
- Mouse wheel on rulers: turning the wheel over Size, Skew, Tilt, Camera or Shape is one undo step, not one per notch.
- Screen timeout: the phone screen stays on while a project plays.
- WebP pictures: they can be added, and effect choice pictures load.
- Rotated photos: photos with a rotation tag look the same on desktop and phone, and desktop projects made before are repaired when opened.
- Pre-render: a finished pre-render is kept, and exports, screenshots and thumbnails no longer clear the preview cache.
- Dropping a video or picture on Home: starts a new project instead of "Import Failed".
- Dropped files: they are taken as a copy, so the folder you drag them from never deletes them.
- Full-screen viewer: scrubbing no longer starts a new ffmpeg for every mouse move.
- Export: the list of encoders is rebuilt when it was cleared.
- Still pictures: import, version history and Export still no longer leave video decoders open.

## [5.0.3] - 2026-11-09

### Added

- One-step updates on the desktop apps: Settings > Updates > Download update > Install and restart saves the project, closes, installs the new version and opens it again. It works for the Windows MSI, the macOS app (a new `-update.zip` next to the DMG), the Linux user install, AppImage and `.deb` (the system asks for the password once); a protected macOS folder still opens the installer.
- Desktop updates are only installed when the release carries a signed list of its files (`update-manifest.json` and its signature).
- Android 12 and newer install an update without a confirmation dialog when nothing is open in the app (otherwise it waits for a tap on Install), and a notification opens the app afterwards.

### Fixed

- Android update: a finished download no longer installs and closes the app while you edit or export.
- Update install on Android: the update asks for a tap when notifications are off, so the app never just vanishes.
- Cancel update: cancelling "Waiting for Android to install the update" now really stops the install.
- Update notification: the full text shows, it is removed when you open the app, and it follows the app language.
- Linux AppImage update: it no longer replaces another program's AppImage by mistake.
- Safer desktop updates: an update without the signed list is now always refused.
- Mac update: Install and restart now works on macOS 11 too.
- Install and restart: the window no longer freezes while the update is unpacked and checked.
- Closing dialog: Esc or X on the "Installing the update" dialog now cancels it like Not now.
- Update dialog: Enter does the same as the highlighted button, and wrong texts in the update steps are fixed.
- Hidden download on desktop: the dialog comes back when a hidden download finishes or fails.
- Update leftovers: old installers, staged copies and logs are cleaned up, and a finished download is reused.
- Update clean-up: clearing the update folder can no longer delete files elsewhere through a link.
- Windows update: folders with square brackets work, and the update no longer waits on the wrong program.
- Linux .deb update: it checks the app came from the package and waits while another install runs.
- Update failures: an empty or unknown result from the update helper now shows as a failure with a reason.
- Background export: it keeps running with the screen off and when the app is swiped away.
- Long exports: Android's 6-hour limit no longer cancels an export while you are watching it.
- Export in the background: if Android refuses to start it, the Export button works again instead of staying busy.
- Cloud backup: big folders such as the downloader and compress files are left out, so backup no longer fails.
- Closing the editor: it no longer closes a project you opened a moment later.
- Restoring after the app was stopped: it no longer clashes with a tap on another project.
- Help: opening Help no longer crashes when the system WebView is missing or updating.
- Camera: switching to Video no longer crashes on phones that cannot do video with that camera.
- Media access: the app no longer keeps long-term access to files when Keep a copy is on.
- Compatible build: starts with OpenGL and only switches to Vulkan after a safe test shows it draws correctly.
- Compatible build crash notice: the Vulkan test crashing on some phones no longer shows "closed unexpectedly".
- Graphics check: a graphics check that could not run is no longer treated as passed.
- Edit Points and Pen Tool: they hit the right spot on tablets in the wide layout.
- Crop: dragging a crop handle no longer closes the app when the other side is cropped to 99%.
- Deleted layer: after the selected layer goes away, preview taps and the canvas view keep working.
- Select all and Trash: the panel and canvas view reset properly when nothing stays selected.
- Timeline on desktop: pressing the selected clip, keyframe or trim edge no longer closes the open panel.
- Size: the ruler, keypad and pinch can grow a layer that was set to size 0.
- Multi-select bar: the last buttons are no longer cut off on narrow screens.
- Z drag: dragging Z in Position moves at the same speed on every screen density.
- Preview touches: a cancelled touch no longer counts as a tap or a finished drag.
- Preview mode panel: the seven toggles stay usable when the preview is short.
- Text fields on desktop: clicking the timeline or preview ends typing, so shortcuts no longer go into the field.
- Alt and mouse wheel: it no longer ends a gesture half a second later.
- Group and element handles: resizing with a canvas handle no longer drifts when the pivot is off-centre.
- Reset canvas view: the two-finger double tap works with a slower first tap.
- Small desktop window: the workspace no longer fails when the editor area is very short.
- Timeline row drag: on a short phone window it no longer also scrolls the page.
- Desktop inspector and ruler: null objects show the right icon and rulers without a lower limit draw ticks.
- Dialog previews on desktop: after Presets, Freehand, Track motion or Template, the preview returns to normal.
- Paste style: it keeps the timing, speed, loop and volume of audio layers and groups.
- In and Out animations: they follow the layer when you trim or extend it.
- Ungroup: a sped-up group keeps every layer and its animations at the right times.
- Ungroup length: the project length updates at once after ungrouping.
- Undo and redo: the message inside an open group describes the real change, and the playhead stays valid.
- Shake transition: it no longer writes a useless rotation setting.
- Speed 2x, 3x, 5x: a sped-up clip no longer ends with an extra held frame.
- Speed keyframes: toggling a curve between keys no longer crashes with an odd value.
- Speed on late layers: changing speed on a layer starting very late no longer crashes.
- Duplicate and paste: copies of a layer that follows the layer below follow the right layer.
- Deleting the last layer of a file inside a group: the unused file no longer stays in the project.
- Opening a group: a group with a broken length no longer crashes.
- Frame screenshot: the picture saved to the gallery is no longer deleted when you enter or leave a group.
- Template editor: slots inside a group seek and highlight at the right time, and the preview stays centred after a resize.
- Tiles (Blocks): they fill the whole screen when a layer or group is moved, partly off the canvas, or mirrored.
- Tiles with Glow: the full-screen fix also works when the layer has Glow or another effect that reads the background.
- Effects at the edge: Blur, Glow, Drop Shadow, Flip and Tiles use the part of a layer just outside the screen.
- Tiles on big layers: they use far less memory.
- Groups with Mirror, Kaleidoscope or Offset: they look the same as in 5.0.2 again, and Tiles on groups keep outlines.
- Fixed-size groups: they keep their frame and resolution when their content is recorded.
- HDR video on desktop: it is tone-mapped, like on the phone.
- Wide-colour photos: Display P3 photos no longer look dull on the phone.
- Picture selection on desktop: clicking a transparent part no longer selects the picture, and its outline is hit.
- Desktop video scrubbing: scrubbing backward no longer shows an older frame.
- Desktop video errors: one bad frame no longer ends the clip until you seek back.
- Desktop pictures: a picture file changed on disk while it is open no longer risks a crash.
- Deeply nested groups: very deep nesting no longer crashes the engine.
- Desktop graphics: a slow software-only Vulkan driver is no longer used as the GPU.
- Camera on desktop: the camera no longer slowly eats memory.
- Desktop video seeking: the desktop preview and export show the right frame for files with a start offset.
- Audio effects: Add Audio Effect opens the Audio page, Voice filters shows as a folder, and Back leaves the panel.
- Eye button: the eye button in the audio effects panel has its normal size.
- Desktop export: it stops with an error instead of repeating or dropping frames.
- Desktop export space: free space is checked on the export drive too, and a full drive fails early.
- Project package: export refuses a package too big or with too many files to import again.
- Package size: the estimate now counts AI originals and model files.
- Emoji import on desktop: emoji written as numbers are no longer corrupted.
- SVG import: files from Adobe Illustrator and files with a byte-order mark now import.
- Import on phone and desktop: both read project files the same way.
- Compress: clearing the "Aim for a file size" field and typing no longer gives ten times the value.
- Discord preset: small low-resolution videos are no longer refused as too long.
- Tools Save: repeated taps no longer save duplicates, and closing the sheet no longer shows a false failure.
- Saved location: tools no longer say "Saved to Movies/AbsentMotion" on Windows and Linux.
- Trim and GIF range: the frame strip is no longer mirrored in right-to-left languages.
- Trim: picking the same video again resets Fast mode.
- Backup and restore: Stop pressed at the last moment is reported correctly.
- Restore stopped: the message now says correctly that nothing was changed.
- Restored backup: a restored backup can no longer crash the project list.
- Deleted project: it leaves the list at once and can no longer be opened.
- AI Smooth: a slow-motion clip is no longer baked again every 1.5 seconds.
- AI Smooth limit: the message names the real limit, the frame count, not "5 minutes".
- AI Smooth on Android 8 to 10: it no longer fails at the end when the sound has no samples in the range.
- AI Smooth on desktop: it no longer holds up memory clean-up while it works.
- AI Enhance and video cut-out: a looped clip is processed from where its loop starts.
- AI results: replacing the media of an AI result no longer brings the old media back.
- Photo cut-out: pictures that are turned are cut out upright.
- AI video tools: they no longer fail at the very end of some clips.
- Reverse on desktop: it keeps all of its sound, no longer fails on some clips, and no longer duplicates frames.
- Reverse on rotated clips: a clip with a rotation tag is no longer turned a quarter turn.
- Reverse on long clips: long high-resolution clips show a clear message instead of "Check failed."
- Home: it returns to the tab you were on after you close an asset.
- Shared project: opening one no longer switches away from Tools.
- Downloader: install keeps running when you leave Tools, and New project cannot be tapped twice.
- Waveforms: a failed waveform load tries again later.
- Old tool outputs: compressed files older than a day are cleaned up.
- What's new: a patch without its own notes no longer shows the 5.0 notes again, and no stray symbols show.
- Capital letters and dates: they follow the app language, not the phone's language.
- Damaged project on desktop: it opens the right Version history dialog.
- Menus and labels: the menu, file dialogs and several labels follow the app language.
- Opening several projects at once: uses one window instead of several full copies.

## [5.0.2] - 2026-11-08

### Added

- Round Corners on every shape, including shapes drawn or edited point by point.
- Options for the newer shapes: gear teeth, depth, width and hole, heart notch and point, ring thickness and sweep, sun rays, cloud bumps, crown points, ticket holes, arrow and outline thickness and more. They can all be animated, and the less common ones sit behind Advanced.
- Phone and Panel shapes with border, camera, header, columns and rows.
- Edit Points on a shape with options turns it into points; Undo brings the options back.
- Multi-select bar: Trim start, Split and Trim end next to the move-to-playhead button.

### Changed

- Edit Points and Pen Tool open inside the editor: the top bar, the play bar and the timeline stay and only the bottom panel changes; the preview keeps its size.
- Dragging a point trails the finger a little and hides the other point markers while it moves, like Alight Motion.
- The effects actions of the multi-select bar moved into its More menu; Stretch Timing stays in the clip's long-press menu.

### Fixed

- Pinching several selected layers follows the fingers and stays put when you let go.
- Desktop: the Transform inspector showed only Rotate; all six tabs show again. Cut-off captions and labels, blank names of unnamed layers and stretched Crop rows are fixed, and a layout test now checks every panel at four window sizes.
- Windows: overlay, multiply, hard-light, darken and soft-light blending drew hard diagonal blocks in the preview on Vulkan graphics when the view was not on whole pixels.
- Tilted layers: the selection frame no longer stretches into a long band, tapping beyond a tilted layer does not select it, Align, Distribute, Fit and Group no longer throw it far away, and point markers and motion path dots are not mirrored behind the camera.
- Parent chains longer than 16 layers are placed the same way by the editor and the engine.
- Project packages no longer report the app's own shape attributes as unknown parts, a medium named like the import marker is not deleted, and 3D model file names stay valid on Windows.
- Phone and Panel line up with the other shapes on the last page of the shape menu; the zoom button is hidden where the view is fixed.

## [5.0.1] - 2026-11-08

### Added

- Move several selected layers together: with two or more layers selected, a box goes around all of them; drag anywhere in the preview to move them, and its corner dots make them bigger or smaller together. A pinch does the same.
- High-detail 3D models (Settings, Playback): 3D models can keep up to 100,000 triangles instead of 50,000. Adding a model with more than 50,000 asks first; the setting turns it back down.

### Changed

- A new group's anchor point sits in the middle of what is in it, so a new group rotates and scales in place.

### Fixed

- Projects, templates and presets brought back by Android's own backup after a reinstall showed the date 21 January 1970.
- Group corner and side dots grew and shrank a group around the middle of the canvas instead of the middle of the group.
- A group's thumbnail in the timeline was a white rectangle; it shows what is in the group now. Drawing layers had an empty thumbnail.
- Desktop: the effects "..." menu (Copy and Paste Effects), the Transform reset menu, the multi-selection Effects and More menus and the audio effect menu opened at the far left of the window instead of at their button.
- Updating from 4.x straight to 5.0.1 shows the 5.0 What's new.
- Groups no longer cut off what is inside them at the canvas edge: a group made smaller or moved shows the parts that were outside, and its box goes around all of it, as in Alight Motion.
- Ungroup no longer makes layers that followed the group (parented to it) jump; they keep its movement.
- Restoring a backup: a project whose imported font had to be renamed comes back as a copy that uses the backed-up font instead of being skipped. On the desktop, AI cut-outs, enhanced clips and other AI files point at the restored copies when the backup is restored in another folder or on another computer.
- Exporting an image sequence again under the same name puts it in a new folder, Name (2), instead of mixing the frames of both.
- Desktop: a video whose sound starts later than its picture keeps the sound in its place in playback, waveforms and exports.
- Desktop: a long sound mix no longer stops a video export as stalled before the picture starts, and the export checks for room for the sound first.
- Desktop: bit rates Opus and AAC cannot make in mono are no longer offered.
- Desktop: exporting a big project does less work for each frame when no text in it animates.
- 3D models over the triangle limit were simplified far more than needed (a 237,000-triangle phone kept only 5,600 triangles) and lost their sharp edges; they now stay close to the limit and keep hard edges.
- 3D model faces with many corners, such as a phone's notched screen, are split into triangles that stay inside the face.
- Inside a group, 3D layers and tilted pictures keep the project's depth order, so a picture placed on a phone model no longer goes behind it.
- The import report no longer lists settings the app writes itself, such as the Scale lock, as not recognized.

## [5.0.0] - 2026-11-07

### Added

- AbsentMotion on the computer: a desktop version for Macs (Apple silicon and Intel), Windows and Linux. It runs the phone's own editor, effects and export, laid out for a mouse and a keyboard, with a media library, an inspector, a mouse timeline, right-click menus, keyboard shortcuts, files dropped into the window, linked folders, the webcam, export in the background and in-app updates.
- Windows: a per-user installer (.msi) with Start menu and desktop shortcuts, for 64-bit Windows 10 and 11.
- Linux: a .deb package and an AppImage, each for arm64 and x86_64. They run on glibc 2.35 or newer (Ubuntu 22.04, Debian 12 and later).
- Text effects: Text Shake (letters shake on their own as Shake, Jitter, Wave, Circle or Wobble, or only some letters at a time), Text Blips (types the text out with a blip for each letter, eight voices, heard in the preview and the export) and Font Weight (animate the weight of variable fonts, imported ones too).
- ASCII effect: any layer as text art made of letters and symbols, with six presets.
- Depth order: with a camera, layers in 3D are drawn by their distance from the camera, and the camera can tilt and orbit around the scene. New projects have it on; older projects keep their look until it is turned on. A 3D layer tile lets flat layers take part.
- Light layers: Ambient, Directional and Point lights with colour, intensity and falloff, up to four at once, shade 3D models, 3D Scatter and 3D Fracture.
- Linear Repeat, Radial Repeat, Grid Repeat and Repeat Along Path: Delay per copy, and Random Position, Rotation, Scale and Opacity for each copy.
- Parenting Helper and Scale Assist effects (Move). Alight Motion projects that use them, or the 3D orientation of a layer, now import.
- Groups: Edit Group opens a group, the top bar shows where you are and leads back, and Ungroup in the layer menu puts the layers back.
- Group Re-timing: the gear of an open group has Re-timing (Off, Freeze, Stretch, Loop, Repeat & Stretch, Blank), and the copy and paste menu sets its intro and outro flags.
- Stretch Timing (More actions of a multi-selection) makes the selected clips longer or shorter together; their animations stretch with them and videos play slower or faster to fit.
- A clipped layer shows a small hooked arrow in the timeline that points down to the layer it is clipped to.
- Swipe an effect in a layer's effect list to the left to delete it, and swipe left or right inside an effect category for the next or previous category.
- Deep Glow, HSL and Drop Shadow effects.
- Alight Motion presets keep more effect settings when they are imported: Light Glow Blend, Soft Glow outside glow, Chroma Key Defringe, Long Shadow Solidity, Electric Edges Strength, Fractal Warp Intensity, Offset, Parallax and Screen Space, Gradient Map Saturation, Edge Glow Strength and Tint, and Smooth Bevel. Edge Glow, Fractal Warp, Chroma Key, Soft Glow and Electric Edges look closer to Alight Motion after import.
- Tools tab: Trim (Fast without re-encoding, or Exact), Extract Audio (M4A or MP3) and Make a GIF (up to 30 seconds, three sizes, three frame rates, loop or play once).
- Tablet layouts for big screens in portrait and landscape: panels beside the preview, a taller timeline, grids on the home screen and tool screens in two columns.
- Audio layers have a Mark Beats tile.
- Puppet Pin: pins curl the picture smoothly, pin types Position, Bend (with rotation and scale) and Stiff, Triangle Density, Mesh Expansion and Sway.
- Effect presets: a Presets button on an open effect, a picture for every preset, and favourite presets that show first in the Favorite strip.
- Several selected clips stretch and split together.
- Colour palettes in every colour picker on the phone and the desktop (Fill & Color, the full picker, frame and shadow, gradients, text, lights, captions and effect colours): make palettes from a picture (its 8 main colours, or every colour of a palette picture AbsentMotion exported) or from palette files (.gpl, .ase, .pal, .act, .hex), add, duplicate and delete colours, sort them by hue, lightness or saturation, lock a palette, and export it as a PNG strip, .gpl or .ase. Eight built-in palettes are locked; make a copy to change one. Palettes are kept in backups. On the desktop, a palette file dropped on the window joins the library.
- Real 3D part two: Camera Options > Camera View has Sort, By layer or By piece. By piece sorts the pieces of 3D Scatter and 3D Fracture, the faces of 3D models and particles with Depth one by one among the other 3D layers, so objects that pass through each other overlap where they should. Mix pieces with other layers, on the 3D Scatter, 3D Fracture and Particles cards and in Model Options, keeps one layer whole. Pieces that cut through each other are not split, and groups do not mix with the layers around them.
- Adobe Animate import: .fla files from Flash CS5 on (and XFL folders on the desktop) open through the normal import, Choose file, Share or Open with. Shapes, symbols as groups, pictures, classic tweens with eases, alpha, tint and brightness, masks and MP3 sounds on the main timeline come over; the import report lists them and what was left out, such as text, ActionScript, shape and motion tweens, filters and camera layers. Older binary .fla files get a message that says so.
- Chromebooks with Intel or AMD chips have their own x86_64 files, -foss-x86_64.apk and -compatible-x86_64.apk. The in-app update picks the right file, and the download page lists them. The Video Downloader is not in these files.
- Desktop window bar in the app's colours with the system's own window buttons, and a menu button with File, Edit, View, Playback and Help.
- Desktop media belongs to each project; right-click a folder and choose Pin to all projects to see it everywhere. Search lists the folder first.
- Desktop level meter for the whole project, right of the buttons on the left; with nothing selected, the Inspector shows the project settings and the list of layers.
- What's new: the first start after updating to a version with release notes shows what changed, once, with links to report problems.
- The level line under the play bar shows the left and right channel; tablets held sideways also show a level meter at the top left of the preview.
- Effect help on the desktop opens in its own window inside the app.
- 90 and 120 fps projects.
- Saved custom sizes in New Project and in the project settings.
- Copy and Report on crash and error screens, with links to GitHub, Discord and the bug report form.
- Join Discord: a button on the About page and links in Settings and the Tools tab.
- Desktop: Alt+Left and Alt+Right jump between bookmarks; comma and period nudge the selected clips.
- Linux: a .tar.gz with an install script for any distribution.
- Effects library: swipe left or right on the Recent and Favorite grid to switch, or press and hold the two small icons and slide your thumb.
- Eight new languages: Korean, Chinese (Traditional), Chinese (Simplified), French, German, Italian, Polish and Ukrainian, with the help pages and picture captions in each. Phones set to Chinese for Taiwan, Hong Kong or Macau get Traditional Chinese.
- The preview renders ahead while you pause, starting at the playhead and growing outward, and a thin green line at the bottom of the time ruler shows the frames that are ready. Settings has a switch to turn it off.

### Changed

- Adjustment Layer is now called Copy Background and sits in a new Other category. Projects that use it keep working, and searching for "adjustment layer" still finds it.
- Effect presets left the grid of the effects library; searching a preset's name finds its effect. The New category lists the effects of 5.x.
- While a gradient is being edited, dragging on the canvas moves the nearest gradient dot instead of the layer.
- Effect and border card headers are lighter.
- If the app closes while Vulkan or OpenGL is starting, the next start uses the other one.
- On Samsung phones, when Auto Blocker may be stopping an update, the update message says so and how to turn it off for the install.
- The source code has one folder per platform: shared, android, pc, macos, windows and linux.
- Linking a layer to a parent or unlinking it no longer adds keyframes: the layer keeps its own animation and stays where it is at the playhead.
- A short tap on an effect's reorder grip opens the effect; hold the grip to move it.
- Opening an effect card or an audio effect moves it up to the top as it opens, and the other cards slide out of the way; closing it puts it back in its place.
- Electric Edges from Alight Motion: Thickness widens the edge into a glowing band and a keyframed Seed crackles on every frame, as in Alight Motion. Projects saved before 5.0 keep their look.
- Desktop file and folder pickers use the system's current dialogs on Windows and Linux.
- Help on tablets opens in a wide panel with the pictures beside the text, instead of a phone-sized card.
- A change to one layer now throws away only the prepared preview frames of that layer and of the layers parented or linked to it, instead of all of them.
- Desktop: editing and scrubbing respond sooner, with less waiting on each step and on video frames.
- Phones and tablets: editing a project that has a video no longer waits for the video on every step; the exact frame follows when it is ready.
- Phones and tablets: compiled graphics programs are kept between launches, so effects stutter less the first time they show after a restart.
- The bug report, feature request and Discord links in Settings, Tools and the report window follow the project's README, so they stay current; long Google Forms links work too.

### Removed

- The Play build. Play installs move to the foss build when they update, and keep their projects and settings.

### Fixed

- A thin light line could show along the edge of the canvas.
- 3D Scatter, 3D Fracture and the 3D shape effects such as Cube turn with a tilted or orbiting camera like other 3D layers, and the light on Scatter and Fracture pieces stays the same when the camera rolls or zooms.
- Puppet Pin keeps the parts it pulls in from outside the canvas, also when the layer has Glow.
- On computers set to a language with decimal commas, projects could show layers in the wrong place.
- A damaged frame near the end of a video no longer freezes the rest of the clip.
- Two layers using the same video play and export smoothly.
- The background preview no longer stops for good when a project is still loading.
- Full motion blur in the preview no longer risks freezing weaker tablets.
- Long chains of linked values no longer freeze the editor.
- The background preview redraws a clipping mask, a path follower or Displacement Map when the layer under it changes.

### Licence

- 5.0 and every later version are released under GPL-3.0. 4.4 and earlier stay under Apache-2.0.

## [4.4.1] - 2026-11-01

### Added

- Fill & Color > Media works on shapes: fill any shape with a photo or a video.
- Separate Bug Report and Feature Request forms, with a link to each in Settings.
- The Tools tab says more tools are coming, with links to suggest one.

### Changed

- After swiping between the two tool pages, the first tap works straight away.
- Photos show the AI button on page 2.
- The Video Downloader is greyed out until its 25 MB add-on is downloaded; tapping it first explains what it does. On tablets it is centred, with two columns in landscape.
- Reset position, scale, rotation and the rest clear that setting's keyframes instead of adding one.
- A new project from the Assets tab starts as an Asset.

### Fixed

- When YouTube asks to confirm you are not a bot (often on a VPN), the Downloader showed the video as pictures; it now says what happened.
- On Android 8 and 9, Screenshot, Compress and the Downloader could fail to save until storage access was allowed elsewhere.
- Undo, then Redo of a Screenshot could bring back a picture whose file had been removed.
- The README and store text said 184 effects; there are 207.

## [4.4.0] - 2026-11-01 - The last 4.x

### Added

- A Tools tab on the home screen with Compress (videos and pictures to Low, Medium, High, Custom or a Discord size, with a full-screen before-and-after preview) and a Video Downloader (YouTube, Instagram, TikTok and more; needs a one-time 25 MB add-on).
- Speed curves (Montage, Hero, Bullet, Jump Cut, Flash In, Flash Out or your own points) and a Speed ruler from 0.05x to 100x.
- Reverse for video clips, sound included.
- Screenshot: saves the frame of a video or GIF under the playhead at full size without effects, to the gallery and as a new layer; deleting that layer within 10 seconds removes the picture again.
- Effects: Particles (with depth), nine Beat effects, Liquid Glass, Video Feedback, 3D Scatter and 3D Fracture. Stroke Taper also tapers the Stroke of lines and shapes.
- Nine transitions: wipes in four directions, clock wipe, glow, swirl, pixelate and noise dissolve.
- Several selected layers can get the same effect, animation or preset at once, and a transition on every cut between them.
- Auto caption outlines with a thickness and colour, and custom caption colours.
- Background removal: choose what to keep, with Softness and Grow / Shrink; Background removal 2.0 uses a newly trained model (ai-models-3).
- Pre-render, help pages with pictures, and Spanish (Spain), Urdu and Japanese.

### Changed

- The tools sit on two pages; Crop, AI, Auto Captions, Reverse and Screenshot are on the second. Move & Transform opens on Basic Controls.
- Export Cancel stops at once without asking. About links open the project page and the website.
- A phone that draws pictures wrong with Vulkan switches to OpenGL by itself after a one-time check.
- The previous background-removal model is deleted after the update.

### Fixed

- Video clips showed black on some older phone GPUs.
- Large or detailed SVG files took minutes to import.
- The screen went black for a moment after choosing a language on the first start (Android 12 and older).
- Pictures from the Video Downloader kept their original date.
- Auto captions could be up to a second off; speed could reach almost 0x; very fast clips could disappear; picking an effect while searching pushed the screen up; exact effect search matches now come first; and more.

### Licence

- 5.0 and every later version will be released under GPL-3.0. 4.4 and earlier stay under Apache-2.0.

## [4.3.0] - 2026-10-30 - Compatibility

### Added

- OpenGL ES 3.0 support: phones without Vulkan 1.1, or with a broken Vulkan driver, run AbsentMotion through OpenGL. It is used automatically when Vulkan cannot start, and Settings > Graphics can switch to it. Preview, export, motion blur, Smooth and Datamosh work on it; the heavy AI tools are locked on OpenGL.
- The Compatible version runs from Android 8, and a new Compatible 32-bit file (`-compatible-32bit.apk`) covers phones with a 32-bit system.
- Retro Dither and Pixel Tiles effects. Palette Map gets 17 preset palettes, palettes imported from pictures and from ASE, ACT, GPL, PAL, HEX and Paint.NET files, and 23 dither patterns including Floyd-Steinberg and Atkinson.
- New effects that also open Alight Motion projects using them: Energy Beam, Grunge, Hexagon Array, Luma Stamper, Matte Fringe and Key Spill Cleaner.
- Chromatic Zoom Blur effect. Color Wheels gains an Offset wheel and a By Brightness style; Split Tone gains shadow and highlight levels and a Gradient Map style. Halftone gains a Two Color style, Mirror a Flip style, Matte Choker an Invert switch, Flip Layer an Axis, Colorize a Saturation setting, Gradient Overlay an Offset and Exposure a Brighten See-Through Parts switch.
- Link several selected layers to one parent at once.
- 3D Extrude and 3D Shape follow the 3D rotation of their parent.
- A Report issue link in the app menu for people without a GitHub account.

### Changed

- Alight Motion projects look much closer to Alight: photos keep their colour space, adjustment layers keep soft edges and reach past the layer, effect directions turn with rotated layers, and many colour, blur and distortion effects follow Alight's measured look. More than 30 more Alight effects import (44 effect ids), including the 3D shapes, Flip Layer, 360 Reorient, VR Player, Tunnel, Drawing Progress, Stroke Taper, Mirror, Matte Choke, Bump Map, Iridescence, Hex Tile, Colorize, Text Transform, Lift Gamma Gain and Split Tone.
- The import report lists only what did not come over.
- Borders in Frame & Shadow open and close smoothly, and a new border unfolds out of Add Border.
- Export time left starts from the estimate, counts down smoothly and learns from past exports. The choppy playback prompt is gone.
- Crop: borders, effects and Move Along Path use the cropped picture. Transform has Basic and Advanced controls. 3D models keep their textures when simplified.
- Shutter Blur, Motion Blur, shadows, borders and blends use less memory; big photos shown small no longer shimmer; AI frame interpolation uses all fast CPU cores; dragging and sliders stay smoother on big projects.
- The Play version stays through 4.x and ends in 5.0. A Play install shows a notice on its first two starts, and its updater moves to the foss file when a release has no Play file.

### Fixed

- 62 bugs, among them: a black preview after a graphics error; a broken project in a backup restored as if it were fine; deleting a project could delete media a damaged recovery still needed; replaced sped-up or looping template videos lost their length; AI video carried the whole clip's sound; decoders could hang on some files; preview copies could come out black; relinked clips stayed marked missing; a child layer jumped when its parent's scale went through zero; the Border tab went empty after its open border was removed.

### Credits

- Thanks to [TrueMotion](https://github.com/Mushroom65/TrueMotion) by Mushroom65, a project based on AbsentMotion, for feature ideas, including the Particles effect planned for 4.4.

## [4.2.1] - 2026-10-29

### Fixed

- The app no longer crashes on the home screen when you come back to it after Android closed it in the background.
- Typing both Left and Right (or Top and Bottom) in the Crop keypad keeps both values; the first one was limited by the old value of the other side.
- An export stopped because the app was swiped away from recent apps now says "The export did not finish" instead of disappearing without a word.

## [4.2.0] - 2026-10-28 - Stability & Bugs

### Added

- GitHub: a bug report form that asks for the version, build, device and steps.
- GitHub: a feature and effect request form, so requests arrive in a clear shape.
- GitHub: an issue chooser that points to private security reporting and the guide, with blank issues turned off.
- Text Along Path, in the Text effects, sets text along an arc, a circle or the outline of the layer just beneath it (draw any path with the pen and put the text above it). Position, alignment, baseline shift, letter rotation and direction are settings that can be animated, and the arc and circle have handles on the canvas. Each letter keeps its shaping, font and colour emoji; right-to-left text keeps its order.
- Puppet Pin, in the Distort effects, bends a layer with pins. Turn on Add Pins and tap the layer, then drag a pin on the canvas or type its position; pins you do not move hold the layer in place. Each pin can be animated with keyframes, put back or deleted, up to 32 pins, with a Falloff setting: higher values keep the bend close to the pins you move, lower values spread it smoothly over the layer.
- Photos and videos have a Crop button: drag the corners, the edges or the whole frame on the canvas, pick Free, 1:1, 4:5, 3:4, 16:9 or 9:16, or type each side. The crop is a new Crop effect (Key), so it can be animated, rounded and feathered, works on any layer and leaves the layer where it is.
- Transform has a Pivot tab: X and Y boxes, a grid for the corners, edges and centre of the layer, a trackpad, and a marker on the canvas that can be dragged. Moving the pivot keeps the layer where it is, its child layers stay put, and the pivot can be animated. Reset Pivot is in More, and Reset Transform also resets the pivot.
- Updates download inside the app. When a newer version is found, the update dialog shows its version and download size, and Download update fetches the matching Latest, Play services or Compatible app file from the GitHub release with a progress bar, Cancel and Try again, instead of opening a browser.
- Before installing, the app checks the download against the SHA-256 published with the release and checks that it is the same app, the same version type, newer than the installed one and signed with the same key. Anything else is deleted and not installed.
- Android always asks you to confirm the update. If installing updates from AbsentMotion is not allowed yet, the app explains why and opens the Allow from this source setting as soon as you choose Download update, before anything is downloaded; the download starts when you come back with it turned on, and the setting is checked again before the install. Devices that already allow it are not asked. Your projects and settings stay as they are.
- An update download that loses its connection tries again by itself and continues where it stopped.
- If AbsentMotion is closed during an update download, the next start offers to continue it.
- The update dialog says when the connection is metered, for example mobile data.
- `tools/device_matrix.py` runs the emulator checks on a chosen emulator, or boots a matrix of Android versions, including one with 16 KB memory pages.

### Changed

- The small dots around a selected picture or video have a bigger grab area, so they are easier to catch. On small layers the area stays smaller so the layer can still be moved.
- The Rotate tab always shows the 360 degree dial for turning a layer in 2D, also on tilted layers; 3D turning stays on the Tilt tab.
- The New category in Effects only lists effects from the last five updates, so older effects no longer carry the NEW tag.
- The Curl effect thumbnail rolls up and back down instead of jumping back to the start.
- The Transform tabs are now Move, Rotate, Size, Tilt, Skew and Pivot: Rotate comes before Size. Each tab shows its name under the icon.
- The corner and side handles on the canvas scale a layer around its pivot, so the pivot stays still.
- The Size ruler keeps gliding after a flick, like the Tilt and Skew rulers.
- Whether width and height are linked is remembered for each layer, saved with the project and undone with Undo. With the link off, width and height keep their own values, also in keyframes.
- Cut-outs now drop faint haze and stray specks away from the subject, so less of the old background shows as a ghost.
- Updates check free space before downloading and before installing, and first remove leftover files of other or abandoned updates.
- Copies installed from Google Play, or signed with another key, say where their updates come from instead of downloading one in the app.
- Release checks refuse APKs that are not signed with the release key, and the full check also checks that the native libraries are aligned for 16 KB memory pages.

### Fixed

- Selection dots on a full-width picture can be grabbed at the screen edge; Android's back gesture no longer takes the touch.
- A photo, video or sound picked in the file picker is no longer lost if Android closes the app while the picker is open.
- Restoring a backup keeps a changed template or preset as a separate copy instead of skipping it silently, and no longer swaps in a different font of the same name.
- A backup now fails, instead of saying "saved", when a file disappeared while it was being written.
- Importing a scene keeps Move Along Path and other layer links when layer numbers have to change.
- The export check compares the video and the sound separately, so a short track can no longer hide behind a long one, and it also compares the first frame.
- When the phone cannot play an export back to check it, the done screen now says so.
- Saving an animated layer to My Elements no longer crops it, for example a long bar that rotates.
- Adding many beat markers no longer freezes the editor for a moment.
- Cut-outs: a memory read past the end, a result made from a grey placeholder after a low-memory moment, and a cancel that was ignored are fixed.
- Exporting a still or GIF on a low-memory phone can no longer close the app.
- Cancelling and restarting an update download no longer deletes the new download.
- The speed panel's four retime buttons and the point editor's controls have names for screen readers, and the point handles are easier to hit.
- Camera: closing or going back offers to discard a recording instead of saving it.
- Starting an export, or going back while an AI job runs, can no longer leave the app stuck; a stalled export is stopped with a clear notice.
- Retained media with a name ending in .part or .tmp is no longer deleted when the app starts.
- A cancelled layer reorder no longer commits, and the preview no longer restarts on every rendered frame.
- The first keyframe is no longer a dead zone when trimming.
- Importing: texture names with spaces in OBJ models are kept, project numbers are reserved safely, glTF triangle strips and fans are read, and root SVG opacity is applied.
- Damaged or oversized project files and unreadable indexes no longer block cleanup or use up memory.
- Large font sizes no longer cut off the new-project rows.

## [4.1.2] - 2026-10-27

### Changed

- Auto captions open as a scrolling panel over the lower part of the editor instead of covering the whole screen. While captions are being made, the panel shows only the progress, the time left and Cancel.
- The text editor keeps the keyboard open while you type, move or resize the text, and pick a size, a colour or a font from the strip. Only the tick, Back and the full font list close it; the number keypad and the full colour picker hide it and bring it back when closed, and it comes back only if it was open before. The tick uses the app's accent colour.
- Tapping the timeline ruler just above the Add menu closes the menu. Dragging and scrubbing there still work.
- Version History has square, app-coloured panels with clearer rows, buttons and confirmations.
- In the tutorial, the Add button shows one red pulse with a white flash, the white pointer glides from one control to the next, and steps that ask for a drag or a scrub finish when you lift your finger.
- Settings show the installed version under Check for update.
- Rays is redone: rays use the layer's own colours, reach further from the Center and follow the bright parts more closely. It has new Threshold Add and Blend controls and a Style choice. Effects already saved in projects keep their old look (Classic); new effects use Standard. Imported Alight Motion Rays use Standard and now keep their Threshold colour and Blend.
- In host benchmarks on a Mac GPU, the new Rays costs 1.12 to 1.17 times the old one per 1080 x 1080 frame; there are no phone numbers.

### Fixed

- A cancelled export or export-size estimate could leave the editor preview frozen until the project was closed.
- Preparing preview frames in the background no longer redraws the unchanged preview after every frame it prepares.

## [4.1.1] - 2026-10-26

### Fixed

- Photo and video thumbnails on the timeline no longer fall back to stripes for a moment when rows scroll back into view or another picture or font loads. A thumbnail is only reused while its file, the engine and the fonts are unchanged.
- During the tutorial's play and scrub step, the clip tools and the add button can no longer be used.

## [4.1.0] - 2026-10-26

### Added

- The editor prepares preview frames by itself while it is idle, starting at the playhead. An edit only clears the frames it changes, and preparation pauses during playback, gestures, export, high temperature and while the app is in the background.
- Captions open full screen with a choice of clip or whole project, a progress bar with the time left and a Cancel button, and Auto captions on video and audio clips. A more precise multilingual speech model (about 82 MB) is an optional download.
- Voice filters are a category of the audio effects.

### Changed

- Motion Blur and Shutter Blur draw layers that do not change during the shutter once instead of once per sample; in host benchmarks of blur-heavy scenes, exports were 1.09 to 1.65 times faster.
- Prepared preview frames follow the preview's Fast or Full motion blur choice, and exports keep the chosen quality.
- The tutorial only lets the current step's control be used, marks it in red, and hides the other editor controls from screen readers.
- Error messages, default layer names and effect names follow the app language and change right away after a language switch.
- Offline Help is available in all 14 languages, and many translations were corrected.

### Fixed

- The preview no longer shows an empty picture while a video frame is still loading, or a frame from an older seek.

## [4.0.1] - 2026-10-25

### Changed

- Swipe the Transition button left to hide it until the next timeline scrub; Settings can move it into the preview area.
- Transition and animation thumbnails use the existing bundled photo images, and their grids compose visible tiles as needed.
- Export filenames start with the project title on each visit and can be edited. Image and video settings, including current-frame PNG, offer fresh random numeric names.
- Export no longer shows the temperature stat or a successful playback-check message; thermal protection and verification warnings remain active.
- Release tooling checks APK signatures across supported Android versions, native-library packaging and alignment, and matching app versions and certificates. The signing helper uses pinned build tools and each APK's minimum Android version.
- The animated GIF decoder test generates its own ImageIO fixture instead of depending on a removed documentation image.

## [4.0.0] - 2026-10-25

### Added

- A **5-minute tutorial** in its own practice project, offered after the first start and in Settings.
- **Render preview**: when playback is choppy, the editor offers to render the project so it plays smoothly, in sync with the sound.
- **AI background removal 2.0** for pictures, an optional download of about 62 MB, and **exports that keep going in the background** with a progress notification.
- **Moving several clips at once**, and **Move to playhead** for several clips (the first press keeps their gaps, the second lines them up).
- **Smoothing updates itself** after small trims and asks after big changes.
- A **sound library** with search, sorting, albums, artists and folders, **From Files** for any folder, and **animated GIFs** as looping clips.
- **Fonts** in TTF, OTF, TTC and WOFF, **typed values** with fine-tuning and double-tap reset, **mouse and trackpad** timeline scrolling and zoom.
- **Bengali** and **Persian** (14 languages), and about 115 more **Alight Motion effects** on import, with new Noise, Raster Transform, Solid Matte, Smooth Edges and Simple Starfield effects.

### Changed

- **Exports with Motion Blur** are about twice as fast, **Glow** about ten times faster on older devices, and dragging layers in **big projects** does a third of the work.
- The app follows the phone's **font size**, Arabic and Persian read **right to left** in the editor, and **screen readers** can use the timeline.
- **Tablets** edit text in a side panel and open full screen when started sideways; **portrait exports** on older tablets are about twice as fast.
- A **stuck export** stops with a clear reason, the export check catches **black or frozen** pictures, and **time estimates** learn from each export.
- **Failed saves** keep the newest edits.

### Fixed

- **Exports freezing** on older devices with Motion Blur or Echo over heavy effects.
- **Backups made on Android 11** being damaged, **unsaved edits** lost after a crash, and **damaged projects** opening blank.
- **Smooth** losing the clip's sound, **Scatter Field** using gigabytes of memory, long **MKV and WebM** exports running out of memory, and interrupted exports left behind as broken files.
- **WAV exports over 4 GB**, **WebP lossless** on Android 9, **AV1** format details and custom **export sizes**.
- Crafted **project, SVG and font files** crashing the app, and a shared project showing another project's pictures.
- Sounds in groups cut off, **looped clips** freezing after a split, split **path followers** and **groups** losing their path or timing, and **Undo** losing a step.
- The **number keypad** with Bengali, Hindi and Thai digits, **motion tracking** with size-less parents, 3D model names with accents, and the tutorial offer covering the Import complete window.

## [3.3.2] - 2026-10-24

### Changed

- **Camera and 3D layers**: touch editing now follows the camera, and **tablets** get the wide Home layout with search.
- **AI Smooth** works on trimmed clips, and **AI Enhance** and AI Smooth keep the clip's **sound** in more formats.
- **Backup, weekly backup and the camera** ask for storage permission on Android 9, and **WebM and MKV** are greyed out on phones without an Opus encoder.
- **Stroke** works on drawings and groups, and **Thai, Lao, Khmer and Burmese** text can animate by word.

### Fixed

- **Exports with sound** failing on Android 9 and 10, and a shared file without read access crashing the app.
- **Deleting a project** removing AI results another project still used, and **version history** stopping after a wrong phone date.
- **Static**, Flicker and Glitch turning to stripes after about 20 seconds, Glitch smearing a layer's edge across the frame, doubled **glows**, and **Film Grain** sliders doing nothing.
- **Timecode** frame numbers, **Frame Rate** and **Random Jitter** timing, and Count Up/Down reading "1.000,5".
- **Outside borders** showing through see-through fills and text, and **Repeat** borders staying in place.
- **Splitting a group** breaking echo, reverb and voice effects in exports, **editing shape points** making open lines vanish, and **speed presets** on trimmed clips.
- **Looping sound** clicking in the preview, **Quick sharpen** doing nothing, **Faces** failing on 4K and rotated clips, and AI Smooth showing a frozen frame or "encoder busy".
- A stray keyframe from the **fill tab**, text layers renamed by opening a panel, the colour editor staying open after Undo, the Parent menu reopening, timeline zoom resetting, and the playhead stopping between frames.
- Hindi and Tamil word endings swallowing spaces, wrong arrow direction in Arabic, Filipino plurals without the number, a double tap starting two exports, and the GPU AI switch turning off after unrelated crashes.

## [3.3.1] - 2026-10-23

### Changed

- Cut-out **borders, strokes and shadows** follow the visible part of the picture, and tapping the **empty area around a cut-out** no longer selects it.
- **Video cut-outs** move with the clip's effects, like shake and Random Displacement.
- **AI Smooth exports** use far less memory.
- **SVG imports** are more accurate (holes, fills, gradients) and big files import faster.
- A **failed media copy** shows a message, and the **camera microphone notice** can be tapped to ask again or open Settings.
- Android 9 asks for **storage permission** before the first export, and the **update check** ignores the AI models download.

### Fixed

- A **crash** and an **Android low-memory close** when exporting with AI Smooth.
- A **crafted backup** erasing app data when restored and then deleted, and a restored backup leaving projects without their media.
- **Cut-off project files** opening as half a project, and shared projects opening web addresses by themselves.
- A cancelled export leaving video previews switched off, and leftover files from stopped exports and cancelled copies.
- **Splitting a clip with a mask** losing the mask, moved clips gaining or losing a frame, and transitions leaving a gap after a split.
- Pasting a mask on its own, Reset Position and Flip on parented or animated layers, keyframes missed on a layer's first frame, list reordering that scrolled by itself, and pinch zoom drifting.
- Motion Blur looking dark on the first frames, drawings made of single taps disappearing, and text stroke outlining the text box.
- The editor not recovering after the phone's graphics reset, sound that kept playing after a quick pause, and a rare sound crash in Reverb and Echo.
- Mark beats running out of memory on very long clips, huge SVG files crashing the app, and AI Enhance leaving half-written files or missing faces in rotated clips.

## [3.3.0] - 2026-10-22

### Added

- A Compatible version for Android 9, 10, 11 and 12, published as its own file. Features it leaves out (Optical flow
  High, AI Smooth, AI Enhance) are shown with a lock and the note "Needs Android 13 (Latest version)".
- The Frame Rate effect (formerly Time Quantization, setting Frames/sec) makes any layer move at a lower frame rate,
  video included, for a choppy or stop-motion look. Old projects open unchanged.
- Frame Interpolation has Low, Medium and High for Frame blending and Optical flow, and a help sheet that says which
  phones suit each. Medium gives the same result as before.
- A Motion Blur export option (Off, Low, Medium, High) that smears moving video like a camera shutter, also when a clip
  already has the export frame rate.
- Smooth on a video clip, in its Speed tools: the in-between frames are made once and kept with the project, so the
  preview and every export show them. The original clip can be brought back.
- AI Smooth, made on the phone, as a fourth smoothing method.
- AI Enhance for video clips.
- A Help screen in Settings with the whole guide offline, and a ? on every effect that opens its help page.
- A documentation and download website that recommends the right file for the visitor's phone, with a phone checker
  and a page for every effect.
- A clear message instead of a crash when a phone's graphics cannot run the editor.

### Changed

- Tablets: the Add menu uses the full width for videos, pictures and shapes, and in landscape the clip tools are a
  narrow column at the right edge.
- Exports on phones with a small video chip free the editor's video players first, fall back to another encoder when
  one is busy, and the result screen always shows the exported video.
- Exports below Android 13 are about a third faster, and the export time estimate accounts for heavy effects.
- AI work runs on the processor unless the graphics chip is known to handle it safely.
- Error messages are in plain words instead of codes.

### Fixed

- Old Time Quantization effects without a value showed 5 fps in the settings while playing at 8.
- The hardware video encoder of some phones refused every export.
- The too-large project file message said 32 MB while the limit is 16 MB.
- Restoring an AI-changed clip lost its media details.

## [3.2.0] - 2026-10-22

### Added

- An Audio category in Effects for clips with sound: Reverb, High Pitch, Low Pitch and Voice Filter, with ten voice presets
  (Helium, Deep, Bass Boost, Full Voice, Vocal Clarity, Echoey, Ethereal, Underwater, Cheap Mic, Telephone) that stay
  editable as one effect. The Effects button of an audio clip opens only the audio effects.
- Reduce Noise asks what to clean: a voice recording, wind and rumble, or music and mixed sound.
- AI changes (reduced noise, removed backgrounds, video cut-outs) show in the effects lists, and reduced noise and removed
  backgrounds can be undone there with one tap.
- A short note says what Undo or Redo just changed.
- Copy chosen effects and paste them onto every selected clip at once. The selection bar has an Effects button with
  Paste All Effects.
- Emoji are drawn in full color in every kind of text, and Settings > Editor > Emoji Style chooses between the phone's
  emoji and the built-in Android emoji.
- Random Displacement moves by itself: a new Speed setting moves the pattern over time, and each seed moves differently.
- Screen readers can read and set every slider and name the shutter, color swatches and media tiles. The launcher icon
  supports themed icons.

### Changed

- Runs on Android 13 and newer (was Android 14) and on phones with Vulkan 1.1 (was 1.2).
- The app is smaller: the release build leaves out code it never uses (about 70 MB down to 51 MB).
- About 60 effects are closer to Alight Motion: defaults, missing settings and behavior in the color, key, blur, noise,
  stylize, distort, text, move, repeat and 3D groups. Projects saved before keep their look.
- A clip moves only when it is held and dragged; a plain swipe across a selected clip scrubs the timeline.
- The timeline keeps its scroll position after you leave a clip, and selecting a clip centers its row.
- Google Fonts are downloaded only when you pick one; opening a project that uses them asks first.
- A video export starts at the project's own frame rate.
- 5.1 and 7.1 sound is mixed down to stereo instead of losing the center and surround channels.
- Captions for long recordings are made in parts, so they no longer run out of memory, and photos are loaded at the size
  the project needs instead of the largest size the phone allows.
- The app's English uses one spelling (US), and export estimates of an hour or more read naturally in every language.

### Fixed

- Split and duplicated clips appeared at the top of the layer list instead of directly above their source.
- Splitting or trimming the start of a group, element or template restarted its content.
- Pictures and 3D models disappeared from an export when the app was paused during it.
- Sharing or opening a file started a second copy of the app inside the other app.
- Sound kept playing when another app took over the sound or the headphones were unplugged, and trimming a clip during
  playback let its edge slide away.
- Groups with a speed or Time Quantization could show blank frames at cuts, and the video inside a quantized group ignored
  the quantization.
- A clipped layer ignored its blend mode, the motion path of a parented layer was drawn in the wrong place, and fit,
  align, distribute and snapping were wrong for parented layers.
- A video decode that timed out during export reused an earlier frame, Export anyway failed on deleted videos, a package
  export could not be cancelled in the middle of a large file, and the Done screen waited for the template copy.
- Restoring a backup could bring back projects that cannot open, and the Android cloud backup went over its 25 MB limit
  and saved nothing.
- A damaged caption model made captions fail until it was removed in Settings; it is now downloaded again.
- AbsentMotion .absproj packages were imported as templates instead of projects, and a crafted 3D model file could use
  hundreds of MB of memory.
- Many smaller fixes from a full code review.

## [3.1.1] - 2026-10-20

### Changed

- Motion Blur works like Alight Motion's: it blurs the layer along the way it really moves, from its keyframes and from
  motion effects such as Auto-Shake and Oscillate, with Tune, Position, Scale and Angle. The old fixed directional blur is
  now called Smear, and older projects keep their look.
- Random Displacement placed after a Repeat effect gives every copy its own offset, as in Alight Motion.

### Fixed

- The timeline showed the keyframes of every effect and setting of a layer together: while editing one effect, another
  effect's keyframes were shown, highlighted and moved with it, and all of an effect's settings moved as one bundle. Now
  only the keyframes of the setting you are editing, or of the open effect, are shown, highlighted, dragged and stepped
  through.
- Motion Blur did not react to shakes or any other movement.

## [3.1.0] - 2026-10-20

### Added

- Move a clip in time by holding it and sliding it left or right, or by dragging a clip that is already selected. It snaps
  to the playhead, other clips, keyframes and bookmarks, and one undo puts it back.
- Turn 3D objects with your fingers on the Rotate and Tilt tabs: one finger turns them, two fingers twist them flat. The
  Rotate tab of a 3D object shows X, Y and Z values to type and keyframe.
- The camera works like Alight Motion's: once a project has a camera, the preview shows the world around the frame and the
  camera as a box with an X, a selected camera's angle of view changes with a pinch, Camera View starts at 100 % zoom,
  camera clips are pink, and Camera Options gain a Z trackpad, a Size tab and a view cone.
- Camera Moves for a camera: Push In, Pull Out, Orbit, Pan, Dolly Zoom and Handheld, written as keyframes you can edit.
- Crash logs in Settings, each with the time and one sentence saying why, a Copy button and Delete all. After a crash the
  app says once when and why it closed.
- An optional update check, asked once: the app can look up the newest version on GitHub when it opens, and Settings has
  Check for Update. When a newer version exists, crash and error messages say it may already be fixed there.
- Alight Motion projects keep their Glow, Block Noise and Bend effects when imported.

### Changed

- Glow works like Alight Motion's: Radius, Alpha, Hardness, Color and Blending Mode, drawn as a halo around the shape that
  grows smoothly from 0. Glows in older projects are converted.
- Bend works like Alight Motion's: a positive angle bends left, the bend is one even curve and it follows the layer's
  rotation. Older projects are converted and keep bending to the same side.
- Block Noise blocks grow and shrink with the layer, and Block Dissolve's size is in pixels, both as in Alight Motion.
- Datamosh has a Start and an End in seconds instead of a Start and a Length.
- Every ruler works like a tape measure: swiping left raises the value. Move & Transform lists Size above Rotate.
- The Animate button is a round button in the bottom-right corner of the preview, the Media tab's search is a Search
  square under Camera, the Object page has icons, and the keyframe button has a new icon.
- Effects and audio effects lift and slide when you reorder them, menus and sheets animate, tiles react when pressed, and
  drags and snaps give a light vibration.
- Settings are grouped into Editor, Playback and preview, Projects and media, and Backup.
- Chroma Key and Luma Key have animated thumbnails.
- GIF and image exports are checked after saving, and the GIF and audio-only time estimates follow the real work.

### Fixed

- Opening Easing on a linear or bezier curve crashed the editor.
- Bending left with Bend cut the layer off, and Datamosh painted a picture's, shape's or text's edge colour over the whole
  canvas.
- Glow jumped to full brightness as soon as it was above 0.
- The selection box of an imported SVG or a background-removal group covered the whole canvas.
- Layers with effects were cut off at the canvas edge in the camera's world view.
- The Pulse, Wobble and Rotate loop animations ignored their size, swing and speed and used the effect's defaults.
- Effects: Glitch, Halftone, Ripple and several 3D objects could draw broken pixels; Directional Blur left a grey fringe;
  Unsharp Mask brightened flat areas; Dark Glow was too dark and Soft and Light Glow ignored the colour's transparency;
  Flicker's Mode did nothing and is gone; Pinch folded over at high strength and now follows Alight Motion's curve;
  Displacement Map's Edges did nothing with Layer Below; Radial Wipe's feather crossed the start line; Noise Displace only
  moved along a diagonal; step keyframes on Spin and the other speed motions drifted; and Move Along Path's Inset switched
  sides on S curves.
- Tall projects such as 1080 x 2400 were marked as unsupported by the phone's encoder at 1080p.
- Fixes from a code review, among them: a restored project linked to the wrong asset; replacing a template's video stopped
  it looping; a failed template media copy silently used the original file; cancelling motion tracking threw away the
  tracked frames; presets left out audio effects; new layers and clips were one frame too long; skipping to the next
  keyframe could leave the project; dragging a parented layer on the canvas moved it the wrong way; the speed keyframe
  button removed every keyframe; Save to My Assets froze the screen; a styled group lost its look when saved as an asset;
  adding a big template froze the screen; and the New Project sheet did not fit narrow phones.

## [3.0.0] - 2026-10-20

### Added

- **120 new effects (175 in total), modelled on Alight Motion's.** Move effects that change where a layer is (Auto-Shake,
  Random Displacement, Random Jitter, Oscillate, Swing, Spin, Pulse Size, Pulse Opacity, Stretch Axis, Offset, Move Along
  Path, Echo Keyframes, Time Quantization, True Motion Blur); Repeat, Linear, Radial and Grid Repeat, Repeat Along Path and
  Scatter Field; 3D objects (cube, box, cylinder, ellipsoid, torus, pyramid, prisms, raster extrude, spherize, tunnel and
  more); text animators (Text Progress, Text Transform, Text Randomizer, Count Up/Down, Timecode) with one-tap presets;
  Drawing Progress and Stroke Taper; VHS, Datamosh, Glass, Displacement Map and many pattern, blur, glow, distortion and
  colour effects. Imported Alight Motion projects keep their Move, Repeat and text effects with their settings.
- A New effects category with NEW badges, animated effect thumbnails, and parent effects that can apply to child layers.
- One-tap transitions between clips and In, Out and Loop animations for any layer, written as keyframes you can edit.
- 3D tilt (X and Y rotation) for layers, and 3D Model layers from `.obj`, `.gltf` and `.glb` files.
- Motion tracking that writes keyframes, animated mask paths for rotoscoping, and background removal for videos.
- An in-app camera for photos and videos, SVG import as editable shapes, and search in the media, audio, asset and project
  lists.
- Audio effects per clip (EQ, filters, reverb, echo, compressor, noise gate, limiter) with ten presets, and a master limiter.
- Export to MP4, MOV, MKV or WebM with H.264, HEVC, AV1, VP9 or APV where the phone has the encoder, audio settings, and
  audio-only export as WAV, FLAC, M4A, OGG or MP3.
- A new export screen: space, size, time and temperature in one stacked block, options the phone cannot make greyed out
  with the reason, a codec warning with a better choice, help for frame interpolation, and a check of every finished video and audio file.
- Project safety: background saving, version history, crash recovery, imported media kept in the project, and backup and
  restore of all projects.
- 12 languages (English, Indonesian, Hindi, Portuguese (Brazil), Spanish, Filipino, Vietnamese, Thai, Malay, Arabic,
  Turkish, Russian), a language screen and an optional device check on first start.
- Slide-to-select layers, frame-accurate snapping, speed-ramp presets and freeze frames, Full, Half and Quarter preview
  quality, a tablet layout and preview copies of heavy 4K videos.
- 50 fonts built into the app; 100 more can be downloaded.

### Changed

- The preview is faster, and the timeline and preview no longer redraw on every played frame.
- MP4 export also works on phones without the `VK_GOOGLE_display_timing` Vulkan extension, writes straight into the
  gallery, slows down instead of failing when the phone is hot, and shows an estimated time.
- The size ruler grows more slowly for big layers. The trim-limit vibration switch is now called Vibration.
- Wave Warp, RGB Split, Pixelate, Posterize, Zoom Blur, Unsharp Mask, Swirl (was Twirl), Pinch/Bulge (was Bulge), Radial
  Wipe, Vignette, Turbulence and Zoom and Spin Streaks use Alight Motion's settings and look; older projects are converted
  when they open. Wave Warp and Pinch leave see-through gaps at the layer's edges instead of stretching edge colours.

### Fixed

- Typing fast in the text box could drop letters.
- Plugging in a keyboard, changing the font size or turning on bold text closed the editor and stopped a running export.
- A keyframe or speed with an invalid number in an imported file could crash the editor.
- Duplicating a project or making a new one on a full phone crashed the app, and a double tap made two projects.
- Projects were opened and saved on the main thread; templates and presets could be left half-written.
- An imported project could link to other photos on the phone and carry them into packages exported from it.
- Auto captions could crash on processors without the newer arithmetic instructions, and the speech model is now checked
  against a known hash.
- Back left the app while the Home menu or search was open; the trim and split buttons jumped as the playhead moved; SVG
  files showed as black tiles; icon-only buttons had no TalkBack names; new media did not appear until the app was
  reopened.
- An imported project showed a blank thumbnail until it was opened once.

## [2.5.2] - 2026-10-20

### Added

- **A red grip and a light tick when a trim reaches the end of its source.** Dragging the end or start grip of a video or
  audio clip past what the file has turns the grip red and gives one very light vibration. A new switch, Trim Limit
  Vibration, in the Home settings turns the vibration off.
- A privacy policy (`PRIVACY.md`).

### Fixed

- Audio stopped a few seconds into the second half of a split clip, or into any clip that starts later than three seconds in
  its file.
- The picture vanished for a moment where one video clip meets the next. The next clip is now prepared before playback or
  scrubbing reaches it.
- Pressing Play and Pause quickly could send the playhead back in time instead of stopping where it landed.
- Effects, borders and shadows on a group are now drawn; they were saved but never shown.
- Invert no longer paints white outside a layer, and RGB Split no longer changes translucent colours at distance 0.
- Removing a parent link, deleting a parent, grouping across a parent, copying or saving a preset now keeps the whole
  animation of the child in place, not just the frame under the playhead.
- Save to My Assets keeps the rotation, animation and parent chain of the layer or group.
- Deleting a project no longer removes imported media that another project or template shares when that other file cannot be
  read at that moment.
- Missing media is relinked only when exactly one file has the same name and size, instead of the first match.
- Replacing a trimmed text video fill with a shorter clip keeps a valid trim.
- Four Android lint errors are fixed.

## [2.5.1] - 2026-10-19

### Changed

- **Android Vulkan 1.2 is stated everywhere.** The manifest, README and store text said Vulkan 1.1 while the engine has always
  needed 1.2; the manifest feature now asks for 1.2, so a phone that only offers 1.1 is no longer listed as compatible.
- GIFs from a transparent project or an element are flattened onto the background chosen in the export options (white by
  default) instead of coming out on black.
- A failed save now shows a message once instead of failing silently, and the project is saved again at the next edit.
- Deleting a project also deletes the AI results (cut-outs, noise reduction, voices) that no project or template uses.
- The projects list reuses the details of projects that did not change, and Home keeps at most 64 decoded thumbnails.

### Fixed

- Coming back from the picker, the share sheet or another app no longer reloads every picture and blanks every preview video.
- A picture that failed to decode is tried again, and a failed video frame keeps the last good frame on screen.
- A project with a frame rate of 0 no longer crashes when opened; imports with absurd sizes or frame rates are refused, and
  imported projects with duplicate or missing layer ids get new ids instead of editing the wrong layer.
- Extending or trimming a clip from the Speed panel keeps a speed ramp instead of flattening it to one speed, and a very
  long layer at the slowest speed no longer overflows its end time.
- Extract Audio from a muted video no longer produces a silent audio layer.
- Replacing a template layer shifts its speed-ramp keys and turns keyframed rotation with the new picture.
- The MP4 size estimate counts video and nested audio, and the missing-media check no longer runs on the main thread.
- Text to speech gives up when the system voice never answers, and the eyedropper no longer crashes when the preview closes.
- The camera ruler fields edit the current layer instead of an older copy of it.
- Several storage errors (creating a project from a template, saving an asset, renaming or deleting a template or preset)
  show a message instead of crashing, and template and preset delete and rename no longer block the screen.
- The edited scene is serialised once per edit instead of twice.

## [2.5.0] - 2026-10-19

### Added

- **Retime keyframes by dragging.** Touch and hold a keyframe diamond on the selected layer's bar, then drag it along the
  clip. Every keyframe at that frame moves together (transform, fill, effect settings and speed), it snaps to frames, stays
  inside the clip, and one undo step puts it back.
- **Extend or move a single clip to the playhead.** When the playhead is off the selected clip, the tool row offers extend
  and move buttons for the left or right edge, as multi-select already did.
- **Export anyway.** Exporting a project whose media is missing now asks to export without it instead of refusing.
- **New effects:** Unsharp Mask, Highlights & Shadows, Denoise and Flicker. Imported Alight Motion projects convert their
  Unsharp Mask, Brightness & Contrast 2, Denoise, Highlights & Shadows and Flicker 2 effects instead of listing them as
  effects this version cannot run.
- **Gradient Map: Scale Brightness** switch, carried over when importing.

### Changed

- **Imported Alight Motion effects match Alight much more closely**, measured layer by layer against Alight Motion: exposure,
  sharpen, colour temperature, colour tune, saturation and vibrance, brightness and contrast, the blend mode of gradient
  effects, the four-colour gradient, Light Glow and Soft Glow. Light Glow now keeps the bright parts before blurring. The
  same effects look different in existing projects where their old maths was wrong.
- Missing pictures and videos draw nothing instead of a checkerboard over the picture.
- The timeline thumbnails of a video are prepared only when their frames change, and the preview video keeps updating while
  you drag speed or trim sliders.

### Fixed

- Sharpen no longer darkens the picture.
- Editing no longer parses the whole scene twice on the main thread, and the display timing history can no longer grow
  without limit.

## [2.4.0] - 2026-10-19

### Added

- **Offline background removal in the free build.** *Remove Background* now works in the `foss` build without any Google
  libraries, using a small model (2.9 MB) that runs on the device. The `play` build still uses Google ML Kit.

### Changed

- Video thumbnails are no longer prepared for clips outside the visible timeline, theme files are read off the main
  thread, and the GIF size estimate measures real encoded samples.
- The unused *Receive from phone* controls were removed from the home screen code.

### Fixed

- **Editing.** Copying styles, layers, elements and curves keeps their media settings, transforms and identities;
  applying a preset keeps unrelated text and media properties; retiming a video keeps nested keyframes and clears stale
  speed maps; canvas gestures and selection handles no longer corrupt a layer's transform; camera rulers add up and
  effect rulers do not drop a step; wheel scrubbing settles and border colours survive the easing screens.
- **Rendering.** Warped edges, camera lifetimes, arrow widths and effects on grouped layers are corrected, media in
  nested scenes is drawn at its local time, and video colour settings and crop bounds are respected.
- **Projects and templates.** Template media and editing state are kept correctly, replacement slots in sped-up clips
  are measured correctly, package imports no longer treat XML media as projects, and photos saved with a mirrored
  orientation before 2.3.0 are corrected when the project is opened.
- **Export and audio.** Export size estimates cannot overflow and use fresh free storage on retry, AAC audio keeps its
  priming and tail samples, and audio preview players are released when a source fails to open.
- **Screens.** Menus and popups stay inside the window, favourite font headers are shown, and labels are consistent.

## [2.3.0] - 2026-10-19

### Added

- **Timeline layer reordering.** Hold an empty part of a timeline row and drag to reorder layers. Dragging near the top or
  bottom edge scrolls the timeline, and a second finger can scroll while you drag.
- **Current Frame as...** On the Export screen, next to Current Frame as PNG, save the current frame as JPEG, WebP
  (lossy or lossless) or BMP.
- **More effects and controls.** There are now 51 effects, including 11 new effects (among them an Adjustment Layer) and
  choice controls. Effect thumbnails use freely licensed photographs.
- **Projects from other editors.** Projects made in another editor now open with their effects turned into
  AbsentMotion's own effects, each editable, and effects keep working when the project is opened again.
- **Smoother exports.** On the Export screen, *Frame Interpolation* can be set to *Frame blending* or *Optical flow*. Video
  clips whose frame rate is lower than the export frame rate (for example 30 or 40 fps clips in a 60 fps export) get
  new in-between frames, and every clip is sampled at the export frame rate, so the whole video moves smoothly. Off
  leaves exports exactly as before. Optical flow can bend thin lines and object edges.

### Fixed

- **Photo orientation and media.** Photos that are mirrored by their orientation data show the right way round, and
  pictures reload when their files change.
- **Video playback.** Video frames keep coming at the end of a clip and after a seek, a video retries after a preview
  decode error instead of disappearing, and a looping clip with no end time plays through.
- **Paths and shapes.** Path commands are read correctly, closed paths keep their curves when reopened, duplicate
  closing points are dropped, the X Mark inner corners are rounded, a shape's centred border is drawn inside its layer,
  and only the visible part of the transparency checkerboard is drawn.
- **Project loading and safety.** Element links inside linked elements are followed, embedded scenes use their own frame
  rate, a failed project import no longer leaves saved projects behind, and deeply nested project files are refused
  cleanly.
- **Text and timeline.** Line spacing applies to text laid out without a prepared layout, a cancelled timeline touch
  ends without a tap or a fling, rows stay clear of the multi-select bar, and layers split into adjacent halves without
  trimming a layer to no frame.
- **Export and frames.** GIF export size estimates are more accurate, image sequence frames are named with plain digits
  in every language, and a picture reloads in place when the app resumes during an export.
- **Stability and effects.** A still whose pixels do not fit in memory fails cleanly, a font change no longer brings
  back an older scene, several effects show updated thumbnails and work correctly, layers with partial opacity blend
  correctly, and a layer's opacity is applied once when its parts overlap.

### Removed

- **Send to Mac and Wi-Fi transfer.** Both features have been removed entirely.

## [2.1.1] - 2026-10-18

### Changed

- The app can now be built from source on Linux, which F-Droid needs. Skia is built from pinned sources with `gn` built
  from source, and a GitHub Actions workflow builds the free (`foss`) APK on Debian. The app itself is unchanged.

## [2.1.0] - 2026-10-17

### Added

- **Text to Speech.** In the Audio tab, choose *Text to Speech*, type text, pick a language and voice, set speed and
  pitch, preview it, and add it as an audio layer on the playhead. The layer is named after the first words of the
  text. Voices run offline, using the voices already installed on the device.

### Fixed

- The on-screen keyboard no longer covers the buttons of the Text to Speech sheet.

## [2.0.0] - 2026-10-17

### Added

- **Auto captions.** Generates caption layers from speech, on the device, with whisper.cpp. The speech model is
  downloaded the first time you generate captions (its size is shown first) and can be removed in Settings. Options
  for font, size, colour, outline, position and words per caption; caption layers are sized to fit any aspect ratio.
- **Bookmarks and Mark Beats.** Tap the time readout to add or remove a bookmark at the playhead. *Mark Beats* in the
  layer menu detects the beat of an audio or video layer and drops a bookmark on each beat.
- **Full-screen colour picker** with a colour wheel and RGB values, an eyedropper that samples the preview, and saved
  colours that persist.
- **Gradient tab** rebuilt, with handles on the canvas for the gradient's start and end, and gradient and image or
  video fills for text.
- Font strip: the order stays fixed while it is open, and when it opens again the most-used fonts come first.
- *Upload XML files* switch in Settings; the upload card on the home screen is hidden until it is on.
- The home screen shows *Projects*, the add button and *Templates*, in that order.

### Changed

- Text with a gradient or an image fill is drawn (it was invisible in some imported projects), together with its
  borders. A gradient is spread over the text box and an image fill is clipped to the glyphs.
- The *Border & Shadow* panel is rebuilt with a thin switch, colour swatches and aligned rows. Sliders across the app
  are thinner. Text bars on the timeline are yellow.
- The effect browser hides internal, deprecated and experimental effects and effects that do not apply to the selected
  layer type, and sorts the rest by name. Projects that use a hidden effect still render it.
- Updated to Kotlin 2.4.21 and Gradle 9.8.1; the Android build has no compiler warnings and unused code was removed.
- Release builds are made with `tools/release.sh`.

### Fixed

- Two or more layers with blend modes in one frame smeared the backdrop on some Vulkan GPUs. The renderer now copies
  the destination for blending (a patch to Skia, `tools/skia-patches/vulkan-dst-read-copy.patch`).
- Text inside groups lost its font and wrapping.
- Deleting a project could delete media that other projects still used.
- A project file that begins with a byte-order mark was rejected on import.
- Malformed imported files could produce invalid numbers; these are now guarded against.

## [1.0.0] - 2026-10-12

First complete feature set.

### Projects and library

- Home screen with the project list (grouped by date, sort by name or date, duplicate, delete, thumbnails), a
  new-project sheet (size, frame rate, background), reusable elements, templates and presets, and a settings drawer.
- Import of scene XML files and project packages from a file picker, from the share sheet and from "open with". Media
  in a package is copied into the app; media that cannot be found is shown as a grey checker and can be replaced.
  An import report lists unknown elements, effects the app cannot run, missing media and missing fonts; nothing is
  removed from the file.
- Elements: save a layer as an element, add it to other projects, edit the original, convert an instance to a group,
  unlink it, set re-timing (freeze, stretch, loop, loop and stretch, blank) with intro and outro marks.
- Presets: save the effects and keyframes of a layer, preview them, apply them to another layer in one undo step.
- Templates: replace media in a template, fit, stretch or fill, trim video, and continue to the timeline.

### Editor

- A timeline with layers for shapes, text, images, video, audio, freehand drawings, groups, null objects and cameras;
  scrubbing, zoom, trimming, splitting, reordering, hiding, multi-select, grouping, group masks and exclusions,
  clipping masks, layer parenting, label colours, snapping on the position pad, looping playback, and undo and redo
  for every edit. Copy and paste carries timing and media.
- Gestures on the preview: drag to move, corner handles to scale, side handles to stretch, two fingers to move and
  scale, tap to select; two-finger pan and zoom of the canvas; preview modes (pixel, grid, solo, camera).
- Move & Transform (position, rotation, size, skew), Colour & Fill (none, solid, swatches, gradient, image or video),
  Edit Shape, a number keypad, project settings, and animated transitions between panels.

### Keyframes and easing

- Keyframes for position, rotation, size, skew, opacity, fill colour and every shape and effect parameter; diamonds on
  the timeline; skip buttons that stop at keyframes.
- Easing: cubic Bezier, bounce, elastic, cyclic, random, steps and elastic steps, edited on a graph with handles, with
  presets, reverse, previous and next stretch, and copy and paste of a curve.

### Shapes, drawing and text

- 54 built-in shapes with editable parameters.
- Freehand drawing (pen, brush, fill, eraser), vector drawing with point editing, and convert to outline.
- Text layers with alignment, spacing, wrapping and a font browser: fonts are downloaded from Google Fonts when picked;
  you can import font files and mark favourites.
- Borders (inside, outside, centred), shadows, strokes with caps, joins and end decorations, linear, radial and sweep
  gradients, 25 blend modes and opacity.

### Media and audio

- Image and video layers with fit, fill and stretch, trim, split, speed, time remapping, thumbnails and a media info
  panel.
- Audio layers, a mixer, waveforms, volume, *Extract Audio* from a video, and an offline mix for export.

### Effects

- An effect browser and parameter panels with rulers, presets, copy and paste of effects, and *Swipe to Adjust* on the
  canvas.
- *Remove Background* for images (Google Play services ML Kit) and *Reduce Noise* for audio (RNNoise).

### Camera

- Camera layers with perspective or orthographic projection, depth placement and ordering, focus blur, fog and motion
  blur.

### Export

- MP4 video with sound (H.264, HEVC and the other codecs the device offers), animated GIF, PNG or JPEG image
  sequences, the current frame as an image, the project as XML, and the project as a package. A finished screen plays
  or shows the result and offers to share it.
- Exports run on a queue of frames so that the encoder stays busy.
