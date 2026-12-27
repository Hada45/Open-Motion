---
title: Keyframes and easing
group: Create
order: 1
summary: Animate any value over time, move and retime keyframes, shape the motion with easing curves.
---
A **keyframe** stores the value of one property at one moment. Between two keyframes the app calculates the values in between, which makes the animation. Almost every value can be animated: position, size, rotation, tilt, skew, opacity, colors, stroke, border and shadow settings, shape parameters, camera and model settings, volume, and the settings of effects.

## Add and remove keyframes

1. Select a layer and open a panel, for example **Transform**, **Opacity** or **Effects**.
2. Put the playhead at the time you want.
3. Tap the **Add keyframe** button (a diamond) in the left column of the panel. It turns into **Remove keyframe** while the playhead sits on a keyframe.

![In a panel: the keyframe button (1), a keyframe diamond on the layer bar (2) and Easing (3).](img/kf-panel.webp)

Good to know:

- Once a property has a keyframe, changing it at a time with no keyframe makes one there for you. You only need to add the first one by hand.
- Removing the last keyframe of a property leaves it fixed at that last value.
- To remove every keyframe of a property at once, hold the keyframe button (right-click it on a computer) and choose **Delete all keyframes**. It works on the property or the row that the button targets, and it is grayed when there are none.
- The keyframe button is grayed when the setting cannot be animated. Text content and size, and freehand drawings, have no keyframes. Shapes drawn with points have their own shape keyframes: see [Shapes, drawing and masks](@shapes).
- In a panel with several rows (Shape Options, Frame & Shadow, Camera Options), the selected row is the one that receives the keyframe. In **Transform**, **Move** animates X, Y and Z together; **Size**, **Rotate**, **3D rotation** (**Tilt** on a computer), **Skew** and **Pivot** are separate. A **Pivot** keyframe also keys the position, so the layer stays where it is.
- In **Effects**, each parameter of an open effect has its own keyframes. Tap the name of the parameter to make it the target.

## Record keyframes while playing

Press **Play** and drag the layer on the canvas or adjust a property in Transform while the preview plays. The change is recorded as keyframes, also on a property that has none yet. Release the drag to finish the recording; one undo removes the recording. The app keeps the keyframes needed to follow the motion.

Hold **Play** to choose a count-in of one, two or three seconds and a preview speed of 0.25x, 0.5x or 1x. On a computer, you can also right-click **Play**. Sound is muted below 1x; export is unaffected. Hold or right-click the add-keyframe button to turn on **Overwrite while recording**, which replaces existing keyframes in the recorded span.

## Keyframes on the timeline

Keyframes show as small diamonds on a layer's bar. On the selected layer they are larger, and the one under the playhead has a ring. While a property or an effect is open, only its diamonds show; with the tool grid showing, all the layer's diamonds show. While a property, an effect or a transition effect is open, the layer's other keyframes (its other properties and effects) show as small dim diamonds, so you can line a new keyframe up with them; they cannot be dragged.

- **Jump between them.** **Skip back** and **Skip forward** in the play bar stop at the keyframes of the selected layer (only the open property's or effect's when one is open).
- **Move a keyframe (retime).** Press and hold a diamond on the selected layer until it lifts, then drag sideways. It snaps to the playhead, bookmarks, other layers' ends and other keyframes (with a property or effect open, also the dim diamonds of the same layer), and stays inside the clip. One move is one undo step. If no property or effect is open, all of the layer's keyframes at that frame move together; if one is open, only its keyframes move. Adding a second finger cancels the move.
- **Speed** keyframes are added in the **Time Remapping** panel's **Normal** tab, and show on the timeline while that panel is open: see [Photos, video and speed](@media).

There is no copy and paste for a single keyframe. To reuse keyframes, copy the whole layer (they travel with it), copy an effect, or save a [preset](@assets-templates).

## Easing: the shape of the motion

By default a value moves in a straight line from one keyframe to the next. Easing changes how fast it moves in between.

Tap **Easing** (the curve button) in a panel. A graph opens for the segment that ends at the next keyframe. The playhead has to be between two keyframes of the property; otherwise the app asks you to add keyframes first.

![The easing graph: the curve handles (1), the ready-made curves (2), the kinds of curve (3), Reverse the curve (4) and More (5).](img/kf-easing.webp)

- Drag the handles on the graph to change the curve. A dashed line shows where the playhead is inside the segment, and the arrows under the graph move to the previous or next segment.
- Pick a kind of curve:

| Kind | What it does |
|---|---|
| **CUBIC BEZIER EASING** | A smooth curve with two handles. Presets: Linear, ease-in, ease-out, ease-in-out. |
| **BOUNCE** | Bounces at the end like a ball. |
| **ELASTIC** | Overshoots and springs back. |
| **CYCLIC** | Repeats a wave. |
| **RANDOM** | Jumpy random movement. |
| **STEPS** | Jumps in steps instead of moving smoothly. |
| **ELASTIC STEPS** | Steps that overshoot. |

- **Save curve** (the star button in the left column) keeps the current curve for every project. Saved curves appear as a row of buttons named Curve 1, Curve 2 and so on above the graph. Tap one to use it on this segment. Hold it (right-click on a computer) to **Rename** or **Delete** it. The app keeps up to 60 curves. With a **CYCLIC** curve, **Save curve** is in **More**. In the speed panel only the Linear and Cubic Bezier curves are listed.
- **Reverse the curve** mirrors the curve (not available for Linear).
- **More** has **Copy Curve** and **Paste Curve** (paste to the current segment), **Apply Curve to All Keyframes**, and **Enable Overshoot** or **Disable Overshoot** (Cubic Bezier only). Overshoot widens the graph so the handles can go past the start and end values, which makes the motion swing past its target and come back.

## Ready-made animation

You do not have to build every animation by hand. These all write ordinary keyframes or effects that you can edit afterwards.

- **Animate** (round button at the bottom right of the preview): In, Out and Loop animations. See [Transitions and animations](@animations).
- **Transitions** between two clips.
- **Camera Moves** such as Push In and Orbit. See [Camera layers and 3D](@camera-3d).
- Move/Transform effects such as Auto-Shake, Oscillate, Swing and Spin: see [Using effects](@effects-guide).
- **Presets** you saved from another layer.
