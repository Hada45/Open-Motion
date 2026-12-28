---
title: Photos, video and speed
group: Create
order: 5
summary: Add photos and videos, change their speed with a ruler or a curve, reverse a clip, freeze a frame and keep big videos smooth.
---
## Add photos and videos

Open the **Media** tab of the [Add menu](@add-menu) and tap a picture or video. It is added at the playhead and sized to fit the canvas, with the file's rotation respected. A video lasts as long as the file. You can also use **Camera** in the same tab to shoot something new.

With a keyboard, {{keys:cmd V}} adds a picture, GIF, video or https link that you copied, for example with **Copy image** in a browser, at the playhead. A layer you copied in AbsentMotion is pasted instead, until you copy something else. You can also drag pictures and videos in from a browser or a folder: on a computer, drop them on the **Media** panel to add them to the media list only, on the timeline to add them at that time, or anywhere else to add them at the playhead. On a tablet, drag them from another app in split screen. A GIF stays animated.

Photos and videos are rectangles with a picture fill, so all shape tools work on them: **Transform**, **Frame & Shadow**, **Opacity**, effects and so on.

By default the app keeps a copy of added media inside the project (the setting **Keep a copy of imported media in the project**). Files over 32 MB show "Copying ... into the project..." while the copy is made. If there is not enough free space the project keeps using the original file instead.

To fit a picture to the canvas, use the layer menu: **Fit to Canvas** shows the whole picture, **Fill the Canvas** covers the canvas and crops the edges, **Stretch to Canvas** distorts it to fit exactly. See [Layer menus and multi-select](@layer-menus).

![The layer menu of a video: Fit to Canvas, Fill the Canvas and Stretch to Canvas (1), and Media Info (2).](img/media-layer-menu.webp)

### Browse

**Browse** in the **Media** tab opens a full-screen picker for the photos and videos on the phone.

- The tabs are **All**, **Photos**, **Videos** and **Used Before**, which lists files that any of your projects already used. The search field filters by file name and album.
- The first drop-down at the top picks an album and the second sorts: **Newest first**, **Oldest first**, **Name** or **Longest first**. The album does not apply to **Used Before**. The app remembers the tab, the album and the sorting.
- Tap a file to choose it. The chosen files are numbered in the order you tapped, and a preview of the last one shows above or beside the grid. Tap a chosen file to show its preview, and tap it again to unchoose it.
- A video has a preview too. The strip under it, **Part to add**, has two handles: drag them to add only that part of the video. The part is at least 0.1 seconds long.
- **Add (3)**, with the number of chosen files, adds them all at the playhead. The X closes the picker.

### Mute videos when added

Turn on **Mute videos when added** in [Settings](@settings) and every video you add starts with its volume at zero. It is off by default. You can raise the volume later in **Volume**.

### Media Info and swapping a file

**Media Info** in the layer menu shows the file's name, dimensions, frame rate, duration, format and size. **Swap media file** opens the photo picker and replaces that file in every layer of the project that uses it. This is how to fix a layer whose file went missing.

## Speed

Select a video or sound clip and tap **Speed** (the first small button of the tool grid). The **Time Remapping** panel opens. It has tabs at the top: **Normal**, **Curve** and, for videos, **Remap**. It opens on **Remap** when Time Remap is on, and on **Normal** otherwise.

### Normal

- The buttons at the top set the start or the end of the clip to the playhead **without** trimming the video: the speed changes so that the same part of the video fits the new length. Only the buttons that fit where the playhead is are shown: **Extend the start to the playhead** before the clip, **Trim start** and **Trim end** inside it, **Extend the end to the playhead** after it.
- The ruler sets one speed for the whole clip, from 0.05x to 100x. Drag it sideways; it clicks at 1x. To change the speed over time, tap the **keyframe** button on the left, then move the playhead and change the speed again: the clip speeds up or slows down between the keyframes.
- The box next to the ruler shows the speed and a small picture that changes with it: a snail, a turtle, a walking person, a rabbit, a horse and, at the top, a cheetah. Double-tap the box to type an exact value.
- Under the ruler are the chips **Smooth**, **Reverse**, **Freeze Frame** and **Keep Pitch**. They are described below.

![The Time Remapping panel, Normal tab: the tabs (1), the buttons that set the start or the end (2), the ruler with the speed (3) and Smooth, Reverse and Freeze Frame (4).](img/media-speed.webp)

A speed curve is made of speed keyframes too, so with a curve the ruler changes the speed at the playhead.

The sound of a clip follows its speed, so its pitch changes with it. Turn on **Keep Pitch** to keep its pitch instead: the sound is stretched to the new length. **Method** next to it chooses how: **Music** keeps chords and beats clean, **Voice** keeps voices natural, and **Classic** is the sound of earlier versions and stays chosen until you change it.

### Curve

The **Curve** tab changes the speed over time, for example to slow down only the best moment. A row of tiles scrolls sideways. Tap a tile to apply it to the whole clip.

| Tile | What it does |
|---|---|
| **None** | Removes the curve: the clip plays at a constant 1x again |
| **Custom** | A flat 1x curve for you to shape yourself; it opens the editor at once |
| **Montage** | 1x, 2.5x, 0.6x, 2.5x, 1x |
| **Hero** | Fast at both ends, slow (0.3x) in the middle |
| **Bullet** | Even faster at both ends (3x), very slow (0.2x) in the middle |
| **Jump Cut** | 1x, with a spike to 4x in the middle |
| **Flash In** | Starts at 4x and eases to 1x |
| **Flash Out** | Stays at 1x, then speeds up to 4x at the end |

![The Curve tab: the tabs (1), the curve tiles (2) and the hint under them (3).](img/media-curve.webp)

Tap the chosen tile again to edit its curve. The editor shows the clip's pictures with the curve over them, between 0.1x and 10x, with a dashed line at 1x.

- **Move a point.** Touch a point and drag it. Up and down change its speed, and the speed snaps to 1x and gives a small tick; sideways changes its place in the clip. A touch or a drag on the empty graph moves the playhead along the clip instead.
- **Add point** puts a new point at the playhead, up to ten in all. Double-tap the curve itself to add a point there. With a point selected, the button becomes **Delete point**; the first and the last point cannot be deleted.
- The box at the bottom left shows the speed of the selected point, or the speed at the playhead when none is selected. Double-tap it to type a value.
- The top bar shows the clip's length in the middle. While you drag it shows the old and the new length, for example "3.7 s → 4.2 s", and the change is applied when you let go.
- **Reset** puts back the curve you opened (a flat 1x for **Custom**). The arrow at the top left closes the editor.
- **Smooth** is a switch here: it is the same as the **Smooth** chip.

![The speed curve editor: the top bar with the name, the length and Reset (1), the curve (2) and the speed, Add point and Smooth (3).](img/media-curve-edit.webp)

### Remap

**Remap** picks which moment of the video shows at each point of the layer. Tap **Turn on Time Remap**: the clip keeps playing as before, with a keyframe at its start and its end. **Clip time** is the moment of the video under the playhead; drag the ruler or double-tap the number to change it, and the keyframe button on the left adds a keyframe there. Keyframes that go up play the clip forward, the same value twice **freezes** it, and keyframes that go down play it **backwards**. Easing between keyframes works as on any other setting.

- **Reverse** turns the keyframes around, so the clip plays backwards.
- **Turn off** removes Time Remap; the Normal or Curve speed comes back.

The clip's sound is muted while Time Remap is on.

### Reverse

**Reverse** plays a video clip backwards, picture and sound. The app makes a reversed copy of the clip, so a long clip takes a while: a box shows **Reversing** and the time that is left, and **Cancel** stops it. A reversed clip has the chip lit in orange; tap **Reverse** again to go back to the original. The same button is on page 2 of the video's tool grid. A clip that has **Smooth** or **Enhance** must lose them first: the app says "Remove Smooth and Enhance from this clip before reversing it".

![Reverse at work: the box with the time that is left and Cancel (1).](img/reverse-progress.webp)

### Freeze Frame

**Freeze Frame** (when the playhead is inside the clip) asks for the **Seconds** to hold (0.1 to 30) and holds the picture at the playhead.

## Auto reframe

**Auto reframe** (in the layer menu of a video) turns a wide video into a tall or square one that follows the subject.

1. Select the video and choose **Auto reframe** in the layer menu.
2. Under **Format** pick **Project** to keep the size of the project, or **9:16**, **4:5**, **1:1** or **16:9**. A format other than **Project** changes the canvas of the project to that shape and keeps its short side.
3. Under **Movement** pick how fast the frame follows the subject: **Steady**, **Normal** or **Quick**.
4. **Zoom** crops in further, from 100% to 300%.
5. Tap **Apply**. A line shows "Finding the subject" with a percentage while the video is read.

The app looks for faces and for the most interesting part of the picture, and moves the video with keyframes so that the subject stays in the frame. It starts a new move at every cut in the video. You can edit the keyframes afterwards like any other.

## Big videos and the preview

A video larger than 1920 x 1080, or one with more than two seconds between its internal key pictures, is slow to scrub. By default AbsentMotion makes a smaller copy in the background (a thin line along the bar shows the progress) and uses it for the preview and the thumbnails. Exports always read the original file. You can turn this off or clear the copies in [Settings](@settings).

## Take the sound out of a video

**Extract Audio** in the layer menu makes an audio layer from the video's sound and mutes the video. The new layer keeps the video's timing, speed, volume and audio effects. A video with several sound tracks, such as a game recording with a separate microphone track, asks which tracks you want and makes one layer for each. See [Audio](@audio).

## Remove the background

The **AI** tools can cut the background from a photo or a video and reduce noise in a recording. They run on your phone. See [AI tools](@ai-tools).

## Smooth a clip

**Smooth** is the last chip under the ruler in a video clip's **Speed** panel, a switch in the curve editor and the button beside the tabs while **Remap** is on. It makes the in-between frames for that clip once and keeps them with the project, so the preview and every export show the smooth version. It is the best way to make slow motion look fluid: a 30 fps clip at half speed gets new frames between the real ones instead of showing each frame twice.

1. Select the video clip and open **Speed**.
2. Tap **Smooth**, then pick **Frame blending**, **Optical flow** or **AI Smooth** and a level (**Low**, **Medium**, **High**), and optionally **Motion Blur**. AI Smooth downloads its model once and shows how long it should take on this phone (see [AI tools](@ai-tools)).
3. Wait for it to finish. You can cancel at any time and nothing changes.

![The Smooth sheet: the method and the level (1), Motion Blur (2) and Start (3).](img/media-smooth.webp)

The original clip is kept: the clip shows a **Smooth** row with a restore button that brings the original back, and **Undo** works too. Smoothing again always starts from the original. Only the trimmed part of the clip is processed. The clip's sound is kept as it is.

## Smoother motion when you export

If your video clips have a lower frame rate than your export, the export screen can also add in-between frames and motion blur for the whole video. See **Frame Interpolation** and **Motion Blur** on the [Export](@export) page.
