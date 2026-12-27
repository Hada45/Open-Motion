---
title: The timeline
group: Interface
order: 4
summary: Layers as bars in time: scrubbing, trimming, moving, reordering, keyframes, bookmarks and snapping.
---
The timeline is the area under the play bar. Each layer is a row with a bar showing when the layer exists.

## Reading the timeline

- The **playhead** is a fixed vertical line in the middle. The content scrolls underneath it. The time pill on the ruler shows minutes, seconds and frames.
- **Ruler.** Tall ticks mark each second and shorter ones the half seconds and frames, depending on how far you have zoomed in.
- **Rows.** One row per layer, with the front layer on top. Inside an open group (see **Edit Group** in [Shapes, drawing and masks](@shapes)) only the layers of that group are listed. At the left, the eye shows or hides the layer (a hidden layer is not drawn and its sound is silent) and a tiny picture identifies it.
- **Bar colors.** Ordinary layers are teal with diagonal stripes, text layers are amber, camera layers are crimson and audio layers are violet with a waveform. Photos and videos show a strip of pictures. The layer name is written on the bar.
- **Label colors.** The layer menu can mark a layer with one of eleven label colors, shown as a small colored corner on the bar.
- **Keyframe diamonds.** Small diamonds on a bar are keyframes. They are bigger on the selected layer. While a property or effect is open, only its keyframes show at full size, and the layer's other keyframes show as small dim diamonds. See [Keyframes and easing](@keyframes).

Rows are normal height by default. For rows that are easier to hit with a finger, open the project settings, **Advanced**, and set **Timeline row height** to **Tall** or **Extra tall**.

![The timeline: the playhead and the time (1), the ruler (2), the eye of a layer (3), the layer bars (4) and a keyframe diamond (5).](img/timeline-rows.webp)

## Gestures

| To | Do this |
|---|---|
| Select a layer | Tap its bar or its row. |
| Show or hide a layer | Tap its eye. |
| Deselect | Tap the ruler or an empty area. |
| Move the playhead | Drag left or right anywhere. The movement continues for a moment when you let go and ends on a whole frame. |
| Scroll the layers | Drag up or down. |
| Zoom the timeline | Pinch with two fingers. |
| Trim a layer | Select it, then drag the round grip at the end you want to move. With several clips selected, dragging one grip moves that end of all of them. |
| Move a layer in time | Press and hold its bar until it lifts, then drag. |
| Change the layer order | Press and hold the empty part of a row (not the bar), then drag up or down. You can also drag the three lines at the right end of an unselected row. |
| Move a keyframe | Press and hold its diamond on the selected layer, then drag sideways. |
| Select several layers | Press and hold the eye or the name area of a row and slide up or down. |
| Bookmark | Tap the time pill on the ruler. |

A plain swipe across a bar only moves the playhead. This is on purpose: to move a clip you must press and hold it first, so a clip never moves by accident.

When a video or audio clip reaches the end of its file, the grip turns red and ticks: it cannot be made longer. To make a clip longer, slow it down with the **Speed** tool (see [Photos, video and speed](@media)).

On a phone you can pinch out until the whole project fits on the screen.

## Tracks timeline

The timeline normally has one row for each layer. In the **Tracks** style, clips that do not overlap in time share one line, as in a video editor. Lines for pictures, text and shapes come first, with the front line on top. Audio lines come after them. Each line has a header, **Track 1**, **Track 2** and so on, and **Audio 1**, **Audio 2** for sound.

- Tap a header to select every clip on that line. The eye and the lock of a header act on the whole line.
- Moving or trimming a clip works as before. Drop a clip on another line to change its place in the layer order. A clip cannot go on a line where it would overlap another clip.

Choose **Tracks** or **Layers** under **Timeline style** on the new project sheet, or later in the project settings under **Advanced**. The choice belongs to the project, and changing it moves no clip.

## Snapping

Trims, clip moves and keyframe moves snap to the playhead, bookmarks, the start and end of other layers and keyframes. A colored vertical line and a small vibration tell you when a snap happens. To stop snapping, turn off **Snapping in the timeline** in [Settings](@settings) > Editor; the vibration can be turned off there too.

## Bookmarks

Tap the time pill on the ruler to add a bookmark at the current frame. It shows as a pink flag. Tap the pill again at the same spot to remove it. Hold a bookmark on the ruler (right-click it on a computer) to open the **Marker** sheet: type a **Name** of up to 40 characters, pick one of six colors or the default pink, and tap **OK**. **Delete** removes the marker. The name is written next to the flag, and the color tints it. Bookmarks work as stops for the skip buttons and as snap points. **Mark Beats** (a tile of an audio layer, and an entry in the layer menu) adds bookmarks on the beats of a song: see [Audio](@audio).

**Markers From a MIDI File** is in the menu of a layer with sound. Tap **Choose MIDI File** and pick a `.mid` file. The dialog lists **All tracks** and each track with its number of notes. Pick one and tap **Place Markers**: a bookmark is added at the start of every note, counted from the playhead. Notes after the end of the project are left out. The app says when the file is not a MIDI file, is too big, has too many notes or has no notes.

## More timeline commands

- **Remove empty gaps** moves the later clips earlier so that no empty time is left between groups of clips. A clip that has its timing locked stays where it is. It is in the layer menu on a phone and in the right-click menu of the timeline on a computer, and it is grayed out when there is no gap.
- **Solo** is the last row of the right-click menu of a layer on a computer. It hides every other layer. The row then says **Show all again**, which brings back the layers as they were.
- **Set in point**, **Set out point** and **Clear in and out points** are in the same menus. They choose the part that **Export only a range** exports: see [Export](@export).
- **Show clip length in frames** in [Settings](@settings) adds the number of frames in brackets to the **Duration** shown while you trim a clip.

## The tools under a selected layer

When a layer is selected, a grid of tools appears at the bottom. The first row has five small buttons.

- **Speed** opens the Time Remapping panel for video and audio clips: see [Photos, video and speed](@media).
- **Trim start** cuts the clip so that it starts at the playhead.
- **Split** cuts the clip in two at the playhead. The second part becomes a new layer above the first.
- **Trim end** cuts the clip so that it ends at the playhead.
- **Volume** opens the volume panel for sound and for videos.

![The first row of the tool grid: the five small buttons (1).](img/tl-tools.webp)

If the playhead is outside the clip, the same buttons change meaning and the one that cannot be used is hidden. Before the clip the row shows **Extend the start to the playhead** and **Move the clip to the playhead**; after the clip it shows **Move the clip to the playhead** and **Extend the end to the playhead**. Moving the clip makes its start (or its end) jump to the playhead.

The large buttons below are the [layer tools](@layer-tools).
