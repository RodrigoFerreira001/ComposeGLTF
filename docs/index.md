# ComposeGLTF

An interactive 3D viewer for Compose Multiplatform. It loads **glTF** and **GLB** models and renders them with
[Google Filament](https://github.com/google/filament) on Android, iOS, Desktop and Web.

[Get started](getting_started.md){ .md-button .md-button--primary }
[Live demo](https://rodrigoferreira001.github.io/ComposeGLTF/demo/){ .md-button }

![The sample on Web, Desktop, Android and iOS](assets/showcase/home.png)

People can tap a part of the model, find out which it is, paint it, hide it, see through the others, or have a composable
follow it. That suits product configurators, inspections, and BIM and CAD viewers.

- **The same everywhere.** Camera, gestures, picking and painting are common code, over one engine.
- **Parts, not triangles.** Nodes keep the exact names they have in the file, so they match the data you already have.
- **Real Compose.** Clipping, overlays, scrolling parents and layout changes work as with any other composable.
- **Quiet.** Nothing is drawn while nothing changes.

## In short

```kotlin title="build.gradle.kts"
implementation("dev.catbit:compose-gltf:{{ version }}")
```

```kotlin
@Composable
fun Viewer(model: ByteArray) {
    val scene = rememberSceneState()
    LaunchedEffect(model) { scene.load(model) }
    SceneView(scene, Modifier.fillMaxSize())
}
```

## Where to go

| To | Read |
|---|---|
| Display a first model | [Getting started](getting_started.md) |
| Respond to taps and color parts | [Paint and selection](guides/paint_and_selection.md) |
| Hide parts, or see inside | [Visibility and cuts](guides/visibility.md) |
| Copy something that works | [Recipes](recipes.md) |
| Know what each system requires | [Platforms](platforms.md) |
| Find out why something looks wrong | [Troubleshooting](troubleshooting.md) |
| Look up a function | [API reference](https://rodrigoferreira001.github.io/ComposeGLTF/api/) |
