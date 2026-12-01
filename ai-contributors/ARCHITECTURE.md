# Architecture map

Most application code lives in [index.html](../index.html). Search for the symbols below. Line numbers shift as the file changes.

| Area | Starting points |
| --- | --- |
| Inspector panels, tools, and interaction binding | `UIController`, `openInspector`, `drawerShell` |
| Transform and easing | `transformHTML`, `bindTransformStudio`, `drawEaseBezier`, `bindEaseBezierDrag` |
| Effects list and parameter controls | `effectStackHTML`, `bindEffectStack`, `drawEffectEaseEditor`, `OMSEffectsPanel239` |
| Timeline, ruler, and keyframes | `TimelineController`, `TimelineRulerPolicy`, `TimelineKeyframeVisualPolicy`, `AnimationEngine` |
| Undo and redo | `HistoryManager` |
| Rendering and export | `Renderer`, `openExportSheet` |
| AM XML and AM Link import | `XMLBridge`, `AMNativeSceneImporter`, `AMLinkPackageImporter` |
| PWA and offline app shell | [sw.js](../sw.js), [manifest.webmanifest](../manifest.webmanifest), [icons](../icons/) |

Check for later wrappers and scoped CSS when tracing a panel. The public HTML contains successive updates to methods such as `effectStackHTML` and `bindEffectStack`. Find which implementation is active in the browser before making changes.

Trace the affected model and coordinate conversions before changing keyframe gestures. For renderer changes, check how preview and export obtain their inputs and how imported or older project data reaches those paths.
