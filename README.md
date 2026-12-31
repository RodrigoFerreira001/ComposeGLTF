<h1 align="center">ComposeGLTF: 3D models in Compose Multiplatform</h1>

<p align="center"><b>Interactive 3D model viewer for glTF and GLB files, rendered by Google Filament</b></p>
<p align="center">One <code>SceneView</code> composable and one 3D engine, <a href="https://github.com/google/filament">Filament</a>, on Android, iOS, Desktop and Web.</p>

<p align="center">
  <a href="https://search.maven.org/search?q=g:dev.catbit+a:compose-gltf"><img src="https://img.shields.io/maven-central/v/dev.catbit/compose-gltf?label=Maven%20Central&color=2A6DB2" alt="Maven Central"></a>
  <img alt="Kotlin" src="https://img.shields.io/badge/Kotlin-2.5-7F52FF?logo=kotlin&logoColor=white">
  <img alt="Compose Multiplatform" src="https://img.shields.io/badge/Compose%20Multiplatform-1.13-4285F4?logo=jetpackcompose&logoColor=white">
  <img alt="Platforms" src="https://img.shields.io/badge/platforms-Android%20|%20iOS%20|%20Desktop%20|%20Wasm%20|%20JS-7F52FF">
  <img alt="Filament" src="https://img.shields.io/badge/Filament-1.82-F28C28">
  <a href="https://github.com/RodrigoFerreira001/ComposeGLTF/actions/workflows/natives.yml"><img alt="Native libraries" src="https://github.com/RodrigoFerreira001/ComposeGLTF/actions/workflows/natives.yml/badge.svg?branch=main"></a>
  <a href="LICENSE"><img alt="License" src="https://img.shields.io/badge/license-Apache%202.0-informational"></a>
</p>

<p align="center">
  <img src="docs/assets/showcase/home.png" alt="3D glTF models displayed by ComposeGLTF on Web, Desktop, Android and iOS" width="100%" />
</p>

---

ComposeGLTF is a 3D viewer for Compose Multiplatform. It loads **glTF** and **GLB** models, renders them with **Filament**, Google's physically based rendering engine, and lets people work with their **parts**: tap one, find out which it is, paint it, hide it, see through the others, or pin a composable to it. It suits product configurators, inspections, BIM and CAD viewers, and any app where the 3D model is something to interact with rather than a picture.

- **The same everywhere.** Camera, gestures, picking and painting are common code, over the same Filament engine on every platform.
- **Parts, not triangles.** Nodes keep the exact names they have in the file, so they match the data you already have.
- **Real Compose.** Clipping, overlays, scrolling parents and layout changes work as with any other composable.
- **Quiet.** Nothing is drawn while nothing changes, and nodes painted alike share materials.

<p align="center">
  <a href="https://rodrigoferreira001.github.io/ComposeGLTF/demo/"><b>Live demo</b></a> ·
  <a href="https://rodrigoferreira001.github.io/ComposeGLTF/"><b>Guides</b></a> ·
  <a href="https://rodrigoferreira001.github.io/ComposeGLTF/api/"><b>API reference</b></a>
</p>

## Contents

[Install](#install) · [Quick start](#quick-start) · [Gestures](#gestures) · [Features](#features) · [Nodes](#nodes) · [Loading models](#loading-gltf-and-glb-models) · [Platforms](#platforms) · [Sample](#sample) · [Building and testing](#building-and-testing) · [License](#license)

## Install

ComposeGLTF is published to Maven Central.

**`gradle/libs.versions.toml`**
```toml
[versions]
composeGltf = "0.1.1"

[libraries]
compose-gltf = { module = "dev.catbit:compose-gltf", version.ref = "composeGltf" }
```

**`build.gradle.kts`**
```kotlin
kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation(libs.compose.gltf)
        }
    }
}
```

Or with direct coordinates:

```kotlin
implementation("dev.catbit:compose-gltf:0.1.1")
```

Its targets are `android`, `iosArm64`, `iosSimulatorArm64`, `jvm`, `wasmJs` and `js`.

## Quick start

```kotlin
@Composable
fun Viewer(model: ByteArray) {
    val scene = rememberSceneState(
        SceneConfig(clickHighlight = ClickHighlight(Color.Cyan, enableToggle = true)),
    )
    LaunchedEffect(model) { scene.load(model) }

    SceneView(
        state = scene,
        modifier = Modifier.fillMaxSize(),
        onNodeClick = { node, position -> println("${node.name} at $position") },
        onModelLoadFailed = { error -> println(error.message) },
    ) {
        // Drawn on top, and may follow the model.
        scene.selectedNode?.let {
            Text(it.name, Modifier.anchorToNode(it.name, Alignment.BottomCenter))
        }
    }
}
```

`SceneState` owns the engine and the model, and `SceneView` only displays them: moving the viewer around the composition never reloads anything.

Painting takes the names of the nodes:

```kotlin
scene.paintNode("Door", Color.Red)

// Exactly these, clearing every other one. Suits state that comes from elsewhere.
LaunchedEffect(status) { scene.paintNodes(status.mapValues { (_, it) -> it.color }) }
```

## Gestures

| Gesture | Touch | Mouse and trackpad |
|---|---|---|
| Select | Tap | Click |
| Orbit | One finger | Drag |
| Zoom | Pinch | Scroll |
| Pan | Two fingers | Right button, or Shift and drag |
| Turn | Twist two fingers | |

Each can be turned off with `SceneGestures`, which leaves it to the parent.

## Features

<p align="center">
  <img src="docs/assets/showcase/features.png" alt="X-ray, section cut and textured models" width="100%" />
</p>

| To | Use |
|---|---|
| Paint parts | `paintNode`, `paintNodes`, `removePaint`, `resetAllPaintings` |
| Select them, by code or by tapping | `selectNode`, `selectNodes`, `isMultiSelection = true` |
| See the selection through what covers it | `ghostUnselected = true` |
| Hide, ghost or isolate parts | `setNodesVisibility`, `isolateNodes`, `resetVisibility` |
| Frame some parts, or look from a side | `focusOn`, `lookFrom(CameraView.Top)`, `resetCamera` |
| Cut the model | `clipPlane = ClipPlane.above(height)`, within `modelBounds` |
| Look at it as in a drawing | `projection = CameraProjection.Orthographic` |
| Take a picture | `captureImage()?.encodeToPng()` |
| Pin a composable to a part, or to where it was tapped | `Modifier.anchorToNode`, `Modifier.anchorToPosition` |
| Keep the camera for later | `getCurrentSceneConfig()` |

`SceneConfig` sets the background, camera, lights, bloom, anti-aliasing and fog.

Limits worth knowing:

- Animations in the file are not played.
- A cut is not capped, so it shows the inside of solids, and there is one at a time.
- Pinned content is displayed even when other parts are in front of its anchor.
- While there are ghosted nodes, taps go through everything transparent, not only through them.
- There is one directional light. `fillLight` is approximated by the ambient light.

## Nodes

`SceneNode.name` is the `node.name` of the file, untouched: not trimmed, not made unique.

- A name shared by several nodes addresses them all. `SceneNode.index` tells them apart.
- Selecting, hiding or framing a group applies to everything in it. Painting does not: paint the nodes inside.
- A node without a name gets a path, such as `Armature>[0]`, and `hasOwnName` is false.
- `isPart` is true for named leaves that have a parent, which is usually what a list of parts should contain.
- `extras` has the custom properties of the node, as JSON.

## Loading glTF and GLB models

`load` takes the bytes of a **GLB**, or of a glTF with its buffers embedded, from wherever you have them: `Res.readBytes`, the network or a file. The bytes are not retained.

- **Damaged files** are reported by `loadState` and `onModelLoadFailed`, never thrown. The structure is checked before Filament sees it, since it ends the whole process on some of them.
- **WebP textures** (`EXT_texture_webp`) are converted to PNG while loading, as Filament's binaries cannot read them. They have to be in the binary chunk of a GLB.
- **Large models on Android** have to fit in the Java heap while they are read, and `Res.readBytes` takes twice their size. Use `android:largeHeap="true"`, or read into an array of the exact size.
- **Activities that are recreated** lose the state, as with any `remember`. Keep `getCurrentSceneConfig()` to restore the camera.

## Platforms

| | Requires | How it gets to Compose |
|---|---|---|
| **Android** | API 24 | `AndroidEmbeddedExternalSurface` |
| **iOS** | iOS 15, arm64 devices and simulators | `UIKitView` with a `CAMetalLayer` |
| **macOS** | Apple silicon | Metal, read back into a Skia image |
| **Windows** | x64, OpenGL 4.1 | OpenGL, read back into a Skia image |
| **Linux** | x64 or arm64, OpenGL 4.1, X11 or XWayland, glibc 2.35 (Ubuntu 22.04) | OpenGL, read back into a Skia image |
| **Wasm, JS** | WebGL 2 | Copied to a Compose WebGL render target |

There is **nothing to compile or install**: each artifact has the native code it needs. The desktop one is a single jar with the libraries for all four systems, and picks the right one when it runs.

Macs with Intel processors are not supported, as Filament does not publish desktop binaries for them: loading a model there fails with a message that says so.

## Sample

The sample is one screen that shows six models and most of the features above. The steel hall has 899 parts to tap. [Try it in the browser](https://rodrigoferreira001.github.io/ComposeGLTF/demo/), or run it:

| | |
|---|---|
| Desktop | `./gradlew :sample:desktopApp:run` |
| Android | `./gradlew :sample:androidApp:installDebug` |
| Web, Wasm | `./gradlew :sample:webApp:wasmJsBrowserDevelopmentRun` |
| Web, JS | `./gradlew :sample:webApp:jsBrowserDevelopmentRun` |
| iOS | Open `sample/iosApp` in Xcode |

Its code is in [`sample/shared`](sample/shared/src/commonMain/kotlin/dev/catbit/composegltf/sample), and is a good place to see the API in use.

## Building and testing

The build downloads Filament's official binaries, and the desktop libraries that this repository [releases](https://github.com/RodrigoFerreira001/ComposeGLTF/releases). All are checked against pinned SHA-256 sums.

```shell
# On the JVM, with the real engine
./gradlew :compose-gltf:jvmTest

# On a booted simulator, also with the real engine
./gradlew :compose-gltf:iosSimulatorArm64Test -Pcomposegltf.iosDevice=<UDID>
```

The desktop libraries are built and tested on each system by [GitHub Actions](.github/workflows/natives.yml). To change the C++ bridge, see [CONTRIBUTING.md](CONTRIBUTING.md).

## License

ComposeGLTF is under the [Apache License 2.0](LICENSE), as is Filament.

The models of the sample have licenses of their own, listed [next to them](sample/shared/src/commonMain/composeResources/files/models/README.md). Among them, *Hal Noorderkempen* © 2026 Field-Viewer and *A Beautiful Game* © 2020 ASWF, © 2022 Ed Mackey are under [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/), and were changed. The others are CC0.
