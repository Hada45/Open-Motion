---
title: AI apps (MCP)
group: Export and projects
order: 3
summary: Let an AI app on your computer edit your projects through MCP. Windows, Mac and Linux only.
---
AbsentMotion on Windows, Mac and Linux can be used by an AI app that supports MCP, for example to add text, set keyframes and effects, look at a frame and export a video. It is off by default and is not in the phone and tablet apps.

## Turn it on

1. Open **Settings**, then the **Playback** page. At the bottom, turn on **Let AI apps edit projects (MCP)**.
2. Tap **Copy setup** and paste it into the MCP settings of your AI app. It is a small piece of text that names the AbsentMotion program and the argument `--mcp`.

The AI app starts AbsentMotion by itself, without a window, and talks to it only through that program. Nothing listens on the network and nothing is sent anywhere. Turn the switch off to stop it: the AI app can still connect, but every request answers where to turn it back on.

## What it can do

- List projects, read a project and its layers, and read everything about one layer.
- Make a project, add text, shapes, pictures, videos, sounds and null layers, and change, copy, split and delete layers.
- Set keyframes with easing, add effects and change their settings, add markers.
- Draw one frame with the real engine and look at it.
- Undo, up to 50 steps for each project while the connection lasts.
- Export a video into your normal export folder.

Pictures, videos and sounds are named by their full path on your computer and are copied into the project, like adding them in the editor.

## Good to know

- A project that is open in the AbsentMotion window cannot be changed by the AI app. Close it first. The AI app can still read it.
- Changes are saved in the project right away, and the project list and its picture update.
