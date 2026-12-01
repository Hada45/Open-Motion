# Project status

Last reviewed on 2026-12-01. See the [changelog](../CHANGELOG.md) for release history and [open issues](https://github.com/Hada45/Open-Motion/issues) for live status.

| Area | Verified state | Next check |
| --- | --- | --- |
| Transform, Effects, and Bézier easing | The [2026-12-01 build](https://github.com/Hada45/Open-Motion/commit/0ef2d2a42a8fd4fde8890823d967f2893a25b9ca) shipped via [GitHub Pages](https://hada45.github.io/Open-Motion/). Chrome mouse and simulated touch checks passed. [Issue #35](https://github.com/Hada45/Open-Motion/issues/35) was closed as completed after deployment verification. | Re-check affected controls when changing the inspector or easing graph. Physical mobile testing remains unrecorded for this release. |
| Community editor changes | [PR #37](https://github.com/Hada45/Open-Motion/pull/37) is included. The 2026-12-01 build passed layer rename, Undo, project dimensions, and export-menu capability checks in Chrome. | Retest these paths when changing the layer header, project setup, or export menu. |
| Alight Motion effect integration | Visual parity across all 315 audited effects remains unverified. | Use representative projects to compare preview and decoded export frames. Record evidence per effect before marking parity complete. |
| AM resolver documentation | [Issue #39](https://github.com/Hada45/Open-Motion/issues/39) was open at the time of this review. | Check the issue for the current scope and maintainer response. |

When updating this file, add a date and a link to the relevant commit, issue, or public evidence. Keep detailed release history in the changelog.
