# Nekowarp Blocks (JVM)

The block library: what a block *is* and how it is laid out and painted.

- `BlockSpec.kt` — the palette catalog: 97 block specs, categories and their colours,
  per-variable / per-list specs, menus (`Palette`).
- `ScriptDoc.kt` — the block tree is `project.json` itself: `ScriptDoc` / `BlockStore` /
  `BlockFactory` edit the sb3 block maps (detach, place, delete, attach into inputs) and
  `History` snapshots the tree for undo; no second model.
- `BlockGeometry.kt` — scratch-blocks' vertical renderer metrics and SVG paths (`BlockGeometry`,
  `Blocks`, `Geom`).
- `BlockLayout.kt` — measuring + placing (`BlockLayout`, `LaidBlock`, `Snap`), hit testing and
  snap candidates.
- `BlockPainter.kt` — Skia painting of laid-out blocks.
- `ScratchExtension.kt` — dynamic extension DSL (`ScratchExtension`, `Extensions`),
  extension menus and `PaletteLayout` insertions.

The editing session (`EditorState`) and the views live in `../Nekowarp-gui-java`.
Extension API details live in `../Nekowarp-vm-java/docs/DESIGN-extensions-java.md`.

## Build

Needs a local JDK 25. `io.nekowarp:vm` (only `Json` is used) is resolved from the sibling
`../Nekowarp-vm-java` checkout as a Gradle composite build (`includeBuild`).

```powershell
.\gradlew.bat build
```
