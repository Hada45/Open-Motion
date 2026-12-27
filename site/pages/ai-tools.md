---
title: AI tools
group: Sound and AI
order: 2
summary: Auto captions, background removal, noise reduction, AI Enhance and AI Smooth. They run on your phone, offline, and the page says exactly what is downloaded.
---
Everything in this page **runs on your device**. Your photos, videos and sound are never uploaded. The only downloads are listed in the table at the end.

The AI tools are in three places: the **AI** category of the Effects Library (**Remove Background**, **Remove Background (video)**, **Reduce Noise**, **Enhance**, **Remove Object**, **Split into layers**, **Split Voice and Music** and **Depth Map**), the **Captions** button of the Add menu, and **AI Smooth**, one of the smoothing methods in a clip's **Smooth** tool and on the Export screen. For an audio or video clip, **AI > Auto captions** captions just that clip. Audio clips also have **AI > Reduce Noise**. A tool that does not fit the selected layer is grayed with a note such as "Select an image layer". One AI job runs at a time, with a progress bar and a **Cancel** button.

## Auto captions

Auto captions turns speech into text layers that appear in time with the voice.

1. Select an audio or video clip, then tap **AI > Auto captions**. Video clips also have an **Auto Captions** button on page 2 of the tool grid. This works only on that clip, including its trims and speed changes.
2. To caption the whole project instead, tap **+ > Captions** and choose **Whole project**. This entry also lets you choose one audio or video layer.
3. Choose the settings below and tap **Generate**.

![The Auto Captions sheet: Source (1), the sample (2), Language (3), Words per caption (4), the speech model (5), Appearance (6) and Generate (7).](img/ai-captions.webp)

| Setting | Choices |
|---|---|
| **Source** | **Whole project**, or one audio or video layer from the list, shown by name |
| **Language** | **Auto** (the speech decides the language) or **English** |
| **Words per caption** | A slider from 1 to 10 (default 4) |
| **Speech model** | **Standard** (about 264 MB, the default) or **Higher precision** (about 874 MB) |
| **Appearance** | Folded at first. Tap it to show the five rows below |
| **Font** | Opens the font browser |
| **Size** | 50 to 200 % (default 100 %) |
| **Color** | Eight swatches: white (default), yellow, orange, red, pink, green, blue and black, and **Custom** for any color |
| **Position** | **Top**, **Middle** or **Bottom** (default) |
| **Outline** | A border around the letters, on by default. When it is on, **Thickness** (0 to 50, default 6) and **Outline color** (the same swatches and **Custom**, default black) appear |

The sample caption in the middle of the sheet shows the look you choose, including its position.

The first time, the app asks before downloading a speech model. **Standard** (Whisper small) is about 264 MB. The optional **Higher precision** model (Whisper large-v3 turbo) is about 874 MB; it is the most accurate and takes longer. Both support multiple languages. Downloads come from the Whisper model repository on Hugging Face and are checked before use. Recognition then runs offline on your device. **Settings > Remove caption model** removes downloaded caption models, older ones included.

While captions are generated, the setup controls disappear. The centre shows the current stage, progress and estimated time remaining; **Cancel** is the only action. The estimate appears after enough work has completed and may change. Long recordings are processed in ten-minute parts.

The result is one text layer per caption, in time with the speech and selected together so that you can restyle them. Each caption starts on time, when its first word is spoken, and ends shortly after its last word. Captions break at sentence ends, commas and pauses; a longer phrase is split into even parts that stay within the word limit and three seconds. Lines the model makes up over music, such as a lone "Thank you.", and lines it repeats by mistake are left out. For a clip, caption timing follows its position in the project.

If there is no sound the app says "There is no sound to caption", and if no speech is found, "No speech was found".

### Import SRT

If you already have subtitles, tap **Import SRT** next to **Generate** and pick a `.srt` file. Each subtitle becomes a caption layer with the look chosen under **Appearance**, made the same way as Auto captions; no model is downloaded. Formatting such as italics, bold and colours is dropped, and a subtitle with two lines stays on two lines. Subtitles that overlap show together while they overlap. The times are project times; with a clip as the **Source** (or when you open the sheet from a clip), they are times in that clip's video or sound, so they follow its trims and speed. Subtitles after the end of the project, or of the clip, are left out, and one that runs past the end is cut there. A file without subtitles says "No captions found in the file".

## Remove Background

### Photos

Select a photo layer and open **Effects**, **Add Effect**, **AI**, **Remove Background**. The app cuts out the main subject and replaces the picture with a version with a transparent background. The original file is kept: the effect list shows a **Remove Background** row with an AI badge, and its button (**Undo this AI change and bring back the original**) restores the original picture.

Before it starts, a dialog shows the photo. **Keep everything** (the default) keeps every subject the app finds. To keep only one person or thing, tap it; tap more places to keep more, and tap a dot again to remove it. **Softness** feathers the edge of the cut-out and **Grow / Shrink** moves the edge out or in by a few pixels. They are applied when the cut-out is made. To change them, choose **Remove Background** again on the same layer: the dialog remembers your taps and settings, and the app starts again from the original photo.

### Standard or AI background removal 2.0

The first time you remove a background from a photo, the app asks which cut-out you want. The answer is kept, and you can change it any time in **Settings**, **Projects and media**, **Cut-out quality**.

- **Standard** is downloaded once (about 17 MB) the first time you remove a background. Then it is fast and works offline.
- **AI background removal 2.0** gives cleaner edges around hair and fine detail. It is an AI background removal model that is downloaded once (about 62 MB) and then works offline, on single photos only; videos always use Standard. It needs the Latest version of the app.

If AI background removal 2.0 cannot be downloaded or cannot finish a photo, the app uses Standard for that photo and tells you. To free the space again, tap **Delete AI background removal 2.0** under **Cut-out quality**; the app then goes back to Standard.

### Videos

Select a video layer and choose **Remove Background (video)**. A dialog says "Every frame of this clip is processed on this phone. The result is a group with the video and a mask layer above it." You choose the size of the mask: **Small 360p**, **Medium 540p** (default) or **Large 720p**, and the dialog estimates the number of frames and the storage needed. Tap **Start**.

The dialog also shows the first frame of the clip. **Keep everything** is the default. To keep only one person or thing, tap it on that frame: the app keeps the parts you tapped and follows them from frame to frame, together with anything that touches them, and leaves out everything else. The subject has to be visible on the first frame, so trim the clip to start where it is.

- A clip can be up to five minutes. For longer clips, trim or split it first.
- The app needs free storage for the mask video and warns if there is not enough.
- The result is a group called "name cut out" holding the original clip and a mask layer. To undo it, delete or ungroup the group; this tool has no restore button. Select the group and tap **Cut-out Edge** to change the **Softness** and **Grow / Shrink** of the edge while you watch the preview; **Reset** goes back to the edge as it was made.

### Fix the cut-out with a brush

If a hand is missing or a piece of the background stayed, paint it right: tap **Fix with a brush**. You find it in the **Remove Background** row in the layer's **Effects**, at the end of **Cut-out Edge** (videos), and at the end of the **Remove Background** dialog when the photo is already cut out.

![Fix with a brush: the brush on the picture (1), undo, redo, the result and Clear corrections (2), Bring back or Remove (3), size and soft edge (4), Stop at outlines (5), where a stroke counts (6) and the frame (7). The last two are only there for videos.](img/ai-cutout-brush.webp)

- What is removed is dark and red. **Bring back** paints it in again, **Remove** paints away what should go.
- **Size** is the size of the brush on the screen. Zoom in with two fingers to paint finer. **Soft edge** makes the border of a stroke softer. With a pen that feels pressure, pressing harder paints wider.
- **Stop at outlines** keeps a stroke inside the thing you paint: when you lift your finger, the stroke pulls back to the outline. In a video, the painted area also keeps to the outline when the thing changes its shape. Switch it off if the colors on both sides are almost the same.
- The eye shows the result. Undo and redo work stroke by stroke (a tap with two fingers undoes, with three fingers redoes), and **Clear corrections** goes back to what the AI made.
- In a video, first go to the frame that is wrong. Then choose where your strokes count: **This frame**, **From here on** or **Whole clip**. The painted area follows what you painted, and a gap you remove, for example between an arm and the body, stays with the person. If it slips off later, go to that frame and paint again: from there on the new strokes count.
- On a computer, scroll to zoom and hold {{keys:Space}} to move the picture. {{keys:LeftBracket}} {{keys:RightBracket}} change the size, {{keys:X}} switches between **Bring back** and **Remove**, and {{keys:Left}} {{keys:Right}} go to the frame before or after.

Tap **Done** to keep the corrections, or **Cancel** to leave everything as it was. The AI's own cut-out is kept, so you can come back later to paint more or to clear the corrections. **Cut-out Edge** still works on a corrected video. If you make the cut-out of a photo again, it starts without corrections.

## Split into layers

**Split into layers** finds the parts of a picture and makes each one its own layer. Choose it in the AI category for a picture layer, in **Tools** on the Home screen, or in the editor under **Add**, **Tools**. The tool tints every part it found with its own color and greys the parts it dropped. Tap a part to see it cut out, tap **All parts** to see them together, and use the tick on a part to keep or drop it. **Try again** looks for the parts with another grid of points. **Add all** with the number of parts adds each kept part as its own transparent picture layer in the same place and size, grouped above the picture. From Home the button reads **Save all**. The tool also finds hair, clothes and similar parts that it used to leave in the background, gives the outlines to the nearest part, and works on pictures that already have a transparent background.

## Split Voice and Music

**Split Voice and Music** is in the AI category for an audio layer, and for a video after you used **Extract Audio** on it. It makes two new audio layers, **Voice** and **Music and sounds**, and mutes the original layer. A dialog explains this and shows the one-time download (about 39 MB). A bar shows "Splitting the sound" with a percentage.

## Depth Map

**Depth Map** is in the AI category for a photo or a video layer. A dialog offers three results:

- **Depth map** makes a new layer where near parts are white and far parts are black.
- **Heatmap** makes the same in colors that you can change.
- **3D movement** makes a group in which near parts slide more than far parts, as if the camera moved sideways.

Tap **Start**. The first time, **Download and start** also downloads the model (about 50 MB). For a video, every frame is processed.

## Reduce Noise

Select a sound clip and tap **AI** in the tool grid (or **Reduce Noise** in the AI category). Choose what the noise is:

- **Voice recording**: "Removes the background noise behind speech."
- **Wind and rumble**: "Cuts low rumble and wind, then cleans up the rest."
- **Music or mixed sound**: "A gentle clean-up that keeps more of the original."

**Amount** sets how much of the noise is taken out; lower it to keep a little of the room sound. The first time, the button says **Download and start** and the noise model (about 4.1 MB) is downloaded once; if it cannot be downloaded, the built-in noise reduction is used.

Tap **Start**. The cleaned sound is saved as a new audio file for the clip, in mono, and the original stays untouched: the clip's effect list shows a **Reduce Noise** row with an AI badge and a button to bring back the original. For a video, use **Extract Audio** first and then clean the new audio layer.

## Enhance (video)

Select a video layer and choose **Enhance** in the AI category. Pick what to do; the **?** next to each choice explains it, says roughly how long it takes and which phones suit it.

| Choice | What it does | Clips up to |
|---|---|---|
| **Upscale 2x** | Doubles the width and height and draws in new detail | 720p |
| **Upscale 4x** | Four times wider and taller, for small clips such as old phone videos | 360p |
| **Sharpen detail** | Brings back fine detail and keeps the size | 1080p |
| **Sharpen faces** | Finds faces looking at the camera and sharpens only them, blended softly into the picture | any size |

- **Sharpen detail** has a **Quick, without AI** switch: it adds the normal **Sharpen** effect instead, which is instant and works on every phone.
- Choose **Realistic** for photos and real life or **Anime and cartoon** for drawings and animated video.
- **Keep film grain** cleans less noise, so grain and fine texture stay (needs a second small download).
- "Upscale 2x works on clips up to 720p" means the clip is too big for that choice; pick another choice or use a smaller clip.

Before you start, the dialog checks the phone and estimates the time, for example "About 4 min for this clip", "This phone will most likely struggle: about 2 h" or "This phone can't run it". After the model is downloaded it measures the speed with one small test frame, so the estimate gets better. Tap **Start** (or **Download and start** the first time).

Every frame is processed once and saved as a new video for the clip, with the clip's sound. Only the trimmed part of the clip is processed, and a clip can be up to five minutes. The screen stays on while it works, you can cancel at any time, and the app pauses when the phone gets too hot. The original is kept: the clip's effect list shows an **Enhance** row with an AI badge and a button that brings the original back, and **Undo** works too.

AI Enhance is slow on purpose: it draws real detail. On a recent top phone, 10 seconds of 540p video take about 5 to 10 minutes for **Upscale 2x**; mid-range and older phones take much longer. Short clips are the best fit.

## Enhance (image)

Select an image layer and choose **AI > Enhance**, or open **Tools > Enhance Image** on the Home screen and choose a photo. Choose **Realistic** for photos and real life, or **Anime and cartoon** for drawings. Both offer **Upscale 2x**, **Upscale 4x**, **Sharpen detail** and **Sharpen faces**. The dialog shows the image size limit for the chosen mode. Standard uses the same models as video; **Keep film grain** is available for realistic images with Standard.

On computers, image enhancement also offers **Standard** and **Max** quality, with Max selected initially. Max uses larger models and takes longer. Phones and tablets use Standard.

Tap **Start** and use **Cancel** to stop a job. The comparison opens when enhancement finishes. Drag anywhere across the image to move the divider: the original is on the left and the enhanced result is on the right. Move it to either edge to see one image completely. In the editor, **Compare** on the Enhance row opens it again; the row's restore button brings back the original, and Undo works. In the Home tool, tap **Save** to keep the result.

## Remove Object

Select an image or video layer and choose **AI > Remove Object**. The dialog shows the picture (for a video, its first frame).

- **Tap**: tap the person or thing to remove. The app finds its outline and shows it in red. Tap more things to add them, and tap a dot again to take it back.
- **Brush**: paint over what to remove, such as a logo, text or a shadow.
- **Grow** makes the area a little bigger, so edges and soft shadows go too.
- **Clear** starts the selection again.

Choose **Light** (fast and good for small things, about 15 MB) or **Strong** (the best fill for big areas such as a whole person, slower, about 98 MB). Each model is downloaded once, after the dialog has shown its size. Tap **Start** (or **Download and start** the first time).

The app fills the area with background that matches the rest of the picture and replaces the layer's picture with the result. The original is kept: the effect list shows a **Remove Object** row with an AI badge and a button that brings the original back, and **Undo** works. To remove something else too, choose **Remove Object** again.

For a video, every frame is processed and saved as a new video for the clip, with its sound. Tapped people and things are followed from frame to frame; brushed areas stay in place. When the camera stands still, background seen in other frames is used first, so the filled area stays steady and only parts that are never visible are made up. When the camera moves, each frame is filled on its own and the filled area can flicker a little. A clip can be up to five minutes, and **Light** suits videos best.

On a Mac with macOS 14 or later, tapping uses the Mac's own subject finder. Elsewhere the app's background removal model finds the outline (about 17 MB, downloaded once).

## AI Smooth

**AI Smooth** draws in-between frames with an AI model. It copes with fast motion and with edges that appear or disappear better than **Optical flow**, but it is much slower. Choose it as the method in a clip's **Smooth** tool (see [Photos, video and speed](@media)) or as the **Frame Interpolation** method when you export (see [Export](@export)).

- **Low** uses a lighter model and suits Good phones.
- **Medium** is the model to start with.
- **High** uses a larger model for the hardest scenes; keep it for Fast phones or short clips.

Each level has its own model, downloaded once (about 11 MB) after the app has shown its size. The dialog and the Export screen show the phone check and the time estimate. On a recent top phone, 10 seconds of 1080p video at 30 to 60 fps take about half a minute to a minute; Basic phones can take 10 minutes or more.

## AI models in Settings

**Settings**, **Projects and media** lists every downloaded AI model with its size and a **Delete** row. A deleted model is downloaded again the next time it is needed.

## What is downloaded

| Item | When | Size | From |
|---|---|---|---|
| Speech model for captions | After you confirm the download | about 264 MB Standard, or 874 MB Higher precision | Hugging Face |
| Background removal model | The first time you remove a background | about 17 MB | this project's GitHub releases |
| Noise reduction model | The first time you reduce noise, after you tap Download and start | about 10 MB | this project's GitHub releases |
| AI Enhance models | The first time you use Enhance, after you tap Download and start | about 2.4 MB (cartoon 1.3 MB, film grain 2.4 MB more) | this project's GitHub releases |
| AI Enhance Max models | The first time you choose Max for an image, computers only | about 32 MB Realistic or 8.6 MB Anime and cartoon | this project's GitHub releases |
| AI background removal 2.0 | The first time you remove a background with AI background removal 2.0 | about 62 MB | this project's GitHub releases |
| AI Smooth models | The first time you use AI Smooth at a level | about 11 MB per level | GitHub (the rife-ncnn-vulkan project) |
| Split Voice and Music model | The first time you use it, after you tap Download and start | about 39 MB | this project's GitHub releases |
| Split into layers model | The first time you use it, after you tap Download and start | about 25 MB | this project's GitHub releases |
| Depth Map model | The first time you use it, after you tap Download and start | about 50 MB | this project's GitHub releases |
| Remove Object models | The first time you use Remove Object, after you tap Download and start | about 15 MB Light or 98 MB Strong | this project's GitHub releases |
| Sharpen faces | Never: it uses Android's own face finder | | |

Every model is checked against a fixed fingerprint (SHA-256) before it is used; a damaged file is deleted and downloaded again. Nothing else is downloaded for AI. The [Privacy](@privacy) page lists every use of the internet.

## Speed

A short clip on a recent phone takes seconds to minutes; a long video or an older phone takes longer. Keep the app open and the screen on while a tool runs.

AI Smooth and AI Enhance run on the phone's processor on most phones. Newer graphics chips that are known to be safe for them (recent Snapdragon and Mali chips) are used instead, because they are much faster, and the time estimates follow the chip that will do the work. **Use the graphics chip for AI** in **Settings**, **Projects and media** turns this on or off. Turning it on for another chip shows a warning first: on some phones it can freeze the whole phone, and after a restart AI uses the processor again. If AI work on the graphics chip ever fails or is cut off, the app says so and uses the processor from then on.
