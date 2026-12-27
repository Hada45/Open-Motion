---
title: Transitions and animations
group: Create
order: 8
summary: One-tap transitions between clips and In, Out and Loop animations for any layer.
---
Both write ordinary keyframes and effects that you can edit afterwards, so you can use them as a starting point.

## In, Out and Loop animations

1. Select a visual layer (not sound, a camera or a null).
2. Tap the round **Animate** button at the bottom right of the preview. The **Animations** sheet opens.
3. Choose **In**, **Out** or **Loop** at the top, then a category (All, Basic, Bounce, Shake, Aggressive, Glitch, 3D, Blur, Light & Colour or Warp) and a tile. **None** is first in the grid.
4. Set the **Duration**.

![The round Animate button (1) at the bottom right of the preview.](img/anim-button.webp)

![The animations sheet: In, Out and Loop (1), the animations (2) and Duration (3).](img/anim-sheet.webp)

| | Animations | Duration |
|---|---|---|
| **In** and **Out** | The animations listed by category below | 0.1 to 2 seconds (default 0.5) |
| **Loop** | Pulse, Wobble, Float, Rotate, Camera Shake, Heartbeat, Flicker, Jitter, Sway, Handheld | 0.2 to 4 seconds (default 1) |

The In and Out animations by category:

- **Basic:** Fade, Slide left, Slide right, Slide up, Slide down, Zoom in, Zoom out, Pop, Spin.
- **Bounce:** Bounce, Elastic Bounce, Skew Bounce, Swing.
- **Shake:** X Shake, Y Shake, Twitch, RGB Shake, Jitter, Regular Twitch, 3D Shake, Zoom Shake, Smooth Shake, Side Shake, Bounce Shake, Depth Shake.
- **Aggressive:** Hard Impact, Impact Flash, Aggressive Twitch, Violent Shake, Slam Shake, Tilt Impact, Stutter.
- **Glitch:** Glitch, RGB Glitch, Pixel Glitch, Block Glitch, VHS Glitch.
- **3D:** 3D Flip, 3D Flip Up, 3D Swing, 3D Tumble.
- **Blur:** Blur, Whip Zoom, Blur Zoom, Focus, Blur Slide Left, Blur Slide Right, Chroma Zoom, Spin Blur, Unblur Zoom, Stretch Blur, Vertical Blur, Echo.
- **Light & Colour:** Flash Pop, Gamma Punch, Glow Burst, Dark Flash, Color Pop.
- **Warp:** Bulge Punch, Wave, Twirl, Liquid Wobble, Pinch Pull.

The shakes **Slam Shake**, **Zoom Shake**, **Smooth Shake**, **Side Shake**, **Bounce Shake** and **Depth Shake** mirror the picture's edges so no empty background shows while the layer moves. **Handheld** is a slow, loose camera drift for the whole clip.

An In animation is placed at the start of the clip, an Out animation at its end, and a Loop animation runs for the whole clip. If that end of the clip already has a transition, picking an animation replaces it, and the sheet says so.

## Transitions between two clips

A transition blends one clip into the next. They need two visual clips where the second starts and ends later than the first.

1. Place the two clips so they touch or overlap. With nothing selected, a round **Transition** button appears at the bottom right of the timeline area, just above the **+** button, when the playhead is at the cut. Or select the two clips and tap **Add a transition between the two clips** in the bar at the bottom.
2. The **Transition** sheet shows "Clip A to Clip B", the categories (All, Basic, Slide, Wipe, Zoom & Spin, Blur, Light & Colour, Shake and Glitch) and a grid of transitions with **None** first.
3. Pick one and set the **Duration** (0.1 to 2 seconds, default 0.5).

![The Transition button (1) above the Add layer button (2), where the playhead is at the cut between two clips.](img/anim-transition-button.webp)

![The transition sheet: the two clips (1), the transitions (2) and Duration (3).](img/anim-transition.webp)

Available transitions: Cross dissolve, Dip to black, Dip to white, Slide left, Slide right, Slide up, Slide down, Push left, Push right, Push up, Push down, Wipe right, Wipe left, Wipe up, Wipe down, Clock wipe, Zoom in, Zoom out, Spin, Blur, Glow, Swirl, Whip pan, Glitch, Flash, Shake, Pixelate, Noise dissolve, Whip Pan Shake, Zoom Punch, Spin Whip, Glitch Snap, Flash Cut, Slide Bounce, Seamless Left, Seamless Right, Seamless Up, Seamless Down, Seamless Zoom In, Seamless Zoom Out, Seamless Spin, Card Turn, Pinch Cut, Stretch Whip, Impact Cut and Peak Flash. Push, Zoom in, Zoom out and Spin have motion blur. The Seamless transitions, Pinch Cut, Stretch Whip, Impact Cut and Peak Flash cut between the clips with one fast move, zoom, spin, stretch or flash, and mirror the edges of the picture so no empty background shows. The grid scrolls: swipe it up to see the last ones.

![The transition list scrolled to the end, with the newer transitions Glow (1), Swirl (2), Pixelate (3) and Noise dissolve (4).](img/anim-transition-new.webp)

If the clips do not overlap enough, the app moves or shortens them and tells you, for example "Moved ... earlier so the clips overlap." and "Shortened to 0.5 s to fit the clips." Sound, camera and null layers cannot have transitions.

To get the **Transition** button out of the way, swipe it sideways towards the edge of the screen; it comes back when you move the playhead. **Settings > Editor > Transition button in preview** moves it to the bottom left of the preview.

## Make your own

An effect, a Move/Transform effect or a set of keyframes does the same job with more control. Save a look you like as a preset to reuse it: see [Assets, templates and presets](@assets-templates).
