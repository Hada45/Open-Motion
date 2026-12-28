---
title: Audio
group: Sound and AI
order: 1
summary: Add music and sounds, set volume, use audio effects and voice filters, mark beats and turn text into speech, all offline.
---
## Getting sound into a project

AbsentMotion has no built-in music or sound library: you use the audio files on your phone, the sound of your videos and voices made from text.

- **Add**, **Audio** tab: music and sounds stored on your phone. Tap a tile to hear it and tap its **+** strip to add it at the playhead. **View all** shows all your music, with Albums, Artists and Folders as tiles. The app asks for permission to read audio files the first time.
- **Record** (same tab) records your own voice: see below.
- **Text to Speech** (**Object / Asset** tab) turns text into a voice: see below.
- The sound of a **video clip** plays with the clip. **Extract Audio** in the layer menu splits it out into its own audio layer.
- Videos recorded with the in-app camera have the sound of the microphone, if you allowed it.
- The **Text Blips** effect gives a text layer a short blip for each letter it types: see [Text and fonts](@text).

An audio layer is named after the file and starts at the playhead. The project's length always follows the end of the last layer, so a long sound makes the project and the export longer.

On the timeline an audio layer is a violet bar with its waveform. The tools are **Speed**, trim and split, **Volume**, **Presets**, **Effects**, **Mark Beats** and **AI**. Voice filters are inside **Effects**. **AI** contains **Reduce Noise** and **Auto captions** for the selected clip.

![An audio layer on the timeline and its tools: Presets, Effects and AI (1).](img/audio-tools.webp)

## Volume

**Volume** (the speaker icon) opens the volume panel for sound clips and videos. The slider goes from 0 % to 500 % (default 100 %) and has a value box. Under the percentage the box also shows the level in dB, for example 0.0 dB at 100 %. It can be animated with the keyframe and easing buttons, which is how you make fade-ins and fade-outs. A clip at 0 % with no keyframes is muted, and the speaker icon shows it.

The first button of the panel, **Audio Effects**, opens the effects of the clip.

![The volume panel: Audio Effects (1), the volume slider (2), its value (3) and the keyframe button (4).](img/audio-volume.webp)

The sound of a clip follows its speed (see [Photos, video and speed](@media)). Sources with more than two channels are mixed down to stereo.

## Level meter

While the project plays, the level of the whole project shows on a meter. On a phone it is the thin line under the play bar: the left half grows out from the middle with the left channel and the right half with the right channel, and a side turns red when it clips. A tablet held sideways also shows a slim meter at the top left of the preview, and a computer shows it on the left of the window, right of the buttons and under the project name: an **L** and an **R** bar with the level of the whole project in dB under them.

## Audio effects

For a sound clip, **Effects** opens the effects library already on the **Audio** category. For a video clip, an **Audio** category sits in the normal library. Inside the volume panel, the **Audio Effects** button opens the list. In the list:

- Preset chips at the top replace the whole chain: **Radio**, **Telephone**, **Small Room**, **Hall**, **Stadium**, **Underwater**, **Echo**, **Bass Boost**, **Vocal Clarity** and **Noise Gate**.
- Each row has a name, an eye (**Bypass** that effect) and a grip (**Reorder**: the order is the processing order).
- **Add Audio Effect** offers the effects below. A clip can hold up to 16 units: every effect costs 1, **Voice Filter** costs 7.
- The buttons in the left column **Bypass** all effects at once or **Delete all**.

![Audio effects: the preset chips (1), Bypass (2) and Reorder (3) for each effect, bypass all (4) and Delete all (5).](img/audio-fx.webp)

Each effect has a **Mix** slider (0 to 100 %) and its own sliders. Double-tap a value to type it.

| Effect | Settings (range, default) |
|---|---|
| **Equalizer** | A low shelf, three middle bands and a high shelf. Low Freq 20 to 1000 Hz (120), Low Gain, Mid 1 to 3 Freq (400, 1500, 5000 Hz), Gain and Q (0.1 to 10), High Freq 1000 to 20000 Hz (10000), High Gain. Gains are -24 to 24 dB. |
| **Low-pass** | Cutoff 20 to 20000 Hz (5000), Resonance 0.1 to 10 (0.71), Slope 12 or 24 dB/oct |
| **High-pass** | Cutoff (200), Resonance, Slope, as above |
| **Reverb** | Room Size, Damping, Wet, Dry, Width (0 to 100 %), Pre-delay 0 to 200 ms |
| **Echo** | Time 1 to 2000 ms (250), Feedback 0 to 95 %, Echo Level, Ping-pong, Low Cut 20 to 2000 Hz |
| **Compressor** | Threshold -60 to 0 dB (-18), Ratio 1 to 20 (4), Attack, Release, Knee 0 to 24 dB, Makeup 0 to 24 dB |
| **Noise Gate** | Threshold -100 to 0 dB (-50), Attack, Hold, Release, Range 0 to 100 dB |
| **High Pitch** | Amount 0 to 12 semitones (5), shifts up, with a **Method**: **Classic**, **Music** or **Voice** |
| **Low Pitch** | Amount 0 to 12 semitones (5), shifts down, with a **Method**: **Classic**, **Music** or **Voice** |
| **Bass Boost** | Amount 0 to 18 dB (8), Frequency 40 to 250 Hz (110) |
| **Bass & Treble** | Bass -12 to 12 dB and Treble -12 to 12 dB, both 0 at the start. Two simple tone controls. |
| **Vibrato** | Rate 0.5 to 12 Hz (5), Depth 0 to 100 % (30) |
| **Ring Modulator** | Frequency 5 to 5000 Hz (100) |
| **8D Audio** | Turns the sound around the listener. **Seconds Per Turn** 1 to 30 (8), Width 0 to 100 %, **Room** 0 to 100 % (25) |
| **Harmony** | Adds two copies of the sound at other pitches. **Voice 1 Pitch** and **Voice 2 Pitch** -12 to 12 semitones (4 and 7), **Voice 1 Level** (50 %) and **Voice 2 Level** (35 %) |
| **Distortion** | Makes the sound loud and rough. **Drive** 0 to 60 dB (24), **Tone** 500 to 20000 Hz (9000), **Level** -36 to 12 dB (-6) |
| **Voice Filter** | Pitch -12 to 12 semitones with a **Method**, Bass, Treble, Muffle, Thin, Fullness, Echo, Reverb, Ping-pong |

Reverb and echo keep ringing after the clip ends, for up to ten seconds, and fade out. A limiter at the end of the chain is always on and cannot be edited; it keeps the total sound from clipping (the ceiling is -1 dB).

### Voice filters

Open **Effects > Voice filters** to see ten voices: **Helium**, **Deep**, **Bass Boost**, **Full Voice**, **Vocal Clarity**, **Echoey**, **Ethereal**, **Underwater**, **Cheap Mic** and **Telephone**. Picking one sets a single **Voice Filter** effect on the clip, which you can then fine tune in the audio effects. Picking another voice replaces it.

### Effects that follow the sound

Two effects of the effects library move or draw with the sound of the project, with no beat marks needed. Both have a **Sound** row: pick one sound layer, or leave **All sound** to follow everything that plays.

- **Audio React** (**Move/Transform** category) moves the layer with the sound. **Follow** picks **Volume**, **Bass**, **Mids** or **Treble**. **Size**, **Turn**, **Move**, **Shake** and **Fade When Quiet** say what a loud sound does to the layer, **Ignore Below** skips quiet sound, and **Rise** and **Fall** set how quickly it reacts and relaxes.
- **Audio Spectrum** (**Procedural** category) draws **Bars**, **Mirrored Bars**, a **Line** or a **Ring** that move with the sound, bass on the left and treble on the right. You set the number of bars (4 to 96), **Height**, **Resting Height**, **Gap**, **Roundness**, **Ring Size**, **Sensitivity**, **Smoothing**, two colors, **Color Across** and **Show Layer**. Without sound the bars rest.

## Reduce noise

The **AI** tool for audio clips reduces background noise on the phone: see [AI tools](@ai-tools).

## Mark Beats

**Beat Markers** is a tile in the tools of an audio layer, and **Mark Beats** an entry in the layer menu of any clip with sound. Both open the **Beats** window. It listens to that clip alone, on your device and without internet, and marks the beats it finds.

The slider next to **Auto-generate** chooses how many marks you get:

- **Light** marks the first beat of every bar and the drops.
- The middle marks every beat.
- **Intense** also marks the hits between the beats.

**½×** and **2×** mark half or twice as many beats, **Shift** moves the marks between the beats. Move the sound with your finger and tap **Add beat** or **Delete beat** to change single marks. The tick saves them as bookmarks. Songs that change their speed and live recordings work too. Speech and sounds without a rhythm say "No beats found".

Cut your video on the bookmarks: they are snap points on the timeline. The **Beat** effects (Beat Zoom, Beat Shake, Beat Flash and the others) and **Particles** set to **On Beats** move on these bookmarks; without bookmarks they follow their BPM setting.

## Record your voice

**Add**, **Audio**, **Record** records your voice with the microphone. The first time, the app asks for permission to use the microphone. Tap the round button to start and again to stop, watching the timer and the level meter. Then tap **Use** to add the recording as an audio layer at the playhead, or **Retake** to record again. The preview pauses while you record.

Turn on **Play the project while recording** to see and hear the project while you speak. It plays from the playhead, and the recording lands exactly where you spoke. Use headphones, or the microphone also picks up the sound of the project.

## Text to Speech

**Add**, **Object / Asset**, **Text to Speech** turns text into spoken audio with the voices that Android already has on your phone. It works offline and does not use any online service.

- A text box ("Type what the voice says").
- **Language** and **Voice** (voices are named "Voice 1", "Voice 2" and so on for each language). Only voices installed on the phone are listed, and voices that need the internet are hidden. If there are none, the app says "No offline voices on this device". You can add voices in your phone's own text to speech settings.
- **Speed** and **Pitch**, 50 % to 200 % (default 100 %).
- **Preview** speaks the text without adding anything. **Add** makes an audio layer at the playhead, named after the first characters of the text.

## Sound in your export

The mix of every audible clip (with volume, keyframes, speed and effects) is rendered when you export a video, and you can also export only the sound: see [Export](@export). To save the sound of a video file without opening a project, use **Extract Audio** in the Tools tab: see [The home screen](@home). Hidden layers are silent. If a file's sound cannot be read, the app tells you after the export and that clip is silent.
