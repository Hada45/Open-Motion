---
title: Using effects
group: Create
order: 2
summary: Add, stack, reorder, hide, copy and animate effects, and find the right one in the effects library.
---
An effect changes how a layer looks or moves: a blur, a glow, a color change, a shake. A layer can have as many effects as you like. AbsentMotion has {{effect_count}} effects in twelve categories. The [effects library](@effects) on this website lists every effect with all of its settings.

## Add an effect

1. Select a layer.
2. Tap **Effects** in the tool grid.
3. Tap **Add Effect** at the end of the list. The **Effects Library** opens.
4. Tap an effect. It is added with its standard settings and its settings open at once.

To read about an effect first, press and hold its tile. A page opens with an animated preview, a description, a star to mark it as a favorite (it fills in when it is one), **+ Standard Settings** and, for a few effects, ready-made presets.

## The Effects Library

- The top has a search box ("Search") that matches names first, then descriptions, and also finds AI tools and presets. If no name matches, it also looks for effects by what they do, so words like "trail", "crack", "stop-motion" or "typing" find fitting effects.
- A strip of three recommended effects for the selected layer: up to two that you use most on that kind of layer (video, photo, text, shape, group or 3D model), and at least one that fits the layer, such as Chroma Key for a green-screen clip. Effects you keep passing over make room for others. Then a grid of your **Recent** or **Favorite** effects, then the categories. To switch between Recent and Favorite, tap the two small icons, swipe left or right on the grid, or press and hold the icons until the phone vibrates and slide your thumb (right for Favorite, left for Recent).
- **Categories:** Color & Light, Drawing & Edge, Blur, Distortion/Warp, Procedural, 3D, Move/Transform, Repeat, Matte/Mask/Key, Opacity/Visibility, Text and Other. After them, a **New** category lists only the effects added in the current version and its updates (5.3, 5.3.1 and so on). An **Audio** category appears for layers that have sound, and **AI** holds the AI tools.
- An effect that cannot run on your phone is grayed out.
- Inside a category, swipe left for the next category and right for the previous one.

![The Effects Library: search (1), the recommended effects (2), recent and favorite effects (3) and the categories (4).](img/fx-library.webp)

![Inside a category (1), swipe left or right (2) to go to the next or previous category.](img/fx-category-swipe.webp)

## Settings of an effect

Tap an effect in the list to open it. Its header has the effect name, a three-dot menu and a trash can.

![An open effect: its header (1) and a setting with its ruler and value (2).](img/effects.webp)

- Each number has a ruler and a value box. Tap the name of a setting to make it the target of the keyframe button. Settings that are positions can be moved by dragging on the preview.
- A color setting opens a row of quick swatches and a field for the exact color. The popup also shows the name and the colors of the chosen palette; tap the name to open your [palettes](@layer-tools#color-palettes).
- A switch turns an option on or off. A choice opens a list.
- A palette setting (in Palette Map and Retro Dither) shows all of its colors. **Presets** lists old console and computer palettes such as PICO-8, Game Boy and Commodore 64. **Import** reads a palette file: a picture with up to 256 colors (bigger ones are reduced to 256), Photoshop .ase or .act, GIMP .gpl, .pal, .hex or Paint.NET .txt, like the palettes you can download from Lospec.
- The dither pattern of Retro Dither (**Dither**) and Palette Map (**Dither Pattern**) opens a sheet with a small sample picture of every pattern, so you can choose by how it looks. The chosen pattern has an orange frame. Swipe the grid up to see the rest.
- The three-dot menu has **Effect Info**, **Reset to Defaults**, **Duplicate**, **Copy Effect** and **Paste Effect Values** (when you copied one effect of the same kind).
- The trash can removes the effect. Tap the header to close it.

![The Dither picker: every pattern has a small sample picture (1).](img/fx-dither.webp)

If the layer is a parent of other layers, a switch **Apply to Children** appears at the top of the effect (not for Move or Repeat effects).

## The effect list

- The order matters: effects at the top are applied first. Hold the grip (**Reorder**) of a row and drag it to change the order. A short tap on the grip opens the effect, like a tap anywhere else on the row.
- The eye (**Visibility**) hides an effect without deleting it.
- Swipe a row to the left to delete that effect. Undo brings it back.
- **More** in the left column has **Copy Effects** (you tick which ones) and **Paste Effect** or **Paste Effects**, which adds the copied effects at the end of the list of the selected layer.

![The effect list: Reorder (1), Visibility (2), More (3) and Add Effect (4).](img/fx-list.webp)

![Swiping an effect to the left (1) shows the bin (2); let go to delete it.](img/fx-swipe-delete.webp)

### Effects on many layers at once

Select several layers (see [Layer menus and multi-select](@layer-menus)) and tap **Effects** in the bottom bar. **Add an effect to all** opens the Effects Library and puts the effect you pick on every selected layer. **Paste All Effects** puts on every selected layer the effects you copied in one layer. Sound, camera and null layers are skipped.

## Animate an effect

Every number, color and position in an effect can have keyframes. Open the effect, tap the name of the setting, put the playhead where you want, and tap the keyframe button. The easing button shapes the movement between keyframes. See [Keyframes and easing](@keyframes).

## Presets inside effects

Ten effects come with ready-made presets: Text Progress (Typewriter, Fade In by Word, Slide Up by Letter, Pop In), Text Transform (Wave, Spin Cascade), Text Randomizer (Scramble), Count Up/Down (Count Up), Text Shake (Nervous, Scared, Uneasy, Floaty, Wavy, Dizzy, Wobbly), Text Blips (Hero, Monster, Robot, Fast Talker, Typewriter), ASCII (Terminal, Binary Rain, Amber Monitor, Newspaper, Blocks, Line Art), Particles (Snow, Sparks, Confetti, Bubbles, Dust, Hearts, Twinkle, Petals, Layer Fountain, Beat Confetti), Light & Shadow (Warm Lamp, Sunset, Neon) and 3D Book (Open, Flip Through).

- On an open effect, tap **Presets** in its header. A list shows each preset with a small picture; tap one to use it.
- In the library, press and hold the effect: its page lists the presets under **PRESET**, with pictures.
- The star next to a preset marks it as a favorite. Favorite presets come first in the library's **Favorite** strip.
- Searching for a preset's name finds its effect.

These are different from the **Presets** tool of a layer, which keeps your own looks: see [Assets, templates and presets](@assets-templates).

## Special kinds of effects

- **Move/Transform** effects (Auto-Shake, Oscillate, Swing, Spin, Random Displacement, Random Jitter, Pulse Size, Offset, Move Along Path) animate a layer by themselves. **Scale Assist** is also here and **Parenting Helper** is in **Other**: see below.
- **Repeat** effects make copies in a line, a circle, a grid, along a path or scattered. See **Repeat: delay and random per copy** below.
- **3D** effects turn a layer into a cube, sphere, torus and other solids, or show it in a book or on the screen of a phone, tablet or monitor. The Rotate tab then controls the effect's rotation.
- The **Beat** effects (Beat Blur, Beat Flash, Beat Glitch, Beat Glow, Beat Pulse, Beat RGB Split, Beat Rotate, Beat Shake and Beat Zoom) hit on every beat of the music. Each one is in the category of the look it makes, such as Beat Shake in Move/Transform, and searching for "beat" finds them all. Select the music clip and tap **Mark Beats** in its tools or its layer menu first; without beat marks they follow the **BPM** setting. See [Audio](@audio).
- **Matte/Mask/Key** effects (Chroma Key, Luma Key) remove a color or the dark and bright parts of a layer, for example a green screen.
- **Text** effects (Text Progress, Text Transform, Text Randomizer, Text Shake, Text Blips, Font Weight, Count Up/Down, Timecode, Text Along Path) animate text letter by letter. See [Text and fonts](@text).
- **Audio** effects work on sound: see [Audio](@audio).
- **AI** tools (Remove Background, Reduce Noise) run on the phone: see [AI tools](@ai-tools).
- **Other** holds **Copy Background**, the adjustment layer: see below.

**Crop**, a Matte/Mask/Key effect, cuts the edges off a layer. Layers also have a **Crop** button, on page 2 of the tool grid, that shows the crop on the canvas: see [Layer tools](@layer-tools).

### Particles

**Particles** (in Procedural) sends particles flying out of the layer. **Particle** picks what they are: Snow, Sparks, Confetti, Bubbles, Dust, Hearts, Stars, Petals or small copies of the **Layer** itself. **Emitter** is where they start: a **Point**, a **Line**, an **Area** or the **Outline** of the layer. **Emission** is when: **Continuous** (a **Rate** per second), **Burst** (a **Count** at the moment you choose) or **On Beats** (a burst on every beat of the music, which needs the beat marks described above). Further down are the **Lifetime**, **Speed** and **Direction** of the particles, the forces **Gravity**, **Wind** and **Swirl**, and their **Size** and **Color**. **More Settings** opens the fine controls. It has ten presets to start from (see **Presets inside effects** above).

![The Particles effect: the snow in the preview (1) and its first settings (2).](img/fx-particles.webp)

With **Depth** switched on, particles also fly toward or away from the camera: **Z Speed** moves them in depth, **Z Spread** gives them different starting depths and **Perspective** sets how much smaller far particles look. They then also follow the layer's 3D rotation, and with **Sort** set to **By piece** each particle sorts by depth among the pieces of other 3D layers: see [Camera layers and 3D](@camera-3d).

### 3D Scatter, 3D Fracture and Video Feedback

**3D Scatter** (in 3D) turns the layer into a grid of small cubes, spheres, squares or circles that take the layer's colors. **Grid Spacing** and **Piece Size** set the grid, **Grid Depth** adds rows behind it, **Scatter** throws the pieces apart in 3D and **Twist Angle** turns the grid around the **Twist Axis**. The light settings shade the pieces.

**3D Fracture** (in 3D) breaks the layer into glass shards. Animate **Progress** from 0 (whole) to 1 (broken); **Impact Point**, **Force**, **Gravity**, **Spin** and **Depth Push** decide how the shards fly.

Both follow the layer's own 3D rotation, its parent's and the camera, and turn with it when it tilts or orbits. Their pieces sit in front of and behind each other. With **Depth order** on, the whole effect also sits in front of or behind other layers by its depth. With **Sort** set to **By piece**, its pieces also slot in between the pieces of other layers; **Mix pieces with other layers** on the effect card turns this off for one layer. Light layers shade the pieces. See [Camera layers and 3D](@camera-3d).

**Video Feedback** (in Repeat) draws the layer inside itself again and again, like a camera pointed at its own screen. **Zoom**, **Rotation** and **Offset** set each step; with **Use Layer Transform** on, moving, scaling or turning the layer steers the tunnel. **Fade** and **Hue Shift** change each copy, and **Delay** makes the inner copies follow the layer's animation a moment later.

### 3D Copies

**3D Copies** (in 3D) places copies of a layer in space. It works on pictures, videos, text, groups, 3D shapes and 3D models.

- **Copies X**, **Copies Y** and **Copies Z** set how many stand side by side, above each other and behind each other. The first copy stays where the layer is. There can be up to 256 copies in all.
- **Distance X**, **Distance Y** and **Distance Z** set how far apart they stand. A negative number goes the other way.
- **Turn X**, **Turn Y** and **Turn Z** turn every copy a little more than the one before it.
- **Mirror X**, **Mirror Y** and **Mirror Z** add a mirrored copy on the other side of the pivot point for every copy that does not stand on the pivot point itself. For a mirrored copy of a single layer, move its pivot point first.

With a camera the copies cover each other by their depth and turn with the camera, and light layers shade copies of 3D models. Many copies of a 3D shape or a group take longer to draw. Layers that are clipped to the layer stay with the first copy.

### Rounded Edges

**Cube**, **Star Prism** and **Raster Extrude** (3D Text) have a setting called **Rounded Edges**. Box, Cylinder and Hexagonal Prism have **Smoothing** for this. At 0 the edges are as they were. Higher values make them round, so they catch the light. With **Raster Extrude**, the rounding follows the outline of the letters or the picture.

### 3D Book, 3D Phone, 3D Tablet and 3D Monitor

**3D Book** (in 3D) makes a book out of your pictures and videos. The pages turn one after the other.

1. Select the pictures and videos and tap **Group**. Then add **3D Book** to the group. Every layer becomes a page, and the lowest layer is the cover.
2. Move **Page** to turn the pages. At 0 the book is closed, at 1 it is open, and at 1.5 the next page is halfway over.
3. To let the book turn its own pages, set keyframes on **Page**, or tap **Presets** and choose **Flip Through**. It turns as many pages as your group has.

Hidden layers are left out, and a mask stays with the page below it. Videos and keyframes keep running on their page. A page stays empty before its layer starts and after it ends, so make the layers as long as the group. On a single layer, every page shows the same picture. **Across Both Pages** spreads one picture over both pages. With **Close at the End** on, the book closes after the last page.

**3D Phone**, **3D Tablet** and **3D Monitor** show a picture, a video, a text or a group on a screen, in its true colors. **Direction** stands the phone or tablet upright or lays it sideways. **Picture** sets how the layer fits the screen: **Fill** covers the whole screen, **Fit** shows the whole layer. **Screen Shape** and **Ratio** change the shape of the screen. **Reflection** is off at first.

Turn all four with the Rotate tab, or with **Rotation X**, **Rotation Y** and **Rotation Z**.

### 2D Bones

**2D Bones** (in Distortion/Warp) puts a skeleton inside a picture, a drawing or a group. You turn the bones and the picture bends with them. Use it for an arm, a leg, a tail or hair.

1. Select the layer, open **Effects**, **Add Effect**, **Distortion/Warp**, **2D Bones**.
2. Tap **Start With 2 Bones**. The effect puts a first bone chain inside the layer.
3. Turn on **Edit Bones**. Tap along the limb to add a bone to the chosen joint, and drag a joint to move it. Tap with no joint chosen to start another chain. A layer can have up to 32 joints.
4. Turn **Edit Bones** off to pose. Drag a joint in the preview, or use the value boxes in its row. The **Start** joint also moves the whole skeleton with X and Y boxes. The other joints turn by an angle.
5. With more than two joints, **Drag turns** says how many bones turn when you drag a joint: **One Bone**, **Two Bones** or **Whole Chain**.
6. Choose a joint row to see its **Stretch** (not on **Start**) and **Overlap**: **Behind**, **Normal** or **In Front**.
7. Set **Swing** in the effect to **Chosen Bones** or **All Bones** and hair, ears or a tail move on their own. With **Chosen Bones**, each joint row has a **Swing** switch, **On** or **Off**. **Stiffness**, **Damping**, **Gravity**, **Air Drag**, **Wind** and **Most Swing** shape the movement.

Each joint row also has **Reset this bone** and **Delete this bone**. **Reset Pose** replaces **Start With 2 Bones** once bones exist and puts every joint back. **Softness** makes the bend smoother, **Reach** sets how far from a bone the picture follows it (a picture with bones on one limb then bends only that limb) and **Detail** sets how fine the bending grid is. Every turn, move and stretch can have keyframes: choose the joint, then tap the keyframe button.

### Light & Shadow

**Light & Shadow** (in Color & Light) puts a lamp in the picture. It works best on a layer without a background, for example after **Remove Background** (see [AI tools](@ai-tools)).

1. Add the effect, then drag on the preview to move the lamp. The shadow falls away from the lamp and gets longer when the lamp is low. With keyframes on **Light** the lamp moves by itself.
2. Set **Shadow** to **Floor**, **Wall** or **None**. With **Behind Subject** on, the lamp shines from behind: the shadow comes forward and the edges light up.
3. To make the lamp flicker, set **Flicker** to **Fire**, **Bulb** or **Neon**.

The floor is at the lowest point of the layer. If the person jumps, open **Advanced**, set **Floor** to **By Hand** and move **Floor Position** to where the floor is. 100% is the lower edge of the layer.

### New effects

Flag Wave, Fisheye and 2D Bones are in Distortion/Warp. Newsprint is in Drawing & Edge. Metaballs and Audio Spectrum are in Procedural. Directional Echo and Popcorn are in Repeat. Quick Shake and Audio React are in Move/Transform. Audio React and Audio Spectrum follow sound: see [Audio](@audio).

### Copy Background

**Copy Background** (in Other) turns a layer into an adjustment layer. It copies everything drawn below the layer, and the effects you add after it change that copy, so one set of effects changes all of the layers below at once. Put the layer above the ones you want to change. **Mask To Layer** keeps the change inside the layer's own shape, **Mix** brings the layer's own fill back and **Effects Reach Outside** lets later effects carry the copy past the layer's edges. It used to be called Adjustment Layer, and searching for "adjustment layer" still finds it. Projects that use it keep working.

### ASCII

**ASCII** (in Drawing & Edge) turns any layer into text art made of letters and symbols. **Size** is measured on the layer, so the characters move, turn and scale with it. Pick the **Characters** (or type your own), keep the picture's colors or use one color, and add **Edge Lines** for outlines. See [ASCII](@effect/ascii).

### Repeat: delay and random per copy

**Linear Repeat**, **Radial Repeat**, **Grid Repeat** and **Repeat Along Path** have five settings that make each copy different:

- **Delay per copy** (-60 to 60 seconds) plays each copy's animation that much later than the copy before it, so a movement ripples through the copies. A negative value plays them earlier. It only shows when the layer is animated, for example with keyframes or a Move/Transform effect.
- **Random Position**, **Random Rotation**, **Random Scale** and **Random Opacity** move, turn, scale and fade each copy by a random amount, up to the value you set. **Seed** picks another random pattern.

When any of these five is used, a repeat makes at most 256 copies.

### Parenting Helper and Scale Assist

**Scale Assist** is in Move/Transform and **Parenting Helper** is in Other. **Parenting Helper** changes how a child layer follows its parent: its scale and rotation can follow fully, stay **Locked** or follow by a **Weight** you set, and **Auto Rotate** turns the layer as it moves, like a rolling wheel. **Scale Assist** adds extra scale along X, Y, both, or X with Y the other way (a squash and stretch), and the layer's children follow the new size. See [Parenting Helper](@effect/parenthelper) and [Scale Assist](@effect/scaleassist).

## Tips

- If the preview gets slow with many effects, switch **Preview Quality** to Half or Quarter. The export is not affected.
