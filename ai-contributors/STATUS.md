# Project status

Last reviewed on 2026-12-05. See the [changelog](../CHANGELOG.md) for release history and [open issues](https://github.com/Hada45/Open-Motion/issues) for live status.

| Area | Verified state | Next check |
| --- | --- | --- |
| Timeline top ruler, stacked keyframes & Transform X/Y focus | Merged on 2026-12-05 (see [changelog](../CHANGELOG.md#2026-12-05--timeline-top-ruler-stacked-keyframes-link--qr-importer--transform-xy-focus-fix)). Chrome verified sticky top ruler (`0 px` vertical drift, touch scrub/tap/pinch/marker/centered+moving playhead, viewport resize `390×844 ↔ 844×390`), `Tumpuk per Frame` + single-layer Inspector filter across 6 viewports (`360×640` to `1200×820`), and full Position X/Y + Rotation X/Y keyframe lifecycle (add/isolate/independent per-axis drag/paired X+Y drag/Inspector Root group drag/remove/Undo/save-reopen) with 0 pageerrors. | Verify touch scrub, independent X/Y drag, and HTTPS GPU Fast export on physical phones via GitHub Pages. |
| Transform, Effects, and Bézier easing | The [2026-12-01 build](https://github.com/Hada45/Open-Motion/commit/0ef2d2a42a8fd4fde8890823d967f2893a25b9ca) shipped via [GitHub Pages](https://hada45.github.io/Open-Motion/). Chrome mouse and simulated touch checks passed. [Issue #35](https://github.com/Hada45/Open-Motion/issues/35) was closed as completed after deployment verification. | Re-check affected controls when changing the inspector or easing graph. Physical mobile testing remains unrecorded for this release. |
| Effects, editor panels, and PNG export | See the [2026-12-05 changelog](../CHANGELOG.md#2026-12-05--effect-controls-project-settings-and-png-export) for the UI updates. Chrome checks include the current-frame PNG on static and video fixtures, encoding failure and retry, VP9 export, and JSON/XML downloads. | Verify downloads and touch workflows on physical phones. |
| Fullscreen Effect Browser, WebP thumbnails, and Direct Color Picker | Updated on 2026-12-05 (see [changelog](../CHANGELOG.md#2026-12-05--fullscreen-effect-browser-pre-rendered-webp-thumbnails--direct-color-picker)). Includes 315 lazy-loaded CC0 WebP previews (~1.22 MB total), GPU CSS animations on 40+ motion/opacity/wipe tiles, and direct inline Color Picker + Canvas Eyedropper across 130 effects (242 color groups). Verified in Chromium mobile (`390×844` touch) and desktop (`1280×800`) suites plus physical Android phone testing over Tailscale preview with 0 pageerrors. | Re-check after live GitHub Pages deployment and on additional mobile browsers. |
| Community editor changes | [PR #37](https://github.com/Hada45/Open-Motion/pull/37) is included. The 2026-12-01 build passed layer rename, Undo, project dimensions, and export-menu capability checks in Chrome. | Retest these paths when changing the layer header, project setup, or export menu. |
| [Alight Motion effect integration](#alight-motion-effect-integration) | Inventory, raster compilation, and scoped runtime tests are documented below. | Verify the remaining runtime cases and visual parity on original Android output. |
| AM Link & QR importer | Updated on 2026-12-05 with **LINK / QR** local QR decoding (`BarcodeDetector` + bundled `jsQR 1.4.0`, multi-link picker), XML/JSON link import, and **Resolver Paket Publik** (`/api/am/absentmotion/package` on live Worker `V5.338-absentmotion` at `https://resolver.openmotionapp.my.id/`) as default alongside the official 5 MB resolver; defunct AM Premium Account option removed from import and saved media recovery. Chrome verified multi-QR decode, resolver defaults, XML link import, and live Worker CORS (`https://hada45.github.io` HTTP 200). [Issue #39](https://github.com/Hada45/Open-Motion/issues/39) was closed as completed on 2026-12-01. | Verify live AM Link + QR import and saved media recovery end-to-end on physical phones via HTTPS GitHub Pages. |

When updating this file, add a date and a link to the relevant commit, issue, or public evidence. Keep detailed release history in the changelog.

## Alight Motion effect integration

The audit covers 315 unique effect definitions from Alight Motion 5.0.273.1028425, including deprecated and internal definitions. The public [2026-12-01 editor build](https://github.com/Hada45/Open-Motion/commit/0ef2d2a42a8fd4fde8890823d967f2893a25b9ca) shipped the Transform, Effects panel, and Bézier UI changes. The runtime milestones below refer to local experimental builds. The complete effect integration remains open.

### Completed or verified in scoped tests

| Area | Result | Evidence scope |
| --- | --- | --- |
| Inventory and XML import | Audited all 315 definitions and identified integration candidates. V5.250 preserved the original effect ID, start, and duration in 315 local XML fixtures. | Fixtures exercised parsing with omitted parameters. Live AM Link resolution, media, and rendering have separate checks. |
| Raster shaders | By V5.312, all 269 audited raster-effect IDs compiled in Chromium on WebGL 1 and WebGL 2. The other 46 definitions have no fragment shader and include script or special rendering paths. | Compilation verifies shader compatibility in the tested contexts. Pixel output, runtime bindings, and device behavior require separate checks. |
| Repeat, Echo, and render order | V5.318 verified representative ShaderCoop, BeforeRepeat, Echo, legacy, and spatial Repeat paths, including scoped keyframe, XML round-trip, and pixel checks. | 80 video exports and 640 decoded frames across those test suites. |
| Video texture ownership and nested playback | V5.319 first verified 30 Repeat texture requests in 10 ownership cases. A later V5.319 build connected those requests to the frame decoder and legacy cache for scoped Repeat/Echo preview and export. V5.334 verified nested scene timing and cache fallback. | V5.334 covered 48 preview samples, 48 VP9 exports, and 384 decoded frames in Chromium on WebGL 1 and WebGL 2. |
| Audio and retiming | The V5.319 decoder follow-up verified audio pulse timing in Repeat/Echo across two nested groups with different frame rates, plus gain automation. V5.333 verified selected group retiming and audio cases. | Synthetic sources and selected speed mappings. |
| Camera, parenting, and skew | V5.328–V5.331 verified selected same-scene planar parenting, parent keyframe sampling for Repeat/Echo, camera-space AfterRepeat cases, and imported planar skew. | Scoped geometry, fixture pixel comparisons, XML round-trips, and decoded export frames. |
| Imported text | V5.335 verified selected imported outline and gradient cases. V5.336 preserved text layers with image and video fills, clipped content to glyph outlines, and exercised video timing through Repeat/Echo. | V5.336 covered 12 image preview cases, 80 video preview frames, 40 VP9 exports, 320 decoded frames, and selected XML and persistence checks. |

### Still open

- **Visual parity across the 315 definitions.** Compare representative Alight Motion output with Open Motion preview and decoded exports per effect. Include defaults, animated parameters, transparency, render order, and combinations with other effects.
- **Media and audio coverage.** Verify realtime playback, environments without WebCodecs, and timing across more nested groups and speed mappings, including keyed group speed and native Android audio output.
- **Camera, parenting, and 3D.** Extend fixture coverage to parent X/Y tilt, Z scale, Bend Warp interactions, and broader camera and AfterRepeat combinations.
- **Text and special effects.** Verify mixed Text Animator cases, font selection and glyph shaping, Fill Behind buffer and boundary behavior, and remaining native or script-based effects.
- **End-to-end compatibility and release.** Run broader cross-category, keyframe, and AM Link/XML regressions on representative projects. Compare against the original Android app on a physical device and verify the experimental runtime against the current public branch before publishing it.

When updating this section, name the tested build and record import, compile, preview, decoded export, and Android comparison separately. Use the [testing guide](TESTING.md) for reporting verification.
