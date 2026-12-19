# Architecture map

Most application code lives in [index.html](https://github.com/Hada45/Open-Motion/blob/main/index.html). Search for the symbols below. Line numbers shift as the file changes.

| Area | Starting points |
| --- | --- |
| Inspector panels, tools, and interaction binding | `UIController`, `openInspector`, `drawerShell` |
| Transform and easing | `transformHTML`, `bindTransformStudio`, `drawEaseBezier`, `bindEaseBezierDrag` |
| Effects list and parameter controls | `effectStackHTML`, `bindEffectStack`, `drawEffectEaseEditor`, `OMSEffectsPanel239` |
| Interface localization and effect labels | `omsI18n`, `APP_UI_MESSAGES`, `localizeTree`, `fxName` |
| Timeline, ruler, and keyframes | `TimelineController`, `TimelineRulerPolicy`, `TimelineKeyframeVisualPolicy`, `AnimationEngine` |
| Undo and redo | `HistoryManager` |
| Rendering and export | `Renderer`, `openExportSheet` |
| AM XML and AM Link import | `XMLBridge`, `AMNativeSceneImporter`, `AMLinkPackageImporter` |
| PWA and offline app shell | [sw.js](https://github.com/Hada45/Open-Motion/blob/main/sw.js), [manifest.webmanifest](https://github.com/Hada45/Open-Motion/blob/main/manifest.webmanifest), [icons](https://github.com/Hada45/Open-Motion/tree/main/icons/) |

Check for later wrappers and scoped CSS when tracing a panel. The public HTML contains successive updates to methods such as `effectStackHTML` and `bindEffectStack`. Find which implementation is active in the browser before making changes.

Trace the affected model and coordinate conversions before changing keyframe gestures. For renderer changes, check how preview and export obtain their inputs and how imported or older project data reaches those paths.

## Interface localization

Register feature messages with `omsI18n.addMessages`. Use `data-i18n` for text-only elements and `data-i18n-aria-label`, `data-i18n-title`, or `data-i18n-placeholder` for accessible controls. For rendered templates, use `omsI18n.text` with a domain and message key. A compatibility pass still handles legacy editor markup.

Keep localized display strings out of project data, effect specifications, and preset filters. The effect browser maps catalog categories to internal category IDs and translates names by effect ID. `STORED_CUSTOM_PRESET_CATEGORY` preserves compatibility with existing preset files.
