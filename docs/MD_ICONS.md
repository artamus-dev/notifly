# Icons

Icons are [Material Symbols](https://fonts.google.com/icons) (Outlined), generated as vector drawables. Usage rules: [Material 3 icons](https://m3.material.io/styles/icons).

## Add an icon

1. Add the symbol name to `NAMES` in `tools/download_symbols.py`. Add it to `FILLED_NAMES` too if it needs a filled variant.
2. Run `python tools/download_symbols.py`. It writes `shared/src/commonMain/composeResources/drawable/symbol_<name>.xml`, and `symbol_<name>_filled.xml` for filled variants.
3. Use it with `Icon(painterResource(Res.drawable.symbol_name), contentDescription = "Action")`, importing `org.jetbrains.compose.resources.painterResource` and `notifly.shared.generated.resources.*`.

Never hand-draw an icon, add the legacy Material Icons dependency or use `Icons.Default`.

## Navigation icon states

Bottom navigation and the navigation rail use the outlined symbol for inactive destinations and the filled variant for the active one. Check that the two generated paths differ: some symbols ignore the Fill axis. Stats uses `insert_chart` / `insert_chart_filled` because `bar_chart` has identical paths in both variants.

## Mask fill must be a literal color

The generator emits `android:fillColor="#FF000000"`. Keep it literal. Compose Multiplatform's `painterResource` uses its own [vector parser](https://github.com/JetBrains/compose-multiplatform/blob/master/components/resources/library/src/commonMain/kotlin/org/jetbrains/compose/resources/vector/XmlVectorParser.kt), which cannot resolve `@android:color/black` or a theme attribute and throws `IllegalArgumentException: Invalid color value` on the main thread when the icon renders. A build does not catch this, because packaging never runs that parser.

The opaque fill is only the mask: `Icon` takes its visible tint from `MaterialTheme`. The exception to the color rule is recorded in `docs/agents/project.md`.

`ExpressiveControlsTest.everyMaterialSymbolLoadsInCompose` loads every generated `symbol_` drawable through `painterResource`. Run it after regenerating, on a [claimed device](agents/workflow.md#device-verification-and-evidence):

```sh
python tools/run_android_checks.py --serial SERIAL --class ph.notifly.ui.ExpressiveControlsTest#everyMaterialSymbolLoadsInCompose
```
