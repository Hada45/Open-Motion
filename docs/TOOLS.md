# Making tools for AbsentMotion

A tool is a small add-on that anyone can write and share. It can add a button to the layer tools, show a form in Home › Tools,
change the background of Home, vibrate the phone, show a label at the top of the editor, read and change the open project, work
on videos and pictures, keep its own files and, if you say so, reach websites you name.

Tools are written in **JavaScript**. Heavy maths can go in a **WebAssembly** module made from **Rust** or **C**, which the
JavaScript loads. Everything runs inside the app, in a sandbox, with limits on time and memory and only the permissions the
tool asks for.

Tools come from **Home › Community › Tools**. Every tool is read, scanned and signed by the AbsentMotion
maintainer. The app refuses a tool that is not signed, that was changed after signing, or that was signed with another key:
"This tool is not signed by AbsentMotion." To try your own tool, use **AbsentMotion Tester**
(see [Testing your tool](#testing-your-tool)).

The example tools are in the Community repository, `tools/`: **Text Physics**, **Background Gradient**, **Haptics Demo**
and **Build Timer**. The source of **Deep Fry**, which adds effects and sound effects to every layer, is in this repository,
`testdata/tools/deep-fry`.

## Contents

1. [Quick start](#quick-start)
2. [The package](#the-package)
3. [tool.json](#tooljson)
4. [Entry points and events](#entry-points-and-events)
5. [The am object](#the-am-object)
6. [AI models](#ai-models)
7. [Permissions](#permissions)
8. [Limits](#limits)
9. [JavaScript in tools](#javascript-in-tools)
10. [WebAssembly (Rust or C)](#webassembly-rust-or-c)
11. [Logo](#logo)
12. [Testing your tool](#testing-your-tool)
13. [Sending your tool](#sending-your-tool)
14. [Updates and removal](#updates-and-removal)
15. [Error messages](#error-messages)

## Quick start

Make a folder with three files.

`tool.json`:

```json
{
  "id": "hello-badge",
  "name": "Hello Badge",
  "version": 1,
  "versionName": "1.0",
  "creator": "Your name",
  "description": "Says hello at the top of the editor.",
  "logo": "logo.svg",
  "api": 2,
  "minVersion": 68,
  "badge": true,
  "ticks": true
}
```

`main.js`:

```js
function onTick(event, am) {
  am.ui.badge("Hello " + event.project.name);
}
```

`logo.svg` (see [Logo](#logo)):

```xml
<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"
     stroke-linecap="round" stroke-linejoin="round"><path d="M4 12A8 8 0 1 0 20 12A8 8 0 1 0 4 12Z"/></svg>
```

Pack it, add it to a developer build of the app, open a project, and the label shows at the top.

## The package

A tool is shared as a `.amtool` file: a zip with these files at the top level and nothing else.

| File | Needed | At most |
|---|---|---|
| `tool.json` | yes | |
| `main.js` | yes | 256 KB |
| `logo.svg` | yes | 16 KB |
| `*.wasm` (name of letters, digits, `.`, `_`, `-`) | no | 4 files, 4 MB each |
| Sounds: `*.mp3`, `*.wav`, `*.ogg`, `*.m4a`, `*.flac`, `*.opus` (letters, digits, spaces, `.`, `_`, `-`) | no | see the size table |
| `README.md`, `LICENSE`, `LICENSE.txt` | no | 256 KB each |
| `signature.json` | added by the maintainer | |

No folders, links, hidden files or other file types. Each sound must really be that kind of file (the app checks its first
bytes), and a file may not unpack to more than 100 times its packed size.

| | Limit |
|---|---|
| Package | 100 MB |
| Unpacked | 160 MB |
| Files | 400 |
| One `.wasm` | 4 MB |
| WebAssembly memory per module | Signed: 128 MB, 256 MB on phones with 3 GB or more, 512 MB with 6 GB or more. Not signed: 64 MB. 32-bit phones: 32 MB |

Big packages are unpacked straight to storage, so sounds never sit in memory all at once.

A **sound pack** is a tool with sounds in it: list them with `am.assets()` and add one with
`am.project.addMedia(am.asset("whoosh.mp3"), {at: ms})`. Effect packs (`.abmfx`) only hold effects; sounds in them are left out
because an effect cannot play sound, so ship sound effects as a tool.

Make one with the script in this repository (it needs Java 17 or later):

```sh
java tools/ToolPack.java pack my-tool my-tool.amtool
java tools/ToolPack.java verify my-tool.amtool
```

`verify` says "not signed" for your own packages. Packages from Community say "signed by AbsentMotion".

## tool.json

| Key | Type | Meaning |
|---|---|---|
| `id` | text | Lower-case letters, digits, `.`, `_`, `-`; at most 64. Stays the same in every version. |
| `name` | text | Shown everywhere; at most 40 characters. |
| `version` | whole number | 1, 2, 3 ... Every update needs a higher number. |
| `versionName` | text | Optional, shown to people (for example `1.2`); at most 16 characters. |
| `creator` | text | Your name or team; at most 40 characters. |
| `description` | text | What it does; at most 300 characters. |
| `logo` | text | Always `"logo.svg"`. |
| `api` | number | Always `2` for this version of the tool system. |
| `minVersion` | number | The lowest app version code the tool needs (5.5 is 68 or later). |
| `permissions` | object | See [Permissions](#permissions). |
| `where` | list | `"home"` and/or `"editor"`: where the tool's form opens (Home › Tools, the editor's Add › Tools). |
| `inputs` | list | Fields of the form (see below). The form's **Run** calls `run(input, am)`. |
| `run` | text | Optional: other words for the form's **Run** button, at most 24 characters (version 81 or later; older versions show Run). |
| `settings` | list | Fields shown on the tool's page in Home › Tools. Every event gets them in `event.settings`. |
| `buttons` | list | Buttons in the layer tools, next to Crop and AI (see below). Each calls `onButton(id, event, am)`. |
| `badge` | true/false | The tool may show a short label at the top of the editor with `am.ui.badge(text)`. |
| `ticks` | true/false | `onTick(event, am)` runs once a second while a project is open and the app is in front. |
| `models` | list | Optional: AI models the tool downloads and runs (see [AI models](#ai-models)). Needs the `ai` permission and `minVersion` 81. |
| `window` | text | `"page"` (the default) opens the form as a full page. `"panel"` opens it in the editor as a small window over the project: a panel at the bottom on phones, a small window you can drag by its title on tablets and computers. Both close with the X or Back. Home › Tools always uses the page. |

A tool needs at least one of `where`, `buttons` or `ticks`.

### Fields (inputs and settings)

```json
{"id": "gravity", "type": "number", "label": "Gravity", "min": 1, "max": 10, "step": 0.5, "default": 4}
```

| `type` | Value your code gets | Extra keys |
|---|---|---|
| `number` | a number | `min`, `max`, `step`, `default` |
| `choice` | the index of the option (0, 1, ...) | `options` (1 to 12 labels), `default` |
| `switch` | `true` or `false` | `default` |
| `text` | text, at most 500 characters | `default` |
| `colour` | `"#RRGGBB"` | `default` |
| `video`, `image`, `audio`, `media` | a file handle such as `"f1"` (inputs only) | |
| `videos` | a list of handles (inputs only) | |

`id`: a letter, then letters, digits or `_`; at most 32. At most 24 fields. Labels at most 60 characters. The app draws every
field in its own style, so tools look like built-in tools.

### Buttons

```json
{"id": "drop", "label": "Physics", "place": "layer", "kinds": ["text"]}
```

- `label`: at most 24 characters. At most 8 buttons.
- `place`: `"layer"` (the only place in this version): the tool bar of the selected layer, after Crop and AI.
- `kinds`: which layers show the button. Empty or missing = every layer. Kinds: `text`, `shape`, `image`, `video`, `audio`,
  `drawing`, `camera`, `model`, `group`, `light`, `null`.
- The button shows the tool's logo.

## Entry points and events

Write these as plain function declarations at the top level of `main.js` (`function onButton(...) {}`, not `const onButton = ...`).
The app starts a fresh sandbox for every call: nothing you keep in variables survives to the next call. Use `am.storage` to keep
things.

| Function | When | Arguments |
|---|---|---|
| `run(input, am)` | the form's Run button | `input`: the form values by field id |
| `onButton(id, event, am)` | a button is pressed | `id`: the button id; `event`: see below |
| `onTick(event, am)` | once a second while editing (`ticks: true`) | `event`: see below |

`event` for `onButton`:

```js
{
  project: { id, name, width, height, fps, durationMs, timeMs },
  selected: ["123"],
  layers: [{ id, kind, name, text, startMs, endMs, x, y, rotation, scaleX, scaleY, opacity, locked, bounds, volume }],
  settings: { gravity: 4, ... }
}
```

- `project`, `selected` and `layers` need the `project` permission. Without it, `project` is only `{ id, name }`.
- Layer ids are text. `x`, `y`, `rotation` (degrees), `scaleX`, `scaleY` and `opacity` are values at the playhead (`timeMs`).
- `bounds` is `[left, top, right, bottom]` in project pixels at the playhead, or `null` when the layer is not shown there.
- `text` is the text of a text layer, otherwise `null`.
- `volume` is the volume of a sound or video layer (1 is normal, 5 the loudest). It is `null` for layers without sound and when
  the volume has keyframes (version 81 or later).

`event` for `onTick`: `{ project: { id, name }, openMs, idleMs, playing, settings }`. `openMs` is how long the project has been
open, `idleMs` how long since the last change.

What `run` returns: text (shown as the result), a file handle, or a list of handles (shown with Save, Share and, in a project,
Add to project). If an event throws, the app shows "Tool name: message". A tool that fails 3 times in a row is turned off;
people can turn it on again on its page.

## The am object

Calls need the permission in the last column. Calls you did not ask for do not exist (`am.haptics` is `undefined` without
`haptics`). Every call either returns a value or throws an `Error` with a message.

### Always there

| Call | Does |
|---|---|
| `am.log(text)` | Keeps a line for the error report (at most 200 lines). |
| `am.progress(0..1)`, `am.status(text)` | Progress bar and text while `run` works. |
| `am.ui.toast(text)` | A short message (at most 80 characters) shown when the call ends; for buttons, the way to say what happened. |
| `am.ui.badge(text)` | Label at the top of the editor, at most 24 characters; `""` hides it. Needs `badge: true`. |
| `am.wasm.load(name)` | Loads one of the tool's `.wasm` files. See [WebAssembly](#webassembly-rust-or-c). |
| `am.assets()` | Names of the sounds in the tool's package. |
| `am.asset(name)` | A file handle for one of them (for `am.project.addMedia`, `am.info`, `am.trim`, a module's `readFile` ...). |

### Project (`project`)

| Call | Does |
|---|---|
| `am.project.info()` | The same object as `event.project`. |
| `am.project.layers()` | The same list as `event.layers`. `am.project.layers({groups: true})` also lists the layers inside groups, right after their group: their `id` is `"group/layer"` (`"12/45"`), their times are times inside the group, their positions count from the group, and `bounds` is `null` (version 81 or later). At most 2000 layers. |
| `am.project.keyframes(layerId, property, keys)` | Replaces the keyframes of `location` (`[x, y]`), `rotation` (degrees), `scale` (`[x, y]`) or `opacity` (0 to 1). `keys` = `[[ms, value], ...]` in project time; times outside the layer are moved to its ends. At most 4096 keys a call and 20,000 an event. |
| `am.project.addEffect(layerId, effect, settings)` | Adds an effect at the end of a layer's effects, for example `am.project.addEffect(id, "posterize", {levels: 6})`. See [Effects and sound effects](#effects-and-sound-effects). |
| `am.project.addSoundEffect(layerId, effect, settings)` | Adds a sound effect to a sound or video layer, for example `am.project.addSoundEffect(id, "distortion", {drive: 30})`. |
| `am.project.setVolume(layerId, volume)` | Sets one volume (0 to 5, 1 is normal) for a whole sound or video layer. It replaces volume keyframes. |
| `am.project.frame({ms})` | Renders the whole project at the playhead (or at `ms`) at its full export size, at most 4096 pixels on the long side, and returns a PNG file. |
| `am.project.addMedia(file, {at: ms})` | Adds a video, picture or sound the tool made, downloaded or carries as a new layer (sounds become audio layers). Raw frames must go through `am.encode` first. |
| `am.project.media()` | The project's videos, pictures and sounds: `[{file, name, kind, layers}]`; `kind` is `"video"`, `"image"` or `"audio"`, `layers` are the ids of the layers that use it, `file` works with every media call (for example `am.frames`). |

Project changes are collected and applied when your function returns, as **one undo step**. If it throws, nothing changes.
Locked layers, and layers inside locked groups, are left alone.

### Effects and sound effects

For `addEffect`, `addSoundEffect` and `setVolume` (version 81 or later):

- Effects and their settings have the names of the files in `shared/assets/effects`: `posterize.json` is `"posterize"`, and its
  `params` list says what each setting is called, its type and its range. Settings you leave out keep their default.
- Numbers go into `float` and `angle` settings, `true` or `false` into `switch`, the index into `choice`, `[x, y]` into `point`,
  `"#RRGGBB"` into `color` and text into `text`. Numbers outside the range move to its nearest end.
- An unknown effect or setting, or the wrong kind of value, throws. A layer that can't take the effect (a picture effect on a
  sound, a sound effect on a text) is left alone, and so is a layer that already has 16 sound effects.
- `layerId` can be a layer inside a group, as `am.project.layers({groups: true})` gives it. At most 20,000 changes an event.
- Effects make playback slower, so add as few as you need.

| Sound effect | Settings |
|---|---|
| `"eq"` (Equalizer) | `lowFreq` 20 to 1000, `lowGain` -24 to 24, `mid1Freq` 20 to 20000, `mid1Gain` -24 to 24, `mid1Q` 0.1 to 10, `mid2Freq` 20 to 20000, `mid2Gain` -24 to 24, `mid2Q` 0.1 to 10, `mid3Freq` 20 to 20000, `mid3Gain` -24 to 24, `mid3Q` 0.1 to 10, `highFreq` 1000 to 20000, `highGain` -24 to 24 |
| `"lowpass"` (Low-pass) | `freq` 20 to 20000, `resonance` 0.1 to 10, `slope` 12 to 24 |
| `"highpass"` (High-pass) | `freq` 20 to 20000, `resonance` 0.1 to 10, `slope` 12 to 24 |
| `"reverb"` (Reverb) | `room` 0 to 1, `damping` 0 to 1, `wet` 0 to 1, `dry` 0 to 1, `width` 0 to 1, `preDelay` 0 to 200 |
| `"echo"` (Echo) | `time` 1 to 2000, `feedback` 0 to 0.95, `level` 0 to 1, `pingPong` 0 to 1, `lowCut` 20 to 2000 |
| `"compressor"` (Compressor) | `threshold` -60 to 0, `ratio` 1 to 20, `attack` 0.1 to 200, `release` 5 to 2000, `knee` 0 to 24, `makeup` 0 to 24 |
| `"gate"` (Noise Gate) | `threshold` -100 to 0, `attack` 0.1 to 200, `hold` 0 to 1000, `release` 5 to 2000, `range` 0 to 100 |
| `"highpitch"` (High Pitch) | `amount` 0 to 12 |
| `"lowpitch"` (Low Pitch) | `amount` 0 to 12 |
| `"voice"` (Voice Filter) | `pitch` -12 to 12, `bass` -12 to 12, `treble` -12 to 12, `muffle` 0 to 1, `thin` 0 to 1, `full` 0 to 1, `echo` 0 to 1, `reverb` 0 to 1, `pingPong` 0 to 1 |
| `"vibrato"` (Vibrato) | `rate` 0.5 to 12, `depth` 0 to 1 |
| `"ringmod"` (Ring Modulator) | `freq` 5 to 5000 |
| `"audio8d"` (8D Audio) | `turn` 1 to 30, `width` 0 to 1, `room` 0 to 1 |
| `"harmony"` (Harmony) | `pitch1` -12 to 12, `level1` 0 to 1, `pitch2` -12 to 12, `level2` 0 to 1 |
| `"distortion"` (Distortion) | `drive` 0 to 60, `tone` 500 to 20000, `level` -36 to 12 |
| `"basstreble"` (Bass & Treble) | `bass` -12 to 12, `treble` -12 to 12 |
| `"bassboost"` (Bass Boost) | `amount` 0 to 18, `freq` 40 to 250 |

Every sound effect also takes `mix` (0 to 1).

### Home background (`theme`)

| Call | Does |
|---|---|
| `am.theme.gradient(colours, angle)` | 2 to 4 `"#RRGGBB"` colours and an angle in degrees (0 = left to right, 90 = top to bottom). Stays until cleared or the tool is removed or turned off. |
| `am.theme.clear()` | Back to the normal background (only clears this tool's gradient). |

### Vibration (`haptics`)

| Call | Does |
|---|---|
| `am.haptics.play(kind)` | `"tick"`, `"click"`, `"heavy"` or `"double"`. Returns `true` when it played. It does not play when vibration is off in Settings, on computers, or after 4 in a second or 30 in a minute. |

### Storage (`storage`)

The tool's own folder on this device, at most 50 MB and 1000 files. Names: letters, digits, `.`, `_`, `-`, at most 64,
starting with a letter or digit.

| Call | Does |
|---|---|
| `am.storage.get(name)` | Text kept under `name`, or `null`. |
| `am.storage.set(name, text)` | Keeps text (at most 256 KB). |
| `am.storage.remove(name)` | Deletes it. |
| `am.storage.keep(file, name)` | Keeps a file the tool made. |
| `am.storage.file(name)` | A handle to a kept file, or `null`. |

### Videos, pictures and sound (`media`)

Files are handles (`"f1"`), never paths. A tool can only open what the person picked and what the tool made.

| Call | Returns |
|---|---|
| `am.info(file)` | `{name, video, width, height, durationMs, fps, audio, bytes, audioTracks}`; `audioTracks` is the number of sound tracks (version 81 or later) |
| `am.trim(file, {from, to, exact})` | a new file |
| `am.compress(file, {mb, quality, side, fps, sound})` | a new file |
| `am.extractAudio(file, {mp3, kbps, track})` | a new file; `track` (version 81 or later) picks one of several sound tracks, 1 is the first and what you get without it |
| `am.gif(file, {from, to, side, fps})` | a new file |
| `am.merge([files])` | a new file (2 to 50 videos) |
| `am.convertImage(file, "png" or "jpg" or "webp")` | a new file |
| `am.stills(file, [ms, ...], {side})` | a list of pictures (at most 200) |
| `am.frames(file, {times: [ms, ...]})` or `am.frames(file, {from, to, step, side, as})` | decoded frames: `[{file, ms, width, height}]`, see [Frames](#frames) |
| `am.encode([files], {fps, width, height})` | a new H.264 video from pictures or raw frames (1 to 600, 1 to 120 fps) |
| `am.keyframes(file)` | key frame times in ms |
| `am.beats(file)` | beat times in ms |
| `am.upscale(picture, {scale: 2 or 4, anime})` | a new picture made larger with the app's AI (the one in Tools › Enhance Image). The first use downloads the AI model. Not on Compatible builds or phones too weak for AI: it throws "AI upscaling isn't available on this device". |

### Frames

`am.frames` reads the real frames of a video (one you picked, a project video from `am.project.media()`, or one the tool made):

- `{times: [0, 40, 80]}` takes the frame nearest each time; `{from: 0, to: 2000}` takes every frame between, and `step: 100`
  takes one every 100 ms instead.
- `side` (16 to 4096, default 512) is the longest side; frames keep their shape and are turned the way the video is shown.
- `as: "png"` (default) gives PNG pictures; `as: "rgba"` gives raw files of `width × height × 4` bytes (red, green, blue, alpha)
  that a WebAssembly module can read with `readFile`.
- At most 600 frames a call; every frame counts toward the run's 2 GB of files, and Cancel stops between frames.

`am.encode(list, {fps})` puts pictures (or raw frames with `{width, height}`) back together as a video, which
`am.project.addMedia` adds as a clip. A simple frame-doubling tool:

```js
function run(input, am) {
  const shots = am.frames(input.video, {from: 0, to: 3000, side: 720, as: "rgba"});
  const blend = am.wasm.load("blend.wasm");
  const out = [];
  for (let i = 0; i < shots.length; i++) {
    out.push(shots[i].file);
    if (i + 1 == shots.length) break;
    const size = blend.readFile(shots[i].file, blend.call("a_ptr"));
    blend.readFile(shots[i + 1].file, blend.call("b_ptr"));
    blend.call("mix", size);
    out.push(blend.writeFile(blend.call("out_ptr"), size, "mid" + i + ".rgba"));
    am.progress(i / shots.length);
  }
  const clip = am.encode(out, {fps: 60, width: shots[0].width, height: shots[0].height});
  am.project.addMedia(clip, {at: 0});
  return clip;
}
```

### Clipboard (`clipboard`)

| Call | What it does |
|---|---|
| `am.clipboard.copy(picture)` | Copies a picture the tool made (for example from `am.project.frame()`) to the clipboard. Returns `true` when it worked. |

### Saving (`save`)

| Call | What it does |
|---|---|
| `am.save(file)` | Saves a picture or video the tool made to the gallery (Pictures or Movies › AbsentMotion; on computers the Pictures and Videos folders). Returns where it went. At most 10 a run. |

### AI (`ai`)

Calls for the models listed in `models` (see [AI models](#ai-models)). `id` is the model's id in tool.json.

| Call | What it does |
|---|---|
| `am.ai.ready(id)` | `true` when the model is downloaded |
| `am.ai.info(id)` | `{name, licence, host, bytes, ready, supported, inputs, outputs}`; `inputs` and `outputs` are the network's blob names once it is downloaded |
| `am.ai.download(id)` | Downloads the model (after the person agreed), with the run's progress bar and a working Cancel |
| `am.ai.upscale(id, picture, {scale})` | A new PNG made `scale` times larger (1, 2 or 4) by a model that has `"scale"` in tool.json; for networks that take a picture and give a picture |
| `am.ai.run(id, inputs, {outputs, pad})` | Runs any network. Returns one `{width, height, channels, ...}` per output. `pad: N` (1 to 128) is explained in [Any network](#any-network) |

Everything runs on the device's processor, never on the graphics chip. On Compatible builds, weak phones and 32-bit phones the
calls throw "AI isn't available on this device"; check `am.ai.info(id).supported` first if the tool has a fallback. On such a device
the tool's page shows that the model can't be used instead of a Download button, and running the tool does not ask to download.

In `onButton` and `onTick` nobody can be asked, so a model that is missing ends the call with "the AI model is not downloaded: open this tool's
page in Home > Tools and download it there". Tell people in your tool's description to download the model there first, or give the tool a
screen button that runs `run` instead.

### Internet (`network`, `download`)

| Call | Does |
|---|---|
| `am.fetch(url, {as: "json"})` | GET from an `https://` address on a declared host; text or JSON, at most 2 MB, 100 a run. |
| `am.download(url, {name})` | Downloads a file into the run (needs `download`); at most `maxMb` each, 20 a run. |

Only the exact hosts you list, only https on port 443, and never addresses inside the person's network. Redirects to other hosts
are refused.

## AI models

A tool can bring its own AI model, so a tool can do things the app's own AI does not: another upscaler, a frame interpolator,
a denoiser, a depth network. The model runs with the same engine as the app's own AI (ncnn), so it must be an
[ncnn](https://github.com/Tencent/ncnn) model: one `.param` file and one `.bin` file.

```json
"minVersion": 81,
"permissions": {"ai": true},
"models": [{
  "id": "lsdir",
  "name": "4xLSDIRCompact C3",
  "licence": "CC BY 4.0, Philip Hofmann",
  "scale": 4,
  "files": [
    {"name": "model.param", "url": "https://raw.githubusercontent.com/owner/repo/<commit>/model.param", "bytes": 2767, "sha256": "<64 lowercase hex>"},
    {"name": "model.bin", "url": "https://raw.githubusercontent.com/owner/repo/<commit>/model.bin", "bytes": 1247368, "sha256": "<64 lowercase hex>"}
  ]
}]
```

| Key | Meaning |
|---|---|
| `id` | Lower-case letters, digits, `_`, `-`; at most 32; not `con`, `prn`, `aux`, `nul`, `com1` or `lpt1` and the like, which Windows keeps for itself. What the `am.ai` calls take. |
| `name`, `licence` | Shown to people before the download; at most 40 and 80 characters. Credit the author and the licence. |
| `scale` | Optional: 2 or 4. Only for networks that make a picture 2 or 4 times larger; needed by `am.ai.upscale`. |
| `files` | Exactly two: one `.param` and one `.bin`, with the exact size in `bytes` and the `sha256` of each. File names are plain (no folders). |

Rules:

- `https://` on port 443 only, both files on one host, no query. Redirects are refused, so link to the final address. Use an address that never changes, for
  example a GitHub raw link with a commit in it, never `main`.
- At most 3 models per tool, 64 MB per model, the `.param` at most 2 MB. Only use models whose licence allows it, and say which.
- The signature covers tool.json, so the sizes and hashes cannot be swapped after review. The app checks size and SHA-256 after every download and again
  the first time a run uses the model; a file that does not match is deleted.
- Before anything downloads, people see the model's name, size, host and licence and have to agree. The tool's page in Home › Tools shows
  every model with its size and a Download or Delete button. Deleting a model, or removing the tool, deletes the files. The files do not count
  toward the tool's 50 MB of `storage`. When a tool runs and a model is missing, the form asks first, then the run's
  `am.ai.download` downloads it (not on mobile data unless the person allowed it).
- The app's ncnn is a small one. A network can use these layers: `BatchNorm`, `BinaryOp`, `Clip`, `Concat`, `Convolution`, `ConvolutionDepthWise`, `Crop`,
  `Deconvolution`, `Eltwise`, `ExpandDims`, `Flatten`, `GELU`, `Gemm`, `InnerProduct`, `Input`, `Interp`, `LayerNorm`, `MatMul`, `MemoryData`,
  `MultiHeadAttention`, `Noop`, `PReLU`, `Padding`, `Permute`, `PixelShuffle`, `Pooling`, `ReLU`, `Reduction`, `Reshape`, `Sigmoid`, `Slice`, `Softmax`,
  `Split`, `TanH`, `UnaryOp` and `rife.Warp`. A network with any other layer (for example InstanceNorm, HardSwish, Swish or DeconvolutionDepthWise) does not
  open: "The AI model could not run on this phone".
- A model file is untrusted, and a network is a program that works on big arrays. The app checks the `.param` text (at most 4000 layers, no absurd
  sizes), the size and hash of both files, the number of inputs and the size of what goes in and comes out (at most 4 million pixels and 16 million
  values), and before every layer that the sizes fit together. A network that fails or does not fit ends with a clear message. A model can only read the numbers
  you give it and cannot touch files or the internet. A tool's model cannot use recurrent layers, attention masks, 8-bit weights, weights that another
  layer computes, sizes made with an operator or a batch dimension (plain lists such as `0w,-1` work), or results of more than 500 million numbers.
  What the app cannot do is limit the memory a network uses while it runs: a big network on a big frame can need gigabytes, and then the system may
  close the app. Use small frames (`am.frames` with `side: 512` or less is a good start). The app refuses a call whose frames are clearly too big for the
  device's memory (about 1 KB for every pixel of the largest picture, against half of the device's memory), but a network that needs more than that
  per pixel is your tool's risk. Test on a weak device. The networks of all tools take turns: a second call waits until the first one has ended.

### Pictures in, pictures out

```js
function run(input, am) {
  if (!am.ai.ready("lsdir")) am.ai.download("lsdir");
  return am.ai.upscale("lsdir", input.picture, {scale: 2});
}
```

`am.ai.upscale` uses the app's own tiling, so big pictures work in the same memory as the app's Enhance Image: 4x up to 750,000
pixels, 2x up to 2,000,000, 1x up to 6,000,000 (the model's output is scaled down when `scale` is smaller than the model's `scale`).
`testdata/tools/photo-boost` is a finished example.

### Any network

`am.ai.run(id, inputs, {outputs})` feeds the network's inputs and returns its outputs. `inputs` is a list in the order of
`am.ai.info(id).inputs`, or an object with those names. Each input is one of:

| Input | Becomes |
|---|---|
| a number | one value (for example a time step between 0 and 1) |
| a list of numbers | that many values (up to 100,000) |
| a picture or raw frame file | a picture, red-green-blue channels, values 0 to 1. `{file, width, height, channels: 1, 3 or 4, range: 1 or 255}`; a raw `.rgba` frame from `am.frames` or a `.f32` file needs `width` and `height` |
| `{fill, width, height, channels}` | a plane of one value |

Pictures and floats are at most 4 million pixels and 16 million values in all. Each output is `{width, height, channels, file}`
(a PNG for 1, 3 or 4 channels) or, with `{outputs: [{as: "numbers" | "png" | "rgba" | "f32", range: 1 or 255}]}`, `values` (up to 100,000), a PNG, a raw
`.rgba` frame or raw floats. Where the network makes no real number (for example 0 divided by 0), `values` holds `null` and a picture 0. A one-channel picture or `fill` goes in as a plane of one channel, the shape a time step or a mask needs.

Many networks want a width and height that are a multiple of 32 (RIFE lite: 128). `pad: N` does that for you: every picture and `fill` input is made
bigger on the right and bottom to the next multiple of `N` by repeating its last row and column, and an output with exactly that padded size is cut back
to the size of the first picture. Numbers and lists are left alone. Give the pictures their real size; `pad` only changes what the network sees.
Cancel always ends the run, but a big network may take a moment to stop.

A frame interpolator in the style of Twixtor, with the real RIFE 4.25 lite network (inputs `in0` and `in1` are the two frames, `in2` is the time
step between them as a plane, and the single output `out0` is the new frame; read the names with `am.ai.info`):

```js
function run(input, am) {
  if (!am.ai.ready("rife")) am.ai.download("rife");
  const shots = am.frames(input.video, {from: 0, to: 3000, side: 512, as: "rgba"});
  const w = shots[0].width, h = shots[0].height;
  const frame = (shot) => ({file: shot.file, width: w, height: h, channels: 3});
  const out = [];
  for (let i = 0; i + 1 < shots.length; i++) {
    const mid = am.ai.run("rife", {in0: frame(shots[i]), in1: frame(shots[i + 1]), in2: {fill: 0.5, width: w, height: h, channels: 1}},
      {pad: 128, outputs: [{as: "rgba"}]});
    out.push(shots[i].file, mid[0].file);
    am.progress(i / shots.length);
  }
  out.push(shots[shots.length - 1].file);
  const clip = am.encode(out, {fps: Math.min(120, Math.round(am.info(input.video).fps * 2)), width: w, height: h});
  return clip;
}
```

The tool asks for the permissions `ai` and `media`; the new video is the tool's result, which people can open or save.

## Permissions

```json
"permissions": {"project": true, "storage": true, "network": {"hosts": ["api.example.com"]}, "download": {"maxMb": 20}}
```

| Permission | What people see before adding |
|---|---|
| `media` | Opens the videos, pictures and sounds you pick and makes new files from them |
| `storage` | Keeps its own files on this device |
| `project` | Reads and changes the open project (shown in red) |
| `theme` | Changes the background of Home |
| `haptics` | Vibrates the phone |
| `clipboard` | Copies pictures to the clipboard |
| `save` | Saves pictures and videos to your gallery |
| `network` | Connects to the internet, and the list of hosts (red) |
| `download` | Downloads files, up to N MB each (red; needs `network`) |
| `ai` | Downloads and runs the AI models listed in tool.json, on this device; the models are listed with size, host and licence (needs `models` and `minVersion` 81) |

Buttons, the badge and ticks are listed too. When an update asks for more, the new lines are marked **New** before people
update. Ask only for what you use: the review sends back tools that ask for more.

Never possible, whatever a tool asks: reading other files, other apps or other projects, the camera or microphone, sockets,
running programs, changing app settings, installing other tools, or doing anything after the app is closed.

## Limits

| | Limit |
|---|---|
| Memory | 64 MB of JavaScript memory (32 MB on 32-bit phones); 1 MB stack |
| Package | 100 MB (see [The package](#the-package)) |
| Work | A budget of JavaScript steps between app calls and in total; `onButton` and `onTick` get a quarter of what `run` gets |
| Time | 20 seconds without an app call ends a run (5 seconds for events) |
| WebAssembly | 2 billion instructions, 64 MB of memory (32 MB on 32-bit) per module, up to 512 MB for signed tools on big phones, 4 modules per call |
| Frames | 600 per `am.frames` or `am.encode` call |
| AI models | 3 per tool, 64 MB each (`.param` 2 MB); 16 million values and 4 million pixels per `am.ai.run`; 4000 layers |
| Files a run makes | 2 GB in all, 200 results |
| Ticks | One `onTick` a second, only while a project is open and the app is in front. All `onTick` calls together: 10 saves, 60 requests and 5 downloads per tool and minute |

When a limit is hit, the call ends with "the tool ran too long" or "out of memory". Stop and Cancel always work.

## JavaScript in tools

Tools run on QuickJS (modern JavaScript: `let`, `const`, arrow functions, classes, `Map`, `Set`, `JSON`, `Math`, regular
expressions, template strings).

Not there, on purpose: `eval`, `new Function`, `import`, `require`, `Date`, `Promise`/`async`, timers (`setTimeout`), typed
arrays, `Proxy`, `WeakRef`, `SharedArrayBuffer`, the DOM and `fetch` (use `am.fetch`). Code must be readable: minified or
obfuscated code is sent back in review.

## WebAssembly (Rust or C)

Use WebAssembly for maths that is too slow in JavaScript (physics, image maths, audio analysis). The JavaScript stays the glue:
it reads the event, calls the module, and calls `am`.

```js
const sim = am.wasm.load("physics.wasm");
const ptr = sim.call("bodies_ptr");
sim.write("f32", ptr, [x, y, halfWidth, halfHeight]);
sim.call("simulate", 1, 90, 30, 2400);
const track = sim.read("f32", sim.call("track_ptr"), 270);
```

| Member | Does |
|---|---|
| `exports` | Names of the exported functions. |
| `call(name, ...args)` | Calls an export. Numbers go in as the export's types (`i64` takes a number or a BigInt). Returns `undefined`, a number, or a list for several results. |
| `read(type, ptr, count)` | Reads `count` values from the module's exported `memory`: `u8`, `i8`, `u16`, `i16`, `u32`, `i32`, `f32`, `f64`. At most 1,000,000. |
| `write(type, ptr, values)` | Writes a list of numbers. |
| `text(ptr, length)` | Reads UTF-8 text. |
| `readFile(file, ptr)` | Copies a file handle's bytes (a raw frame, a picture, a sound, at most 32 MB) into memory at `ptr`; returns the byte count. |
| `writeFile(ptr, length, name)` | Saves `length` bytes from memory as a new file of the run and returns its handle (a `.rgba` name makes a raw frame for `am.encode`; `.png`, `.wav` and so on work with the other calls). |

Pass arrays through a static buffer the module exports a pointer to, as above.

What modules may use: WebAssembly 1.0 with sign extension, saturating float-to-int, bulk memory and multi-value (what Rust and
clang make by default). No SIMD, threads, exceptions or other proposals. Imports from module `env` or `am`, nothing else:
`sin cos tan asin acos atan atan2 exp log pow fmod` (f64) and `sinf cosf tanf atan2f expf logf powf fmodf` (f32), and
`am_print(ptr, len)` for a log line. A trap ends the call with "WebAssembly: <reason>", for example "WebAssembly: unreachable" or
"WebAssembly: out of bounds memory access".

### Rust

`Cargo.toml`:

```toml
[package]
name = "physics"
version = "1.0.0"
edition = "2021"

[lib]
crate-type = ["cdylib"]

[profile.release]
panic = "abort"
opt-level = "s"
```

`src/lib.rs`:

```rust
#![no_std]

#[panic_handler]
fn panic(_: &core::panic::PanicInfo) -> ! {
    core::arch::wasm32::unreachable()
}

static mut DATA: [f32; 4096] = [0.0; 4096];

#[no_mangle]
pub extern "C" fn data_ptr() -> *mut f32 {
    unsafe { core::ptr::addr_of_mut!(DATA).cast() }
}

#[no_mangle]
pub extern "C" fn fall(n: i32, dt: f32, gravity: f32) {
    let data = unsafe { &mut *core::ptr::addr_of_mut!(DATA) };
    for p in data.chunks_exact_mut(2).take(n.clamp(0, 2048) as usize) {
        p[1] += gravity * dt;
        p[0] += p[1] * dt;
    }
}
```

```sh
rustup target add wasm32-unknown-unknown
cargo build --release --target wasm32-unknown-unknown
cp target/wasm32-unknown-unknown/release/physics.wasm my-tool/
```

`no_std` has no `f32::sin`: declare `extern "C" { fn sinf(x: f32) -> f32; }` to use the app's, or use the `libm` crate.
A panic becomes a trap.

### C

```c
#define EXPORT(name) __attribute__((export_name(#name)))
static float data[4096];
EXPORT(data_ptr) float* data_ptr(void) { return data; }
EXPORT(fall) void fall(int n, float dt, float g) { for (int i = 0; i < n && i < 2048; i++) { data[2 * i + 1] += g * dt; data[2 * i] += data[2 * i + 1] * dt; } }
```

```sh
clang --target=wasm32 -O2 -nostdlib -fno-builtin -Wl,--no-entry -Wl,--export-dynamic -Wl,--allow-undefined -Wl,--strip-all -o fall.wasm fall.c
```

You need a clang with `wasm-ld` next to it (the Android NDK's `toolchains/llvm/prebuilt/<host>/bin`, LLVM from your package
manager, or wasi-sdk). There is no C library.

Send the Rust or C source with the tool. The review rebuilds the module and compares it.

## Logo

Every tool has `logo.svg`, drawn like the app's own icons so tools sit well next to Crop and AI:

- A line icon on a 24 × 24 grid: `viewBox="0 0 24 24"`, drawn inside about 2 to 22.
- One colour, set by the app: `stroke="currentColor"` (and `fill="currentColor"` only for small solid parts), `fill="none"` elsewhere.
- Stroke width 1.8, round ends and corners: `stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"`.
- Simple shapes that read at 18 pixels; no text, no fine detail.
- Only `<svg>`, `<g>` and `<path d="...">`. Allowed attributes: `fill`, `stroke`, `stroke-width`, `stroke-linecap`,
  `stroke-linejoin`, `stroke-miterlimit`, `fill-rule`, `clip-rule`, `opacity`, `fill-opacity`, `stroke-opacity` (and `viewBox`,
  `width`, `height`, `version`, `xmlns` on the root). No colours, styles, gradients, images, links, scripts or text.
  At most 200 elements and 16 KB.
- Do not use the AbsentMotion logo, other apps' logos or a tick mark that looks like a badge.

The app refuses a logo that breaks these rules ("The tool's logo.svg isn't a plain icon of shapes.").

## Testing your tool

**AbsentMotion Tester** is the latest AbsentMotion with tool verification off, for Android, Mac and Windows. Download it from
[AbsentMotion-Testing](https://github.com/Comett1225/AbsentMotion-Testing/releases). It is a separate app next to
AbsentMotion, with its own projects and settings. Then:

- Home › Tools › Added tools has **Add from file**. Pick your `.amtool`; the app shows its permissions as people will see them,
  with "Not checked: tool verification is off" instead of "Signed by AbsentMotion".
- Everything else works as for a signed tool: permissions, limits, one undo step.
- AbsentMotion itself still refuses unsigned tools ("This tool is not signed by AbsentMotion.").

The tester apps are built from this repository with `-PtesterBuild=true` on release builds (Android `assembleFossRelease`, computers `packageDmg` or `createRelease`).

A **developer build** of either app also has verification off:

```sh
./gradlew :app:installFossDebug -PtoolVerificationOff=true
cd pc && ./gradlew run -PtoolVerificationOff=true
```

It shows "Tool verification is off: tools are not checked and may be unsafe." when it starts. Release and packaged builds refuse
`-PtoolVerificationOff` ("toolVerificationOff is for debug builds only ..."); `tools/tool_verify_check.sh` checks this.

To try the maths of a WebAssembly module quickly, keep a small `run` that calls it and returns the numbers as text.

## Sending your tool

1. Make sure it works in a developer build and `java tools/ToolPack.java pack` makes a package without "left out" lines.
2. Put the folder (or the unsigned `.amtool`) and the Rust or C source of any `.wasm` on a file hosting site that anyone with
   the link can download from.
3. Send the link with the Community form (the link is at the top of the Community tab) and choose **Tool**. Say what the tool
   does and why it needs each permission.
4. The maintainer reads the code, runs it in a scanner that records what it does (app calls, permissions used, addresses it
   tries, files, time and memory) and checks it against what it asks for. Tools that hide what they do, reach hosts they did
   not list, or ask for more than they use are sent back with the reason.
5. When it passes, the maintainer signs it and adds it to Community under `tools/`. Your name stays as the creator.

## Updates and removal

- An update is a new package with a higher `version`. People see the new permissions marked **New** before they update.
  A lower version is refused, also after the tool was removed. The same version with other files is refused too.
- A tool's page in Home › Tools turns it off and on, changes its settings, and removes it with everything it kept.
- If a signed tool turns out to be unsafe, the maintainer lists it in Community, and every app that opens Community turns it
  off: "AbsentMotion turned this tool off because it isn't safe."

## Error messages

| Message | Why |
|---|---|
| This tool is not signed by AbsentMotion. | No signature, a changed file, or another key. |
| tool.json has a missing or wrong value: X | Check the key X against the tables above. |
| The tool's logo.svg isn't a plain icon of shapes. | See [Logo](#logo). |
| tool.json has a missing or wrong value: models.X | A model breaks a rule in [AI models](#ai-models): the `ai` permission and `minVersion` 81, one host on https, sizes, lower-case SHA-256, one `.param` and one `.bin`. |
| AI isn't available on this device | `am.ai` on a Compatible build, a weak phone or a 32-bit phone. |
| the model X is not downloaded: call am.ai.download first | `am.ai.upscale` or `am.ai.run` before the model was downloaded. |
| the AI model is not downloaded: open this tool's page in Home > Tools and download it there | `am.ai.download` in a button or timer call, where nobody can be asked. |
| the answer is over 4 MB | One call returned too much text, for example `numbers` of several outputs of `am.ai.run` (about 200,000 in all). Ask for less, or for `f32`, `rgba` or `png`. |
| the pictures are too big for this device's memory: use smaller frames | `am.ai.run` got frames that are clearly too big for the device's memory. Use a smaller `side`. |
| The AI model could not run on this phone | The network has a layer the app does not have, or its sizes do not fit together (see [AI models](#ai-models)). |
| An AI model file was damaged and was deleted. Download it again. | A model file no longer matches its size or SHA-256. It was deleted; the next run downloads it again. |
| Update AbsentMotion to use this tool. | `minVersion` or `api` is newer than the app. |
| A newer version of this tool was already added (N). | Raise `version`. |
| main.js has no function onButton | Declare it with `function onButton(id, event, am) {}`. |
| am.X is not a function / cannot read property of undefined | The tool did not ask for the permission that call needs. |
| too many saves a minute (or requests, downloads) | The `onTick` calls went over their limit in [Limits](#limits). Do it less often: 3 failed calls in a row turn the tool off. |
| the tool ran too long | A loop that does not end, or too much work for one call. |
| WebAssembly: ... | A trap or a module the app can't load. |
| X is not a sound file this app can play. | A file named like a sound whose first bytes are not that kind of sound. |
| The tool is too big. | Over the size table in [The package](#the-package) for its trust level. |
