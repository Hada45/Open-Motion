---
title: Layer menus and multi-select
group: Interface
order: 7
summary: The layer menu, the copy and paste menu, and everything you can do with several layers at once.
---
## The layer menu

Select one layer and tap the three dots at the right of the top bar (**Layer menu**).

- **Save to My Assets** saves the layer or group as an asset. See [Assets, templates and presets](@assets-templates).
- **Flip Horizontally** and **Flip Vertically**.
- **Crop** (photos and videos) opens the Crop panel. See [Layer tools](@layer-tools).
- **Fit to Canvas** scales the layer evenly until it fits inside the canvas. **Fill the Canvas** scales it evenly until it covers the canvas. **Stretch to Canvas** stretches it to exactly the canvas.
- **Create Clipping Mask** clips this layer to the shape of the layer directly below it. **Release Clipping Mask** undoes it.
- **Ungroup** (groups) puts the layers of the group back into the project. See [Shapes, drawing and masks](@shapes).
- **Convert to Outline** turns text or a parametric shape into an editable path. Text loses its text content and font settings.
- **Extract Audio** (videos only) adds an audio layer from the video's sound and mutes the video. If the video has two or more sound tracks, a window lists them: tick the ones you want, and each becomes its own audio layer.
- **Track Motion** (videos only). See [Motion tracking](@tracking).
- **Mark Beats** (layers with sound) opens the **Beats** window, which sets bookmarks on the beats. Audio layers also have it as the tile **Beat Markers**. See [Audio](@audio).
- **Markers From a MIDI File** (layers with sound) adds bookmarks from the notes of a MIDI file: see [The timeline](@timeline#bookmarks).
- **Auto reframe** (videos) makes a wide video tall or square around its subject: see [Photos, video and speed](@media#auto-reframe).
- **Extend end to playhead** makes the layer last until the playhead. It is there when the playhead is after the end of the layer, and works for several selected layers too.
- **Remove empty gaps**, **Set in point**, **Set out point** and **Clear in and out points**. See [The timeline](@timeline#more-timeline-commands). **Clear in and out points** shows only while a range is set.
- **Media Info** (photos and videos) shows name, dimensions, frame rate, duration, format and size. **Swap media file** replaces that file in every layer that uses it.
- A row of **label colors**.

![The layer menu button (1) opens the layer menu (2).](img/lm-layer-menu.webp)

Audio layers have a shorter menu. Entries that do not apply to the layer are grayed out.

## The copy and paste menu

The sixth button of the play bar.

- **Select All Layers** starts a multi-selection.
- **Duplicate Layer** makes a copy just above the original, named "name Copy". With several layers selected it duplicates all of them.
- **Save Preset** saves the look of the layer. See [Assets, templates and presets](@assets-templates). It is only available when the layer has something worth saving.
- **Copy Layer** (with its style) copies the layer, its effects and keyframes. The clipboard lives in memory only and is empty again after you close the app.
- **Paste Layer** pastes at the playhead. With several layers, the earliest one starts at the playhead and the others keep their distance.
- **Paste Style** puts the look of the last copied layer onto the selected layer and replaces what it had. The arrow beside it opens a window where you choose the parts: **Color & Fill**, **Border & Shadow**, **Blending & Opacity**, **Move & Transform** (position, scale, rotation, pivot, skew and tilt, with their keyframes), **Effects** and **Speed**, also **Edit Text** when you copied a text and **Animations** when the copied layer has some. Then tap **Paste**. On a computer you also find every part under **Edit**, **Paste Style**.
- When you paste **Animations**, a transition pairs with the clip right before or after the layer; if there is none, it is skipped and a message says so. Sound, camera and null layers keep their effects, and locked layers are skipped.

![The copy and paste button (1) opens this menu (2).](img/lm-copy-paste.webp)

## Selecting several layers

Press and hold the eye or the name area of a layer row, then slide up or down across rows to select a range. After that, a tap on a row adds or removes it. Starting the slide on a row that is already selected deselects the range instead.

The top bar changes color and shows:

- **Cancel selection** (X) and the number of selected layers.
- **Group** puts the layers into one group layer that lasts as long as its members. **Group & Mask** and **Group & Exclude** do the same and set the top layer's blend mode to Mask or Exclude. **Group options** (three dots beside **Group**, when two or more layers are chosen) has **Group & Mask**, **Group & Exclude** and **Group as frames**. **Group as frames** puts each chosen visual layer on its own frame of one group, in the layer order, and opens its **Frame** panel so you can switch between them with keyframes: see [Layer tools](@layer-tools#frame). Sound layers are left out.
- **Link to parent** links every selected layer to one layer you pick (or to none). The list shows a small picture of each layer. Each layer stays where it is on screen. Layers that the chosen parent is already linked to are skipped.
- **Delete selected layers**.
- **Alignment options** (an arrow) opens **Align left**, **Align center**, **Align right**, **Align top**, **Align middle**, **Align bottom**, **Distribute vertically** and **Distribute horizontally** (three or more layers). One layer aligns to the canvas; several align to the box around the selection.

A second bar at the bottom of the screen works on the selected clips:

- **More actions** (three dots) opens a menu. On a computer its entries are tiles of the selection panel.
  - **Add an effect to all** opens the Effects Library and adds the effect you pick to every selected visual clip. **Paste All Effects** pastes the effects you copied in a layer's Effects panel onto every selected visual clip; it is grayed until you have copied some. Sound, camera and null layers are skipped, and a message tells you how many.
  - **Animate all** opens the In, Out and Loop animations and gives the one you pick to every selected visual layer. **Apply preset** opens your saved presets and applies the one you pick to every selected layer. Both are one step for Undo, and a message tells you how many layers got it.
  - **Paste Style** puts the look of the last copied layer onto every selected layer, and the arrow beside it lets you choose the parts, as above. It is grayed until you have used **Copy Layer**.
  - **Remove audio from all** sets the volume of every selected video to zero.
  - **Mute** sets the volume of every selected layer that has sound (videos and audio layers) to zero. When they are all muted the entry reads **Unmute** and sets them back to 100%. Locked layers are skipped.
  - **Stretch Timing** makes every selected clip longer or shorter together: pick a percentage (150% makes them one and a half times as long) and tap **Apply**. Their animations stretch with them and videos play slower or faster to fit; the earliest selected clip keeps its start.
- **Move clip starts to playhead** or **Move clip ends to playhead**
- **Trim start**, **Split at playhead** and **Trim end** work on every selected clip the playhead is on. If some selected clips end before the playhead, **Trim end** becomes **Extend the end to the playhead** and stretches them to it, so every selected clip ends at the playhead. Videos stop at the end of their footage.
- **Add a transition between the two clips** (two visual clips that overlap or touch). With more than two clips selected, the transition you pick goes on every cut between them, which is handy for auto captions that sit back to back. See [Transitions and animations](@animations).
- **Align clip starts**, **Align clip ends** and **Distribute clip starts** (three or more).

![Several layers selected: the top bar (1), the checked layers (2) and the bottom bar with the timing commands (3).](img/lm-multi.webp)

![The More actions button of the bottom bar (1) opens this menu (2).](img/lm-multi-more.webp)

![Stretch Timing (1) in the More actions menu opens a sheet where you pick how long the clips become (2) and tap Apply (3).](img/lm-stretch.webp)

On the timeline, every selected clip shows its trim grips. Dragging the grip of one of them moves the same end of every selected clip; each clip stops at its own limit, and the whole drag is one step for Undo.

Grouping from a multi-selection is the way to make a group. To change the layers inside a group later, select it and tap **Edit Group**; see [Shapes, drawing and masks](@shapes). To change a group that was inserted from an asset, open the original asset.
