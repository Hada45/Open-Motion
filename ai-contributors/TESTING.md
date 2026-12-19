# Testing

Open [index.html](https://github.com/Hada45/Open-Motion/blob/main/index.html) in Chrome for a local editor smoke test. For PWA and caching checks, serve the repository over localhost. With Python 3 installed, run this from the repository root and open `http://127.0.0.1:8000/`.

```sh
python -m http.server 8000 --bind 127.0.0.1
```

Use an isolated browser profile when testing a service worker update. Check that online navigation receives the new shell and that offline navigation can load the cached shell after the first successful visit.

| Change | Checks to choose from |
| --- | --- |
| Panel or gesture | Test mouse, keyboard where supported, and simulated touch at narrow widths. Check scrolling, focus, and access to existing controls. |
| Timeline, keyframes, or easing | Check seeking and keyframe edits at composition boundaries. Test undo and redo, overshoot, point dragging, numeric input, and saved values where relevant. |
| AM Link/XML or project data | Import a representative fixture, check keyframes and grouping, and verify the supported save and reopen path. For an import fix, include an older or previously affected fixture when available. |
| Pixel effects, rendering, or media | Check representative preview frames and decoded export frames. Include relevant WebGL versions and media ownership or timing cases when those paths change. |
| Public delivery | Confirm the deployed revision and inspect the served build. Test PWA updates when changing the public shell. |

Record the commit, fixture, browser version, viewport, input method, expected result, and observed result. Distinguish desktop Chrome, simulated mobile, and physical-device testing. When reporting effect progress, record shader compilation, pixel or export verification, and comparison with Alight Motion separately.

Run `git diff --check` before handing off. List only checks you performed, and call out skipped checks that matter to the change.
