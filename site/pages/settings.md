---
title: Settings
group: Interface
order: 8
summary: Every setting on the settings pages, with its default.
---
Tap the menu button at the top left of the home screen to open the Settings drawer. At the top is a card with the version and the update buttons. Below it are **Advanced settings**, **Select your theme** and a few more rows. **Advanced settings** (also the gear at the top right of the home screen) opens the settings page with all the groups.

![The Settings drawer: the card with the version and the update buttons (1), Advanced settings (2), Select your theme (3) and the rows below them (4).](img/settings-drawer.webp)

## Version and updates

The card at the top shows the version you have and three buttons.

- **Check for Update** checks once, now, whether there is a newer version. If there is, the dialog shows its version and download size. **Changelog** opens its release notes, and **Download update** downloads the matching app file (Latest or Compatible version, and the Intel or AMD file on Chromebooks with those chips) inside the app, with a progress bar and **Cancel**. Before anything is downloaded, the app asks you to turn on **Allow from this source** for AbsentMotion if Android does not allow it yet. The app checks the file against the checksum and signing key of the release, then Android installs it; on Android 12 and newer it does so without a confirmation dialog when the system allows it, and a notification opens the app afterwards (older Android asks you to confirm). On Windows, Mac and Linux, **Install and restart** saves your project, closes the app, installs the update and opens it again. If the matching file cannot be found, **Download** opens the release page. On a Samsung phone, Auto Blocker can stop the install: see [Troubleshooting](@troubleshooting#an-update-does-not-install-on-a-samsung-phone).
- **What's new** opens the notes of the version you have: the new features and every fix, in groups. See [What's new](@home#what-s-new).
- **Auto-check: On** or **Auto-check: Off** shows whether the app looks for a new version each time it opens. Tap it to switch. The app asks you once whether it may do this. If it is on, the app makes one request to GitHub for the latest version number when it opens. It sends nothing else and never downloads or installs anything by itself.

On a computer, Settings is a window with its pages listed on the left. There the **Updates** page has the switch **Check for a new version each time the app opens**, **Check for Update** and the version, and the notes of the version open from the **About** page. The **Help** menu at the top left also has **Check for Update** and **About**.

## Customization

- **Theme.** **System default** (the default on a new install: Light or Dark, following the dark mode of your phone or computer), **Light** (a dark editor and a warm light home screen), **Dark** (dark everywhere, Home included), **Daylight** (light everywhere), **Light Green** (a deep navy editor with mint green highlights and a light grey home screen) or **Custom**. The first start shows **Select your theme**, and so does the first start after updating to 5.1 if you never picked a theme. **Import theme file...** loads a theme from a small file, and **Create theme...** opens a page where you make your own theme color by color (see [Themes](@themes)). Under it, **Theme color** sets the accent color of buttons, switches and other highlights: **Default** (the theme's own color), **Blue**, **Green**, **Purple**, **Pink** or **Custom...**, which opens a color picker. **App font** sets the font of the app's menus and labels, not the text in your projects: **Default** or one of the fonts that come with the app or that you imported.
- **Background picture.** Choose a picture for the background of the home screen, and of the main pages on a computer. **Remove** takes it away. **Opacity** (default 30 %) sets how strong it is. When a picture is chosen, **Also behind the timeline** (off by default) also draws it behind the timeline of the editor on computers and on tablets that use the computer layout.
- **Allow landscape.** Phones, off by default. Lets the app turn to landscape: see [The editor](@editor#landscape-on-a-phone).
- **Computer layout with a keyboard or mouse.** On by default on phones and tablets. When a keyboard or a mouse is connected, the app switches to the computer layout. Turn it off to keep the touch layout.
- **Always use the computer layout.** Tablets and iPads only, off by default. Uses the computer layout without a keyboard or a mouse.

### Custom themes

You can make your own theme in the app with **Create theme...**, or load a theme file someone shared with **Import theme file...**. Every theme you save or import is kept. **Select your theme > More** shows all of them and deletes the ones you no longer want. [Themes](@themes) explains both, with every color name and where it shows.

## Editor

- **New Layer Length.** How long new layers last: 1 to 10, 15, 20, 25, 30, 45 or 60 seconds. The default is 2.
- **Vibration.** Small vibrations on the timeline for snaps, long presses and reordering. On by default.
- **Playhead sticks to bookmarks.** Phones and tablets, off by default. Turn it on and the playhead stops on each bookmark it passes while you drag the timeline.
- **Drag past the screen edge.** Computers (Mac and Windows), off by default. While you drag a value, such as an effect slider or the Move pad, the pointer comes back on the other side of the screen when it reaches an edge, so the value keeps changing.
- **Transition button in preview.** Off by default. The round button that adds a transition normally sits at the bottom right of the timeline area. Turn this on to have it at the bottom left of the preview instead. See [Transitions and animations](@animations).
- **Emoji Style.** **SYSTEM** (your phone's emoji, the default) or **ANDROID** (the emoji font that comes with the app, the same on every phone). **CUSTOM** uses an emoji font file of your own.
- **Show clip length in frames.** Off by default. While you trim a clip, the Duration also shows the number of frames in brackets.
- **Names on audio clips.** On by default. Turn it off to hide the name on audio clips in the timeline, so the whole waveform can be seen.
- **Classic bottom bar.** iPhone and iPad, off by default. Shows the bar at the bottom of the home screen across the full width instead of floating.

![The Editor group: New Layer Length (1), Vibration (2), the switch for the transition button (3) and Emoji Style (4).](img/settings-editor.webp)

## Playback and preview

- **Preview Quality.** **FULL**, **HALF** or **QUARTER** (default Full): how sharp the editor preview is. Lower is faster on a slow phone and does not change exports. The same switch is in the preview strip of the editor.
- **Pre-render the preview while idle.** On by default. When you pause for a moment, the app renders the frames around the playhead in the background until the memory set aside for it is full. A thin green line at the bottom of the time ruler marks the frames that are ready, and they play smoothly. A change throws away only the frames it affects. Turn it off to save battery or memory.
- **Make proxies of large videos.** On by default. For videos bigger than 1920 x 1080, or with few keyframes, the app makes a small, light copy (a proxy) in the background and uses it for the preview, scrubbing and timeline thumbnails. **Create proxy** and **Remove proxy** in a video clip's menu make or delete one for any video, and **Create proxies for all videos** is in the editor's copy and paste menu. A small badge marks clips with a ready proxy, and a thin bar shows one being made. Exports always use the original file. Proxies are kept in a cache of up to 2 GB. **Proxy size** (**360P**, **540P** or **720P**, default 540p) sets the height of new proxies. With **Proxy storage limit** you can change the 2 GB of the cache to 1, 5, 10 or 20 GB.
- **Delete proxies** deletes them. The row shows the space they use.
- **Let AI apps edit projects (MCP).** Computers only, off by default. Lets an AI app that supports MCP open and change your projects. See [AI apps (MCP)](@ai-apps).

## Projects and media

- **Show the import card in the project list.** On by default. Shows the row **Import project (XML, .absproj)** at the top of the project list.
- **Keep a copy of imported media in the project.** On by default. The photo, video or audio you add is copied inside the project, so it keeps working if the original is moved or deleted. Turn it off to save storage if you never move your files.
- **Bundles folder.** Where project bundles (`.absproj`) are saved. Tap it to pick a folder once; after that every bundle goes straight there. **Use the default bundles folder** goes back to Documents/AbsentMotion. You can also change it from **Save in** on the Project Bundle page in Export. If the folder can no longer be reached, a note under it says so; tap it to pick a folder again.
- **Videos and GIFs folder** and **Sounds folder.** Where exported videos and GIFs, and exported sounds (MP3, M4A, WAV, FLAC, OGG), are saved, for example a folder your music or video player reads. Tap one to pick a folder; **Use the default folder** goes back to Movies/AbsentMotion or Music/AbsentMotion. If the folder can no longer be reached, a note under it says so and exports go to the default folder until you pick it again.
- **Mute videos when added.** Off by default. A video you add starts with its volume at 0. See [Photos, video and speed](@media#mute-videos-when-added).

## AI

- **Cut-out quality.** **Standard** or **AI background removal 2.0**: the kind of cut-out you get when you remove the background of a photo. See [AI tools](@ai-tools).
- **Remove caption model.** Only shown after the speech model for captions has been downloaded. It shows the size of the file and deletes it; the app downloads it again if you use captions later.
- **Delete AI ... model.** One row for each downloaded AI Enhance or AI Smooth model, with its size. Tapping it deletes the model; the app downloads it again the next time it is needed.
- **Delete Video downloader add-on.** Only shown after the add-on has been downloaded. It shows the space the add-on uses and removes it; the Video Downloader asks for it again the next time you use it. See [The home screen](@home).

## Backup

- **Back up all projects**, **Restore from backup** and **Weekly automatic backup (projects only)** (off by default). See [Projects, backup and import](@projects).

## Tools

**Tools** opens **Customize tools**: tick the tools to show and drag them into order, separately for the **Tools page** and **In a project**. **Reset** brings back every tool in the usual order.

## Language

The **Language** row shows the current language and opens the list of the 31 languages: English, English (UK), Indonesian, Hindi, Portuguese (Brazil), Portuguese (Portugal), Spanish (Latin America), Spanish (Spain), Filipino, Vietnamese, Thai, Malay, Arabic, Persian, Urdu, Turkish, Russian, Bengali, Japanese, Korean, Chinese (Traditional), Chinese (Simplified), French, German, Italian, Polish, Dutch, Ukrainian, Tamil, Romanian and Telugu. Picking one applies it at once. On Windows, Mac and Linux the new language is used after you restart the app.

## Advanced

- **Graphics.** **AUTOMATIC** or **OPENGL** (default Automatic): how the app draws the preview and the export. Automatic uses Vulkan and switches to OpenGL when Vulkan cannot start. If the app closes by itself while the graphics are starting, the next start uses the other one. Choose OpenGL if the preview or exports look wrong on this phone. The line under the switch says which one is in use. With OpenGL some AI tools are left out; see [Requirements and versions](@requirements).
- **Playback Resampling.** **LOW**, **HIGH** or **ULTRA** (default Ultra): the quality of the sound resampling, when the editor plays and when the sound is mixed for an export.
- **Use the graphics chip for AI.** On by default only for newer graphics chips known to be safe for AI Smooth and AI Enhance; on other phones these run on the processor. Turning it on for another chip asks first, because it can freeze some phones. See [AI tools](@ai-tools).

## About, Help and other rows

- **Help** opens this guide inside the app, without a connection.
- **Tutorials** lists three short tours, each in a practice project, so your own projects stay untouched: the **Beginner tutorial** (about 5 minutes: you make a short animation), the **Keyframes tutorial** (make a picture move with keyframes) and the **Shakes tutorial** (add a shake to a picture). If you leave a tour half way, **Continue the tutorial** appears at the top of the list. The home screen also offers the beginner tour until you choose **Don't ask again**.
- **About** shows the version, a button that opens the notes of this version, the license (Apache License 2.0), a note that AbsentMotion is an independent project, **Open source licenses** (the full license text of every library the app uses) and two links that open in your web browser: **Project home page** (the GitHub repository) and **Website and guide** (the AbsentMotion website with this guide).
- **Report issue** and **Suggest a feature**, the two buttons under **About**, open the bug report form and the form for ideas in your web browser. **Join Discord** under them opens the invitation to the AbsentMotion Discord server.
- **Crash logs** lists the crashes the app recorded. Tap one to read it and use **Copy** to copy it, for example to send with a bug report. See [Troubleshooting](@troubleshooting).
