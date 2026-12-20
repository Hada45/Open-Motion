# Changelog

## 2026-12-20 — Alight Motion–Style Inspector Redesign (Color & Fill, Blending & Opacity, Edit Shape & Pen Tool)

- **Headerless Compact Inspector Drawers:** Remove the redundant `.drawerHead` title bar across Color & Fill, Border & Shadow, Blending & Opacity, and Edit Shape (each already exposes a Back button in its left action rail) to reclaim 36 px of vertical workspace; place the Edit Shape `Pen` trigger as a pinned teal tile beside the primitive shape strip.
- **Pen Tool / Edit Points (`#oms-pen-tool-v253`):** Redesign the Edit Points dock to match Alight Motion's flush 3-column dark layout (`1px` dividers, boxless monochrome SVG left-rail actions with circle-4-dots Close/Open, Bézier-arch Smooth, Symmetry, and circle `⊕`/`⊖` Point action, flat `#222738` center touchpad with 4 crisp L-shaped corner brackets and centered muted guidance text, and flush right point navigator) while keeping all existing vector gesture logic untouched.
- **Color & Fill (`#oms-color-fill-v250`):** Align the Color & Fill studio with the Border & Shadow design language, adding a 46 px left action rail (Back, Keyframe, Curve Editor with return-to-studio, Reset), monochrome SVG mode tabs (Transparent, Solid, Gradient, Media), a 2×7 quick swatch palette with saved-color strip, an inline 2D SV + Hue + Alpha + HEX color picker with `Studio` hand-off, an Alight Motion–style Gradient panel (centered Linear/Radial/Sweep icon selector, horizontal gradient bar with flanking start/end color swatches, inline stop color picker, on-canvas draggable gradient start/end handles, and native `createConicGradient` Sweep rendering), and a media source card with segmented Fit modes.
- **Blending & Opacity (`#oms-blend-opacity-v251`):** Redesign Blending & Opacity to match Alight Motion's exact accordion layout — flat top Opacity row (overlapping-circles icon, thin teal slider with solid teal thumb, recessed `%` input), full-width `#23283a` rounded `Normal` row with teal active text + circular checkmark badge, expandable category cards (`Gelapkan`, `Cerahkan`, `Kontras`, `Perbedaan`, `Warna`, plus `Mask` Track Matte) with 5-column visual scene-thumbnail blend preview tiles using `isolation: isolate` + `mix-blend-mode`, left keyframe/easing/reset rail with Curve Editor return, and live playhead/undo synchronization.
- **Edit Shape (`#oms-shape-studio-v252`):** Redesign Edit Bentuk with a left keyframe/easing/reset rail, horizontal SVG primitive shape selector strip, single-row tactile scrub rulers with auto-keying and GPU texture signature sync (`omsShapeState`), pill toggles for Aspect Lock / Close Path, and 3-way segmented Line Cap controls.
- Refresh the PWA shell cache (`open-motion-pwa-20261220-blend-vpen-exact`).

## 2026-12-18 — Template Editor after AM Link Import

- Open the Template Editor automatically after successfully importing an Alight Motion share link from the Link/QR dialog. Keep the replaced media in the project when continuing to the timeline or export.
- Keep regular project, XML, bundle and non-AM link import navigation unchanged.

## 2026-12-18 — Color & Fill Inspector

- Redesign Color & Fill for visual layers, with solid, transparent, gradient and media modes, preset and saved colors, the existing color editor and canvas eyedropper.
- Add linear and radial two-stop gradients, solid-color keyframes and curves, and fill, fit and stretch controls for existing image and video sources.
- Preserve custom fill data in the native project snapshot and XML interchange. Existing imported fill data remains accessible through Reset Fill.

## 2026-12-18 — AM Layer Visibility, Nested Groups and Video Preview

- Skip fully transparent layers, offscreen cards and content behind a verified opaque rectangle in eligible AM preview scenes. Preserve matte, blend and effect dependencies. Collect shader IDs without reinitializing every imported effect each frame.
- Extend group texture caching to compatible nested compositions. Track child transforms, opacity, visibility and texture revisions independently from the outer group transform.
- Reuse a matching video texture during a single preview render. Request hardware decoding for supported shared playback tracks and retry with the browser default when initialization or the first decode fails.
- Limit speculative decoding by the number of frames still needed, active sources and preview size. Use consistent video frame boundaries for seeking and playback.

## 2026-12-18 — 2D Preview Engines and Static Layers

- Choose Automatic, experimental WebGPU or Classic under project settings. The preference stays on the device. WebGPU currently composites eligible shape-only previews, with WebGL handling unsupported scenes and device loss.
- Batch up to eight consecutive compatible 2D layers per WebGL 2 draw. Keep masks, effects, nonstandard blend modes and video in their original order.
- Reuse a static frame or bottom layer stack while its content and transforms stay unchanged. Invalidate the cache after edits, project changes and preview resizing. Keep export and imported AM composition on their existing render paths.

## 2026-12-18 — Realtime Preview and GPU Rendering

- Adjust automatic preview quality using the project frame rate, playback timing, and GPU timings where available. Restore the selected quality on pause.
- Apply preview scaling once for projects using the Legacy Luma compositor.
- Reuse layer indexes, group hierarchies, and recently used framebuffers. Skip redundant shader parameter evaluation and scene redraws during audio meter decay.
- Resolve compatible supersampled effect textures directly on the GPU.

## 2026-12-13 — Easing Panel & Docked Curve Editor Redesign

- Redesign Transform and Effect Easing into a full-bleed 4-column panel (left action rail, full-height Bézier/Spring/Hold canvas with `‹`/`›` segment stepping, 4-tile preset column, and 3-family selector rail covering Curves, Dynamic, and Hold & Snap) matching Inspector Root and Transform drawer height (`0 px` jump).
- Preserve automatic overshoot graph scaling when dragging handles past `[0, 1]` with a live coordinate/overshoot badge, and move Copy Curve, Paste Curve, Apply to All Segments, Save Curve Preset, Saved Curve Presets, optional numeric/Spring parameter strips, Curve Editor hand-off, and Reset to Linear into the `•••` overflow menu.
- Redesign the Curve Editor into a compact docked layout matching Transform/Easing height (`0 px` jump) with a scrollable property pill bar showing per-property keyframe counts, `VALUE | SPEED` toggle, HiDPI full-bleed graph canvas with edge-to-edge hold tails and crisp tangent handles, and a bottom bar with live readout popover trigger, `+ Keyframe` / `− Keyframe`, and direct `Easing` shortcut.
- Refresh the PWA shell cache (`open-motion-pwa-20261213-curve-ui`).

## 2026-12-13 — Timeline and Layer Selection

- Align the desktop time ruler with the mobile layout and raise the audio meter above the ruler.
- Match Display Options and Actions to the compact Layer Actions menu.
- Outline each selected layer in green during editing and playback, including when playing cached frames.

## 2026-12-13 — Language Menu

- Use a globe icon for the language picker and keep all 14 available languages. The button has a localized accessible label.
- Retain the GitHub Pages deployment workflow from PR #40 and refresh the PWA shell cache.

## 2026-12-07 — Interface Localization

- Update core labels across the 14 supported languages, including mobile navigation, link and QR import, project settings, export, and credits.
- Centralize language selection, persistence, fallback, and formatting. Bind new interface text to explicit message keys and process updates only where the DOM changes.
- Complete Simplified Chinese translations for the updated interface strings and the full effect catalog. Search effects by translated name, original name, or ID.
- Preserve user-entered names, effects, preset IDs, and favorite and recent history when switching languages.

## 2026-12-07 — About Dialog Credits

- Use the standard credit card layout for project references. Keep the attribution, technical summary, source links, and license notices.

## 2026-12-07 — About Dialog and Credits

- Reorganize the About dialog, clarify project references and attribution, and keep license notices searchable.

## 2026-12-07 — Automatic AM Link Import Routing

- Choose the AM Link resolver automatically in link and QR imports and in saved-media recovery. Use the official route below 5 MiB and the Public Package Resolver from 5 MiB.
- Remove manual resolver controls and descriptions from both dialogs. Refresh the PWA shell cache.

## 2026-12-07 — Desktop Realtime Preview Performance & Shared GPU Texture Pool

- **Shared GPU Image Texture Pool & WebGL2 Mipmaps:** Upload plain rectangular image layers directly to WebGL (skipping Canvas2D allocation/draw) and share one GPU texture per `assetId` with WebGL2 `LINEAR_MIPMAP_LINEAR` mipmaps. Eliminates duplicate decodes/VRAM across copied image layers (`1.31 GiB → 326.7 MiB`, `0` texture evictions, `0` media unloads on a 691-layer / 257-image-layer project).
- **Off-Main-Thread Async Image Decode & Budgeted Pre-Upload:** Decode upcoming image blobs off-thread via `createImageBitmap(..., { premultiplyAlpha: 'none' })` during the 3.0s desktop lookahead and pre-upload up to 2 ready assets (`1.5 ms` budget) per rendered frame, removing synchronous main-thread PNG decode stalls.
- **Sync WebGL Pipeline Flush Removal:** Verify `checkFramebufferStatus` once per GL context for standard RGBA8 effect targets and cache `MAX_TEXTURE_SIZE` in `renderPrecomp` and `OMSAMEffectsGraph.target`, removing `33–56 ms` scene-cut GPU pipeline stalls.
- **O(1) Layer/Ancestor Lookups & Hot-Path Caching:** Eliminate O(N) `model.layers.find()` scans in `OMSGroups.own`/`ancestors`, `worldMatrix`/`worldOpacity`, and `media.tick`/`sync`; fix `worldMatrix` caching for parent chains and nested AM groups (`_omsAMSceneFrame`); skip redundant `previousTime`/velocity sampling in `AMEffectGPU.transform` when no enabled effect uses velocity/motion blur; add O(1) `OMSAMParts257.inherited` fast-path and per-frame `OMSUnifiedEffects.effects` caching.
- Refresh the PWA shell cache (`open-motion-pwa-20261207-desktop-preview-perf`).

## 2026-12-07 — Border & Shadow Engine Parity, 3-Column Studio UI & AM Import Updates

- **Border, Stroke & Shadow Engine + 3-Column Studio UI:** Align Stroke, Border (`Inside` / `Center` / `Outside`, multi-border stacking, world-scale width compensation), and Drop Shadow (screen-space rotated offset, alpha, Gaussian blur) rendering with Alight Motion; redesign the Border & Bayangan drawer into a 3-column Studio layout (left keyframe/easing rail, center controls with Transform/Effect-matched rulers, right Stroke/Border/Shadow mode rail).
- **AM Import & Compositor Parity:** Preserve AM `StaticLayout` text alignment and scaling, canonical camera base transforms, stretched embed-scene retiming, multi-contour SVG hole paths, and 2-hit GPU precomp caching.

## 2026-12-06 — AM Link MKV Import and Video Bitrate

- Recognize MKV video files in AM Link ZIP packages so the importer can attach embedded media to its layers.
- Show the video bitrate target in Mbps and update the file-size estimate as the slider moves. The range is 3–60 Mbps, with a 10 Mbps default.
- Refresh the PWA shell cache.

## 2026-12-06 — Project Bundle File Extension

- Import Open Motion bundles saved with an extra `.zip` extension. Export uses the native project bundle file type and suggests `.omproj`.
- Refresh the PWA shell cache.

## 2026-12-06 — Project Bundle

- Export an editable project and its original image, video, and audio files as one `.omproj` archive. Layers that share a source store one copy of that media.
- Open a bundle from Import to restore the project as a new local copy with its media, keyframes, and playhead position. Choose Save as… in browsers that support a file picker.
- Refresh the PWA shell cache.

## 2026-12-06 — Inspector Root Total Redesign & Transform Height Parity

- **3-Row Inspector Root Layout:** Redesign the layer Inspector Root into a chrome-less 3-row mobile layout matching Transform height (`222 px`, `0 px` layout shift):
  - **Row 1 (Quick Action Bar):** Standalone Speed button (opens an in-drawer overlay without resizing the drawer), 3-segment joined Trim Left / Split / Trim Right bar (automatically switches to Extend / Move Edge recall actions when the playhead is outside the clip), and Volume/Mute button (active for video/audio layers, dimmed on non-audio layers).
  - **Row 2 (3 Equal Cards):** Color & Fill, Border & Bayangan, and Blending & Opacity with crisp monochrome SVG icons.
  - **Row 3 (4 Equal Cards):** Move & Transform, dynamic Edit Bentuk / Edit Teks / Isi Grup, Lainnya popover (Mask, Keyframes, Scene Graph, Ruang 3D, Tautkan Ulang with missing-media badge, Video Tracking, Pengaturan Grup, and Hapus Layer), and Efek (with active effect count badge).
- Refresh the PWA shell cache (`open-motion-pwa-20261206-inspector-ui`).

## 2026-12-06 — Transform Inspector Full-Bleed Touchpad Redesign

- **Spacious Full-Bleed Transform Touchpad:** Remove the redundant Transform drawer header and bottom reset bar so the Position touchpad expands from `~50 px` to `246 px` (`159 px` clear thumb-drag area) in *Tumpuk per Frame* mobile mode, framed by corner brackets with two aligned floating coordinate pill rows inside the top of the pad: Position `[ X   Y ]` + `[ Z ]` and Rotation `[ ROT X   ROT Y ]` + `[ ROT Z ]` (tap to isolate axis, long-press for numeric input).
- **Dual 4-Icon Rails & More Menu (`•••`):** Upgrade the left rail to `←` (Back), `◆+` (Keyframe), Easing curve icon, and `•••` (popover menu for `WORLD / LOCAL` transform space, Curve Editor, Camera Orbit/Lens shortcuts, Reset, and Close Panel), and upgrade the right rail with crisp custom SVG icons for Move, Rotation, Scale, and Skew.
- **Timeline Multi-Select Button Placement:** Anchor the `Pilih ◆` keyframe multi-select button inside the empty left ruler corner so it never overlaps right-side transport buttons.
- Refresh the PWA shell cache (`open-motion-pwa-20261206-transform-ui`).

## 2026-12-06 — Template Editor Media Slots

- Group XML-imported clips by their shared media reference while the source files are missing. Replacing a slot updates every clip that uses that source and preserves clip timing and keyframes.
- Keep imported soundtrack editing in the timeline so the Template Editor shows only the replaceable visual media for these imports.
- Refresh the PWA shell cache.

## 2026-12-05 — Heavy-Project Preview (Paket C), AM Effect Parity Fixes & Daily Editing UX

- **AM Composition Static Layer Cache:** Reuse the final AM effect output of static layers (up to 10 layers / 24 MB LRU) so unchanged layers cost `0` shader passes during playback/scrub; invalidated automatically when transform, source, or effect parameters change.
- **Adaptive Preview Resolution:** In `Auto` preview quality, sustained slow frames (`> 24 ms`) step the preview backing scale down (`0.75×` / `0.625×`) and restore sharpness when playback/scrub stops. PNG and video exports always stay at 100% native resolution.
- **Multi-Clip Video Budget:** Cap live video decoders (`3` mobile / `6` desktop) and pause off-window video/audio so phones with limited hardware decoders stay stable on projects with many clips.
- **Effect Parity Fixes:** Native `Oscillate`, `Swing`, and `Twitch` animate over time without keyframes; `Directional Motion Blur` and `Gaussian Blur` with `Repeat Edge` no longer flood the whole canvas on AM compositions; `Text Spacing` no longer errors on AM compositions; `Glow`, `Shadow`, `Border Outside`, and `Outline` expand beyond the layer edge instead of being clipped.
- **Easing Clipboard & Presets:** Copy/paste easing curves between Transform and Effect easing editors, and save/apply/delete custom curve presets.
- **Multi-Select Keyframes:** Select several timeline keyframes (`Pilih ◆`, or `Shift`/`Ctrl` + click), then drag together, nudge ±1 frame, duplicate, or delete with a single Undo step.
- Refresh the PWA shell cache (`open-motion-pwa-20261205-paket-c-ux`).

## 2026-12-05 — Realtime Preview Engine Optimization (Paket A + B)

- **Fast VAO-Isolated AM WebGL State Save/Restore:** Add `captureAMLight` / `restoreAMLight` in `OMSEffectsTexturePipeline241` (and reuse in `localAM`) to isolate vertex attributes via VAO and save/restore only texture units `0..7`, cutting synchronous WebGL queries by ~85% (`661 → 99` on 4-layer AM scenes, eliminating all `getVertexAttrib*` queries).
- **Per-Dimension LRU FBO Pool & Hot-Path `checkFramebufferStatus` Removal:** Replace the single shared scratch FBO pair with an LRU bucketed pool (up to 8 sizes / 48 MB VRAM) in `OMSEffectsTexturePipeline241` plus bounded LRU target pruning in `applyTextureAM`/`localAM`, preview-only 32 px outset quantization for expanding effects (`> 4 px`), and one-time FBO validation in `handoffLocal267` and `omsTilesFast.bind` (reducing per-frame `checkFramebufferStatus` and scratch texture reallocations from `9.43/frame → 0`).
- **Immutable Source Texture Cache & Zero-Copy Video → GPU Effect Pipeline:** Split `sourceTextureSignature()` from `omsEffectRenderSignature()` so animating effect parameters on static images/shapes/text reuses the cached VRAM source texture with zero Canvas2D redraws or `texSubImage2D` uploads, and upload preview video frames directly via `texSubImage2D` into the GPU effect pipeline (e.g., Chroma Key/Color on MP4 without Canvas2D).
- **Preview Backing Resolution Scaling & GPU Preview `directional_motion_blur`:** Scale `#stage` and `#overlay` backing buffers by `omsPreviewQualityScale()` during preview (50% on mobile = 4× fewer pixels shaded) with 1:1 canvas layer drag compensation while automatically restoring 100% native resolution for PNG and video exports; run preview `directional_motion_blur` (`repeatEdge >= 0.5`) on the GPU shader to eliminate `gl.readPixels` CPU stalls (`11.23 ms → 2.19 ms`, 5.1× faster).
- **Per-Frame JS/DOM Overhead Cleanup:** Cache `matchMedia` and preview quality preferences (`20 → 0` calls/frame), cache `MAX_TEXTURE_SIZE`, skip redundant `clearRect` in `drawOverlay()` during active playback, cache DOM refs in `finishFrameUI()` and `timeline.updatePlayhead()`, remove duplicate `updateTransformKeyUI` calls, throttle Inspector live UI sync to 80 ms during playback, lazily evaluate diagnostics `scrollLeft` in `PlaybackClock.loop()`, and reuse `Float32Array(9)` matrices in `native()`.
- Refresh the PWA shell cache (`open-motion-pwa-20261205-preview-perf-ab-2`).

## 2026-12-05 — Timeline Top Ruler, Stacked Keyframes, LINK / QR Importer & Transform X/Y Focus Fix

- **Timeline Top Ruler & Touch Gestures:** Move the scale ruler to the top of the timeline (`position:sticky`, `42px` height, `17px` timecode readout below ticks, `0 px` vertical scroll drift), fix single-touch ruler tap seek vs. threshold-gated horizontal drag with single release snap, preserve 2-finger pinch zoom, marker toggle, centered/moving playhead readout tracking, and sync ruler offset on resize.
- **Stacked Keyframes & Single-Layer Inspector Filter:** Add *Project & Environment → Tampilan Keyframe* (`Tumpuk per Frame` / `Baris Mengembang`) to collapse same-frame keyframes into one marker whose drag moves all member channels together, while filtering the timeline to the single selected layer when Inspector is open without shifting canvas or toolbar geometry.
- **Transform Position X/Y & Rotation X/Y Focus & Per-Axis Drag Fix:** Scope `Tumpuk per Frame` markers in Transform to the active Transform axes (`transformTimelineFocusProps`) and preserve isolated axis selection on long-press drag so moving X Position, Y Position, X Rotation, or Y Rotation alone no longer drags sibling/unrelated keyframes created on the same frame (while selecting X+Y together drags that pair, and Inspector Root still drags the full stacked frame). Also store all stacked member properties (`data-kf-props`), match canonical frames in `updateKeyframePlayheadState()`, list member labels in tooltips, and fix missing layer argument in `ui.updateTransformKeyUI(l)` after keyframe drag end.
- **LINK / QR Importer & Public Package Resolver:** Upgrade the home button to **LINK / QR** with paste support, local QR decoding (`BarcodeDetector` with bundled `assets/vendor/jsQR-1.4.0.js` Apache-2.0 fallback and multi-link picker), direct HTTPS XML/JSON project links, **Resolver Paket Publik** as default alongside the official 5 MB resolver, and remove the defunct AM Premium Account option from import and saved media recovery dialogs.
- Refresh the PWA shell cache (`open-motion-pwa-20261205-timeline-merged-xy-axis`) and include `assets/vendor/jsQR-1.4.0.js` and its attribution in `THIRD_PARTY_NOTICES.txt`.

## 2026-12-05 — Fullscreen Effect Browser, Pre-Rendered WebP Thumbnails & Direct Color Picker

- Redesign the Effect Browser ("Tambah Efek") into a full-screen spatial layout with a Popular strip, swipeable Recent/Favorites quick band, 2-column category banners, 3-column category/search grid with swipe & quick-pill navigation, fullscreen/side-pane Effect Detail view (including all 7 Particular presets), and desktop two-pane layout with keyboard navigation (`Esc`, `←`, `→`). Preserves favorites/recent storage, Undo history, and existing inspector workflows.
- Add 315 lightweight pre-rendered `160×160` WebP preview thumbnails (~1.22 MB total, avg ~3.9 KB/file, lazy-loaded per category with zero runtime WebGL overhead on mobile) rendered directly by Open Motion's WebGL/AMEffectGPU engine over 10 verified Wikimedia Commons CC0 1.0 public-domain photographs + a native text layer (documented in `assets/effect-thumbs/CC0-SOURCES.md`), including 3/4 isometric 3D previews and green-screen/checkerboard keying previews.
- Add lightweight GPU-composited CSS animations (`transform`, `opacity`, `clip-path`, honoring `prefers-reduced-motion`) on 40+ motion, opacity, 3D-flip, and wipe effect thumbnails (Swing, Fade In/Out, Blink, Pulse, Oscillate, Spin, Shake, 3D Flip, Wipes).
- Replace separate `R / G / B / A` ruler sliders with a direct inline Color Picker (live swatch + `#HEX`, 2D SV square, Hue/Alpha sliders, 12 quick swatches, optional raw `RGBA` toggle, atomic multi-channel keyframing, and live Canvas Eyedropper that temporarily bypasses keying/replace effects while sampling) across 130 color-bearing effects (242 color groups, including Chroma Key, Chromakey-Adv, Replace Color, 4-Color Gradient, Drop Shadow, Border, Layer Borders, Particular, and Audio Spectrum).
- Refresh the PWA shell cache (`open-motion-pwa-20261205-fx-browser`) and cache lazy-loaded `assets/effect-thumbs/` assets on demand with stale-while-revalidate.

## 2026-12-05 — Official AM Link resolver default (5 MB)

- Point the default AM Link resolver to `https://resolver.openmotionapp.my.id/` (official anonymous mode, up to 5 MB) and remove the third-party Zervida option from AM Link import and saved media recovery dialogs.
- Default both dialogs to the official 5 MB resolver while keeping the contributor's premium account option visible with a clear notice that it is currently unavailable and directing larger projects (> 5 MB) to local XML and media import.
- Refresh the PWA shell cache.

## 2026-12-05 — Effect controls, project settings, and PNG export

- Give effect keyframe and easing controls the Transform icons. Add collapsible parameter groups and wider rulers, with ruler keyframes controlled from the left rail.
- Keep numeric readouts compact and fixed in width during drag. Fit effect easing graphs to the full editor column.
- Restore square canvas corners and remove extra preview padding while preserving composition aspect ratio.
- Anchor a smaller Layer Actions menu to its toolbar button. Open Project & Environment in a centered 65% dialog with grouped settings.
- Put all export formats above video settings and fold engine guidance. Generate the current-frame PNG before showing the preview and download button, and report failures with a retry path.
- Refresh the PWA shell cache.

## 2026-12-01 — Transform controls, easing and effects panel

- Add horizontal rulers and numeric entry for size and skew. Linked size uses a single ruler, while unlinked size has separate width and height rulers.
- Improve rotation controls with a dial for 2D and separate X/Y/Z rulers for 3D. Remove the moving touch indicator from the Position pad and give keyframe and easing controls distinct icons.
- Keep Bézier control points within reach in Transform and effect parameter editors, including curves with overshoot. Use the available graph width, outline all four sides of the 0–1 range, and keep zero valid in the second control point ([#35](https://github.com/Hada45/Open-Motion/issues/35)).
- Improve effect card legibility and place the full-width Add Effect button directly below the stack. Keep preset, visibility, reorder and card actions accessible.
- License the project under GNU GPL v3.0 only (`GPL-3.0-only`). Retain notices for previously distributed Open Motion code and bundled third-party components.
- Fix the layer header from PR #37 so renaming and deleting layers use the editor history and can be undone.
- Refresh the PWA shell cache for the updated editor.

## 2026-11-08 — Timeline Playhead, Layer Header & Export Menu Fixes

## Timeline and playhead

- Fix the playhead line stopping prematurely instead of extending to the bottom of the timeline.
- Add frame-by-frame snapping based on the timeline ruler.
- Fix inconsistent playhead positioning and unwanted drifting during timeline interaction.

## Layer interface

- Add a dedicated header when selecting a layer.

## Export and Share menus

- Fix crashes and performance issues when opening or interacting with the Export and Share menus.

## Source code optimization

- Streamline the source code to reduce the overall HTML file size.

## 2026-10-30 — Timeline Markers, Home About & Recent Projects

### Timeline markers and Alight Motion bookmarks

- Import native AM Link/XML `<bookmark>` nodes, retaining millisecond times and appearance indices. Keep nested-scene bookmarks in their own group workspace, with the same trim, in-point and speed mapping as the group's contents.
- Show colored marker flags at the top of the ruler. Tap the live timecode to add/remove a current-frame marker; hold for 500 ms to open marker settings without changing markers on release.
- Rename, retime, recolor, delete, and navigate markers through the marker settings dialog. Share data with the expression marker API and retain Undo/Redo, project JSON and additive Open Motion XML persistence.
- Use the existing timeline start/end buttons to seek previous/next markers on tap and composition boundaries on hold. From the first/last marker frame, one additional tap reaches the corresponding timeline edge. Apply the same behavior inside groups; keep the separate keyframe buttons unchanged.
- Preserve imported times while mapping display/seek positions to frames. Keep out-of-span imported bookmarks in project data. Increase the shared marker access budget to 4096. Add root bookmark nodes to the existing AM XML exporter; this does not replace the legacy layer exporter with a complete native AM exporter.
- Support mouse, touch and keyboard operation, including gesture cancellation, focus restoration and Back/Escape handling. No separate marker toolbar is added.

### Home About, credits and recent projects

- Open **About Open Motion** from the existing Home logo/wordmark without requiring an open project. Include searchable credits, source links, full offline license notices and a bundled `THIRD_PARTY_NOTICES.txt` copy.
- Surface existing library/reference/community notices and the pinned Mediabunny MPL-2.0 notice. Keep Alight Motion/Aurea compatibility references separate from verified open-source licenses. Retain the original embedded notices.
- Fix unresponsive cards in **Recent Projects**: handle the actual click/tap or Enter/Space on each card rather than forwarding an untrusted synthetic click to another card. Preserve project storage, thumbnails, selection behavior and homepage-first navigation guards.

### Preserve published changes and refresh the PWA

- Merge and retain the ruler stacking-order and start-of-project gap fixes already published in [cdd7f7e](https://github.com/Hada45/Open-Motion/commit/cdd7f7ec9a26ae5879aa84420cf7b766eb8e92ca). Keep every prior changelog entry and all unrelated repository files, including README, unchanged.
- Refresh only the service worker's shell-cache identity; retain its network-first navigation and exclusion of imported media/project storage.
- Local Chrome checks cover marker navigation, group boundaries, imported bookmarks, gesture cancellation, timecode controls, recent project loading and About. Physical phones, live resolver services, full native AM visual parity and complete video export remain outside this release's validation.

## 2026-10-23 — Timeline Ruler: Start-of-Project Gap

- Cover the leading blank area to the left of the time ruler at 0 seconds and the first frames, so vertically scrolled layer headers cannot show through above the track boundary.
- Let that area receive ruler input rather than selecting the hidden layer underneath. Retain the previous stacking-order correction, zero/tick positions, horizontal scrolling and playhead visibility.
- Refresh the PWA shell-cache identity for this build.
- Validation: 166 scoped browser checks passed in four desktop/mobile layouts, including the entire leading gap at 0 seconds, frames 1 and 10, later times, vertical scrolling, ruler input and layer controls. The v1 gap was reproduced. Physical phones were not tested.

## 2026-10-23 — Timeline Ruler Visibility

- Keep sticky layer headers below the fixed time ruler when vertically scrolling the timeline, including the left side during horizontal scrolling.
- Preserve playhead visibility, ruler seeking, horizontal timeline zoom/pan, and layer controls. Only the header stacking order changes; project data and application scripts are unchanged.
- Refresh the PWA shell-cache identity for this build.
- Validation: 181 scoped browser checks passed across two portrait phone sizes, mobile landscape and desktop, including real touch gestures, ruler seeking, layer visibility controls and animation-data preservation. No uncaught page errors. Physical phones were not tested.

## 2026-10-23 — AM Template Workflow, Effect Geometry & Element Labels

### AM Link starts in Template Editor

- After a successful AM Link download/import, close the import dialog and open the existing Template Editor automatically, for official, premium and third-party resolver choices.
- Replace shared photo, video and audio sources before continuing through **Lanjut → Buka Timeline** or **Ekspor**. Retain clip timing, keyframes, effects and shared-source slot grouping.
- Update the import button, description and Home tooltip to explain this flow. Failed/cancelled imports remain in their existing dialogs; reopening a saved project, other file imports and missing-media recovery do not gain a new automatic Template Editor step.

### Native AM layer geometry

- Correct the shared shader contract: `acLayerSize` is the untransformed primitive/content size, not the extent after layer or parent scaling, rotation or mirroring.
- Keep logical layer/scene sizes, centers and motion vectors separate from preview raster buffers, FBOs and texture dimensions. Preserve shader source, imported values and keyframes.
- Fix the Turbulent Displace pattern distortion in the supplied Renaxprst 9:16 project. The shared correction also covers live size readers such as Tiles, Noise, Displacement Map, Fractal Warp and procedural patterns.
- Audit 315 registered effect definitions: 104 have live layer-size consumers in WebGL1/2; three other Swirl definitions have unused size expressions optimized out by the compiler. This is not a claim of complete native Android effect parity.

### Element labels and PWA refresh

- Restore **Kamera**, **Objek Null**, **Grup Kosong** and **Elemen** labels. Limit icon-only text hiding to the actual shape grid; retain readable icon-above-text object cards and scrolling in short panels.
- Refresh the offline shell cache for this release without changing imported media or project storage.

### Verification and limitations

- 64 local import-flow/UI checks pass on the new HTML in isolated Chrome desktop and mobile emulation, covering all three resolver choices, delayed completion, errors/cancellation, project selection, empty templates, media replacement and returning to/reopening the timeline. Resolver responses are mocked; these are not live premium-service or physical-phone tests.
- The retained geometry implementation was separately verified with 642 WebGL1/2 graph variants, 48 supplemental variants, 1,544 numeric contract assertions, 12 user-project frame cases, 16 real local/composition/parent/group/animated-bounds route cases and 295 UI regressions. Its shader/runtime changes are preserved unchanged by the import-flow update.
- Physical iPhone/iPad/Android GPUs, full MP4 encoding/muxing and full native AM visual parity remain unverified. This release does not include the unfinished V5.300/V5.301 experiments or fix the separate AM effect-readiness export failure.

## 2026-10-23 — Home Banner, Media Recovery & Preview Warnings

Previously published in [ed642c8](https://github.com/Hada45/Open-Motion/commit/ed642c87ed7629581eb9cfb6d317cf803b78859b); this entry backfills the missing changelog.

- Fix the giant desktop download icon caused by install-banner CSS being limited to mobile media queries. Keep the banner compact, dismissible and hidden in standalone mode.
- Let media recovery explicitly choose premium, official anonymous (5 MB maximum package), or third-party resolver, with provider-specific notes and no automatic provider switching.
- Recover media without reimporting layers or changing IDs, animations, effects, trim or relationships. Reject stale recovery results after switching projects; commit the resolver choice only after media is complete and recovery starts.
- Add a focusable dismiss button and readable controls to preview warnings. Clear recovered/deleted/hidden/replaced media errors, ignore late events from obsolete sources and avoid video-codec advice for image failures.
- Historical validation: 121 added checks and 755 scoped checks across the then-published build. Live resolver downloads, physical iPhone/iPad/Infinix and full 4K export were not verified. The static 1080p/4K encoder probe was diagnostic evidence only; no encoder fallback policy was changed.

## 2026-10-23 — Mobile Compatibility, Resizable Panels & Freehand

Previously published in [1a25e6f](https://github.com/Hada45/Open-Motion/commit/1a25e6fb7e94dabe07695ad4247eca2b40db5dc9); this entry backfills the missing changelog.

- Add separate photo, video, audio and Files picker paths, safer MIME fallback and bounded media-probe cleanup for browser/device compatibility.
- Guard video/audio proxy ownership, pending playback and background teardown to prevent overlapping playback.
- Keep the timeline visible alongside responsive inspector/Add panels. Center resize grips inside existing panel headers, remember per-layout sizes, and let Add content fill the resized area with vertical overflow and retained shape paging.
- Add adjustable freehand stroke smoothing, optional stylus-pressure width and single-tap dots as editable vector outlines, with Undo/Redo and XML persistence.
- Keep Bezier handles reachable without rewriting curve overshoot. Expose GPU/media failures and retain a limited 2D startup fallback.
- Preserve community PWA, AM share/export, project thumbnails and keyboard-shortcut contributions and the prior export-resolution fixes.
- Historical validation: 634 scoped local checks on the then-published build. Physical iPhone/iPad/Infinix, hardware stylus and complete video export remain unverified; not every black-preview case is confirmed fixed.

## 2026-10-22 — Export Resolution & Diagnostics

Published in [ee4e288](https://github.com/Hada45/Open-Motion/commit/ee4e2886ce4bea60a2793ff73410122ffab33f62).

### Export resolution detection

- Fix the misleading 480p ceiling: GPU Fast and the other WebCodecs export engines now query their encoder configuration instead of being limited by Media Capabilities recording results.
- Match capability checks to the selected engine, output dimensions, FPS, quality bitrate and encoder preference. Recheck support after engine, codec, FPS or quality changes.
- Preserve an existing resolution choice when it remains available, debounce quality-slider checks and ignore stale asynchronous responses.
- Distinguish unsupported configurations from unavailable, failed or timed-out capability queries. Unknown choices are explicitly marked unverified rather than reported as a detected device limit.
- Remove the fabricated low-resolution maximum when every configuration is rejected; ask for another engine, codec or FPS instead. Unverified options up to 4K are not a guarantee of successful export.

### Diagnostics and export UI

- Retain detailed capability matrices, optional user-reported device/browser information and GPU effect-readiness failure context in the Diagnostics panel.
- Remove the direct "Diagnostik resolusi & GPU Fast" shortcut from the export sheet.
- Capability queries do not instantiate encoders, decoders or additional WebGL contexts. Codec profiles, rendering algorithms and output quality remain unchanged.

### Verification and limitations

- 345 local checks passed: 75 resolution-policy checks, 80 diagnostics checks and 190 UI/keyboard/community-feature regression checks in desktop/mobile-size Chrome and WebGL1 contexts.
- Capability responses used by the tests are fixtures, not measurements from an iPhone 17. Physical Safari/iPhone and complete video exports remain unverified; a supported configuration is not proof that a full project will export successfully.
- The separate AM effect-readiness failure is not fixed by this change. Unfinished V5.300/V5.301 native-effects experiments are not included.

## V5.285 — 2026-10-19

### Mobile & PWA UX Refinements

- **Add Object Drawer Physics**: smooth slide-down close animations (`.drawerClosing`) for mobile bottom sheets and desktop docked trays; prevent stuck states and race conditions upon rapid toggle.
- **Experimental Notice Suppression**: add persistent "Jangan tampilkan lagi" / "Don't show again" secondary action with synchronous `localStorage` verification and 14-language translations.
- **Projects Tab Empty State**: high-contrast dark theme empty state with styled icon card (`#18202e`, `#73e2bd` accent) and clear typographic hierarchy (`#f1f5f9` header, `#94a3b8` description).
- **iOS Safari Viewport Docking**: switch mobile browser viewport height to `100dvh` to keep bottom navigation cleanly above the Safari URL bar, while preserving edge-to-edge `100lvh` for standalone Home Screen PWAs.
- **Android PWA Viewport Alignment**: restrict hardware screen scaling to iOS and standardize non-iOS standalone PWAs on `100dvh`, preventing bottom navigation bars from sinking beneath Android system buttons or gesture navigation areas.
- **Navbar Polish**: high-contrast white text for language selector badge ID in mobile navigation bar.

## V5.284 — 2026-10-19

### Alight Motion UX Alignment & Add Object Drawer Overhaul

- Redesign Add Object (`+`) popup drawer matching Alight Motion v5.0.273 (`activity_edit_addpopup.xml`):
  - 5 categorical top tabs (Shapes, Elements, Media, Audio, Templates) with AM icon assets and active pill indicators.
  - Dedicated right-side quick-add action rail (Freehand Drawing, Vector Drawing, Text, and Close).
  - Clean responsive layouts: mobile bottom sheet with 18px top radius and desktop docked tray below the timeline.
- Implement parametric vector shape tracing for primitive shapes: plus, heart, pie, and crescent/moon.
- Expand export frame rates up to 240 FPS (15, 18, 20, 24, 25, 30, 48, 50, 60, 90, 120, 144, and 240 FPS), with auto-sync of current project FPS upon opening the export sheet.
- Refine timeline splitter bar, playback transport controls, and responsive preview surface sizing.

## V5.283 — 2026-10-17

This update brings the tested single-file experimental build to main, including
the keyboard-shortcuts contribution from [PR #33](https://github.com/Hada45/Open-Motion/pull/33)
by [anonimBRO-design](https://github.com/anonimBRO-design). The app remains a prototype.

### Configurable keyboard shortcuts

- Open the categorized guide with the editor's ? button, F1, or ?.
- Remap 13 actions with Ctrl/Cmd, Shift, and Alt; conflicting combinations cannot be saved.
- Persist per-browser settings and restore defaults. Retain the contribution's nine UI languages.
- Keep typing/IME isolated from editing commands, restore dialog focus, and respect the active group timeline when seeking.

### Layer groups, appearance and audio

- Dedicated group timelines with breadcrumb navigation, ordinary groups, Mask and Exclude groups, and AM Link group import.
- Ungrouping retains child layers and the supported Mask/Exclude relationships.
- Inspector border and shadow controls, audio spectrum, and reusable audio-spectrum presets.
- Preserve existing tracking, Text Animator and project-thumbnail features, including credit for the PR #32 contribution.

### Experimental Alight Motion compatibility

- Expanded native/script, drawing, path, text, repeat and GPU effect integration with editable imported parameters/keyframes.
- WebGL1/2 compatibility and effect-graph, blur/bounds and procedural-kernel improvements.
- Scatter Repeat parameter/parent caching avoids repeated metadata work without reducing source copy counts or replacing 3D with 2D.
- Improved native Float parameter/default and Hz/RPM accumulation boundaries, waveform/noise/script-return handling, and script environment/Timecode serialization.
- Preserve AM XML source ordering, nested-scene ownership, transform parents and roundtrip data.

### Verification and limitations

- V5.283 passes 52 keyboard/UI checks, nine languages, 190-layer XML roundtrip with 117 source-owner references, 96 effect call-site controls and 50 original 3D Scatter time points across WebGL 1/2.
- Its renderer/effect definitions remain unchanged from verified V5.281. All 108 earlier suites were not rerun for this UI-only update.
- These are scoped desktop controls, not full-project phone FPS or proof of native Android parity. Effect-specific gaps, nonlinear easing, some source-clock/retiming, camera/parent, typography, media and export contracts remain under development.
- The unfinished V5.282 live source-clock draft is NOT included. Full Alight Motion effect parity is not claimed.
- Refresh the PWA shell-cache version while leaving imported media and project storage untouched.
- README is unchanged.

## V5.238 — 2026-10-11

This update publishes the previously unreleased V5.238 work and carries forward
the project-thumbnail contribution merged in PR #32. The app remains a prototype.

### Tracking (experimental)

- Motion 2D: Point, Two Points, Planar, Corner Pin, and Stabilizer modes with editable baked keyframes.
- Camera 3D: experimental camera analysis, re-solving saved observations, and camera/Null placement.
- Playback displays tracked observations as `+` markers. Select a continuous track to create a Null for parenting other layers.
- Supports source-plane tracking for footage placed in 3D Space, as well as 2D observation Nulls.
- Adds continuous-lifetime filters and optional poor-to-excellent quality colors. Display filtering leaves the saved analysis and existing Null keyframes unchanged.
- New analyses record measured matching quality; older saved tracks use labeled estimates until reanalyzed.

### Text Animator

- Character, word, line, and whole-text targets with independent range selectors.
- XYZ position/rotation, scale, pivots, styling, paths, and restricted expressions.
- 130 built-in presets, including continuous 3D animation, with editable keyframes and easing.
- Custom presets and reusable effect packages with local JSON import/export.
- Per-character glyph planes can use the scene camera and parent transforms in 3D Space.

### Home project thumbnails

- Real saved-preview thumbnails on project cards, adapted from [PR #32](https://github.com/Hada45/Open-Motion/pull/32) by [anonimBRO-design](https://github.com/anonimBRO-design).
- Bounded thumbnail capture from an eligible paused preview without starting additional rendering or decoding.
- Thumbnail persistence, invalid-image fallback, and compatibility with older projects. If no valid preview is available, the previous thumbnail is retained.
- Preserves the original contribution credit and merge history.

### Current limitations

- Tracking is experimental and depends on footage quality and browser/device capability. A video-plane Null does not reconstruct physical depth inside the recording; missing observations are not fabricated across gaps.
- Quality colors express relative matching quality, not accuracy probabilities. Old tracks require reanalysis for measured scores.
- 3D text uses flat glyph planes without extrusion. Some effects use a compatibility path that flattens per-character depth.

### PWA update

- Refreshes the offline-shell cache version while retaining network-first navigation and leaving imported media and project storage untouched.


