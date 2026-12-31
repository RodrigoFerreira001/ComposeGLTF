# Getting started

## Install

ComposeGLTF is on Maven Central. Add it to `commonMain`:

=== "Version catalog"

    ```toml title="gradle/libs.versions.toml"
    [versions]
    composeGltf = "{{ version }}"

    [libraries]
    compose-gltf = { module = "dev.catbit:compose-gltf", version.ref = "composeGltf" }
    ```

    ```kotlin title="build.gradle.kts"
    kotlin {
        sourceSets {
            commonMain.dependencies {
                implementation(libs.compose.gltf)
            }
        }
    }
    ```

=== "Direct coordinates"

    ```kotlin title="build.gradle.kts"
    kotlin {
        sourceSets {
            commonMain.dependencies {
                implementation("dev.catbit:compose-gltf:{{ version }}")
            }
        }
    }
    ```

The targets are `android`, `iosArm64`, `iosSimulatorArm64`, `jvm`, `wasmJs` and `js`. There is nothing else to install:
each artifact brings the native code it needs. See [Platforms](platforms.md) for what each system requires.

## Display a model

Put a `.glb` file in `composeResources/files`, and load it:

```kotlin
@Composable
fun ModelScreen() {
    val scene = rememberSceneState()
    LaunchedEffect(Unit) { scene.load(Res.readBytes("files/model.glb")) }

    SceneView(scene, Modifier.fillMaxSize())
}
```

The model can already be orbited, zoomed and panned. Two pieces are at work:

- [`SceneState`](https://rodrigoferreira001.github.io/ComposeGLTF/api/) owns the engine and the model, and is where everything is controlled from.
- `SceneView` only displays it. Moving it around the composition never reloads the model.

!!! tip "Where to call `rememberSceneState`"

    Above anything that may replace the `SceneView`, such as an `if` that changes the layout with the size of the window.
    The model is gone when the state leaves the composition.

## Follow the loading

`load` never throws because of a bad file. What happened is in `loadState`:

```kotlin
@Composable
fun ModelWithProgress(scene: SceneState) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        SceneView(scene, Modifier.fillMaxSize())

        when (val state = scene.loadState) {
            SceneLoadState.Idle, SceneLoadState.Loading -> CircularProgressIndicator()
            is SceneLoadState.Failed -> Text(state.error.message.orEmpty())
            SceneLoadState.Loaded -> {}
        }
    }
}
```

## Respond to taps

`clickHighlight` makes taps select nodes, and `onNodeClick` tells which one it was:

```kotlin
@Composable
fun TappableModel(model: ByteArray) {
    val scene = rememberSceneState(
        SceneConfig(clickHighlight = ClickHighlight(Color.Cyan, enableToggle = true)),
    )
    LaunchedEffect(model) { scene.load(model) }

    SceneView(
        state = scene,
        modifier = Modifier.fillMaxSize(),
        onNodeClick = { node, position -> println("${node.name} at $position") },
        onEmptyClick = { scene.clearSelection() },
    )
}
```

## Next

- [Nodes](guides/nodes.md): what the names are, and how to list the parts of a model.
- [Paint and selection](guides/paint_and_selection.md): color parts from your own data.
- The [sample](https://github.com/RodrigoFerreira001/ComposeGLTF/tree/main/sample/shared/src/commonMain/kotlin/dev/catbit/composegltf/sample),
  which uses most of the library in one screen.
