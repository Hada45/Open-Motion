---
title: Projects, backup and import
group: Export and projects
order: 2
summary: How projects are saved, versions and crash recovery, backups, missing media, importing project files and where files live.
---
## Saving

There is no Save button. After every change the editor writes the project to the phone a moment later, in a way that cannot leave a half-written file. While you are in the middle of a drag, a draft is written too. If saving fails because the phone is full, the app says "Could not save the project. Free some storage space." and tries again.

## Version history

The app keeps earlier versions of every project. A version is stored when you open the project, when you close it, and after a save if the newest version is at least two minutes old. It also stores one before a restore and before you answer a crash-recovery question. The app keeps the 20 newest versions and the latest one of each of the last seven days, and deletes older ones.

Open it from the project card's menu (**Version history**) or in the editor's project settings (**Earlier versions**). Each row has a thumbnail, the time ("Today at 14:05", "Yesterday at 09:30") and **Restore**. Restoring asks first: "The project goes back to how it was ... The current state is kept in Version history, so nothing is lost."

![Version history: each version has a thumbnail, a time and a size (1), and a Restore button (2).](img/projects-versions.webp)

## Crash recovery

If the app stops unexpectedly while a project is open, the next start shows **AbsentMotion closed unexpectedly** with the reason in one sentence, such as "It ran out of memory while exporting." If there were unsaved edits it asks "Restore your last edits to ...?" with **Restore** and **Discard**. A discarded draft stays in the project's version history.

Each crash is also written to **Crash logs** in [Settings](@settings): time, one-sentence reason, app and Android version, phone model, what you were doing, and the technical detail. The last 20 are kept. Nothing is ever sent anywhere; you can copy one to send it yourself.

## A damaged project

If a project file cannot be read, its card says **Damaged — restore a version**. Tap it to restore an earlier version, or delete it.

## Media files

Photos, videos and audio you add are, by default, **copied into the project**, so the project does not depend on your gallery. Turn this off with **Keep a copy of imported media in the project** in Settings if you want to save storage.

- **Collect media into project** (project card menu) copies every file the project still reads from outside its own folder into the project. It first tries to find files that went missing.
- **Missing media.** When a file is not on the phone any more, the app looks for it in your photo, video and audio library by its exact name and size when the project opens, and uses it if exactly one file matches. To fix it by hand, select the layer, open **Media Info** in the layer menu and choose **Swap media file**. If you export with missing files, the app warns you and leaves those layers out. When more than one picture file is missing, the **Media Missing** list also has **Use one picture for all missing pictures**: pick one picture and it replaces every missing picture at once. Each missing file has its own **Replace** button, and **Don't show again** stops the list from opening.

## Backup and restore

In [Settings](@settings), group **Backup**:

- **Back up all projects** makes one file, `AbsentMotion-backup-` followed by the date and time, ending in `.absbackup`, in Documents/AbsentMotion. It contains all projects with their version history, templates with their media, presets, your color palettes, imported fonts, AI results and all kept media. It needs free space about the size of the content plus 50 MB. The file stays on the phone even if you uninstall AbsentMotion; copy it to a computer or a cloud service to keep it safe.
- **Weekly automatic backup (projects only)** is off by default. When on, a few seconds after the app opens, if seven days passed since the last backup, it writes `AbsentMotion-weekly-...absbackup` with the projects only (no media) and deletes the previous weekly file. Manual backups are never deleted by the app.
- **Restore from backup** asks you to pick a backup file. A project that is already here and the same is left alone; a project with the same name but different content is restored as a separate copy. Nothing that exists is overwritten. The restore can be stopped and run again later.

![The Backup group: Back up all projects (1), Restore from backup (2) and Weekly automatic backup (projects only) (3).](img/projects-backup.webp)

## Importing project files

The **Import project (XML, .absproj)** row at the top of your projects opens a file picker, and you can pick several files at once. On a computer, tablet or DeX you can also drag files onto the project list (or onto Assets to import assets). A short message at the bottom says what was imported, for example "3 of 4 imported", and names each file that failed and why. You can hide the row with **Show the import card in the project list** in Settings. You can also open a project file from another app (for example a file manager) with Share or Open with.

| File | What you get |
|---|---|
| `.absproj` made by AbsentMotion | A normal project with its media |
| A project package from another editor (`.amproj`) | Each scene becomes a **template**, and any assets stay assets |
| A plain scene XML file | A normal project. Gallery media is found when the file was made on the same phone. Other media links are not followed for safety, so that media shows as missing unless it can be found in the gallery. |
| An Adobe Animate file (`.fla`) | A normal project: see [Adobe Animate files](#adobe-animate-files) |
| A Photoshop file (`.psd`, `.psb`) | A normal project: see [Photoshop files](#photoshop-files) |
| A Lottie animation (`.json`, `.lottie`) | A normal project: see [Lottie animations](#lottie-animations) |
| A timeline from a video editor (`.fcpxml`, `.edl`, `.otio`) | A normal project: see [Timelines from other video editors](#timelines-from-other-video-editors) |

Effects that AbsentMotion has are converted. Effects it does not have stay in the file but are not drawn. A **Community bundle** shows its thumbnail, title, creator, description and tags when it is imported. After an import, a report lists only what did not come over: effects it cannot run, settings that could not be carried over, media not found and fonts not installed. When everything came over, no report is shown. Backup files (`.absbackup`) are restored from Settings, not imported here.

There are limits to protect the phone. For example, a package can have at most 2000 files and 1000 projects, be at most 2 GB unpacked, and a scene needs a size of at most 16384 pixels and a frame rate from 1 to 240. The app says which rule a file broke.

### Projects from another editor

In scene XML files and `.amproj` packages from another editor, photos with wide colors (Display P3) look as they do in that editor.

Each version of AbsentMotion converts these projects a little better, and a project keeps the conversion of the version that imported it. The first time you open a project that an older version imported, a message suggests importing it again for the latest look. Import the file from the other editor again to get the current conversion.

### Adobe Animate files

AbsentMotion imports `.fla` files saved by Adobe Animate or Flash CS5 and later. Open one like any other project file: with **Import project (XML, .absproj)**, Share or Open with. On a computer, use **File**, **Import Project…** or drop the file on the window; there an `.xfl` file works too, as long as the rest of its folder is next to it. On the phone, pack an XFL folder into a ZIP file and import that.

The file becomes one project with the stage size, frame rate and background color of the Animate file, and its scenes play one after another.

- **Comes over:** shapes with solid, two-color gradient and picture fills, and their lines; symbols, each as a group with its own timeline; pictures; classic tweens as keyframes, with their eases; alpha, tint and brightness; mask layers; and MP3 sounds on the main timeline.
- **Left out:** text fields, ActionScript, filters, blend modes, other color effects, motion guide paths, camera layers, components and compiled clips, videos, bone (IK) poses and library symbols that are not on the stage. A shape tween shows its start shape and a motion tween its first keyframe. Gradients with more than two colors keep two, dashed and other special lines are drawn solid, and eases that cannot be read become straight motion.

Each symbol or picture that moves becomes one layer with keyframes, also when several of them share one Animate layer. A graphic symbol keeps every frame of its own timeline, so rigs with mouths, eyes or hands keep working: the frame Animate shows (single frame, play once, loop or one of the reverse modes) is keyed on the **Frame** of its group, which you can change later (see [Layer tools](@layer-tools#frame)). A movie clip loops its own timeline, and a button shows its first frame.

After the import, the report lists both, with a count for each: **Imported from the Animate file** and **Not imported (shown without it)**.

Older `.fla` files from Flash CS4 and before use another format. The app then says: "This .fla file was saved by Flash CS4 or older. Only .fla files from Flash CS5 and later can be imported."

### Photoshop files

Each Photoshop layer becomes a picture layer in the same place and size, and each group becomes a group. A pass-through group whose layers use blend modes is opened up instead, so its layers keep blending with the picture below. Layer masks, group masks and clipping layers are applied to the pictures. A blend mode that AbsentMotion does not have is set to Normal. Only 8-bit and 16-bit files in RGB, grayscale or CMYK are read. Empty layers are skipped, and a layer that is too big is skipped too. If a file cannot be read, the app says why. The report lists what was skipped or changed.

In the editor, **Add**, **Media** accepts the same files and adds the Photoshop file as one group in the open project, at the playhead.

### Lottie animations

A Lottie animation (`.json` or `.lottie`) becomes a project with layers for its shapes, pictures, text and precompositions. Markers come over. An expression keeps its value at the first frame. Effects, masks, track mattes and some shape features (trim paths, repeaters, rounded corners, merge, gradients with more than two colors) are skipped. A file over 64 MB is refused. The report lists what was skipped.

In the editor, **Add**, **Media** adds a Lottie file as one group in the open project, at the playhead.

### Timelines from other video editors

Final Cut Pro (`.fcpxml`), edit decision lists (`.edl`) and OpenTimelineIO (`.otio`) files become a project with one layer for each clip: video and picture clips, audio clips and titles. Cross dissolves, speed changes and markers come over too. The clips point to the media files by their paths. A file that is not found on the device shows as missing: see [Media files](#media-files). Effects, color grades, plugins, compound and multicam clips, generators, speed ramps and transitions other than dissolves are not imported, and a timeline can have at most 5,000 clips. DaVinci Resolve project files (`.drp`, `.drt`) cannot be opened. In Resolve, use **File**, **Export**, **Timeline**, pick FCPXML and import that file.

## Editing between devices

On Android and on computers you can edit a project from the other device. Both devices need to be on the same Wi-Fi.

1. On the computer, open the project and choose **File**, **Edit from phone**, above Quit. A window shows a QR code and a code to type.
2. On the phone, open **Import link or QR code** on Home and choose **Edit computer project**. Tap **Scan a code** and scan the QR code, or tap **Type a code** and type the code. A computer that you paired before is listed with **Connect**.
3. The phone shows the project. Only one device edits at a time. The other shows a banner such as "name is editing", with **Take control** (on the computer) or **Take back control** (on the phone) and **Leave**. The device that edits has **Hand over** and **Leave**.

If the connection drops, the phone says it is reconnecting and tries again. **Turn off** in the computer's window switches the feature off.

In [Settings](@settings), **Editing between devices** lists the paired devices with **Remove**. On a computer it also has **Remember a pairing for**: 1 hour, 24 hours, 7 days or until you remove it.

## File formats and where things are

- A project is one XML text file. Media sit beside it in the project's private folder.
- An `.absproj` is a ZIP: `project.xml`, a `manifest.json` and the media files under `media/`. 3D models keep their files in a folder. A Community bundle also has its details in `manifest.json` and its thumbnail in `community/`.
- An `.absbackup` is a ZIP with every project, preset, template, font and media file.
- **Private app storage** (removed when you uninstall): projects and their thumbnails, version history, kept media, templates, presets, color palettes, crash drafts, crash logs, imported fonts, the caption model, video proxies and AI results.
- **Shared storage** (stays when you uninstall): Movies/AbsentMotion (videos), Pictures/AbsentMotion (GIFs, still frames, image sequences and palette pictures), Music/AbsentMotion (audio exports), Documents/AbsentMotion (`.absproj`, XML, backups and palette files) and DCIM/AbsentMotion (photos and videos from the in-app camera).

AbsentMotion does not use the broad "all files" permission: it saves through Android's media storage.
