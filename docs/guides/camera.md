# Camera and gestures

## Gestures

| Gesture | Touch | Mouse and trackpad |
|---|---|---|
| Select | Tap | Click |
| Orbit | One finger | Drag |
| Zoom | Pinch | Scroll |
| Pan | Two fingers | Right button, or Shift and drag |
| Turn | Twist two fingers | |

Each can be turned off, which leaves it to the parent. In a list that scrolls, for instance:

```kotlin
@Composable
fun ModelInList(scene: SceneState) {
    SceneView(
        state = scene,
        modifier = Modifier.fillMaxWidth().height(240.dp),
        gestures = SceneGestures(rotate = false, pan = false, zoom = false),
    )
}
```

`SceneGestures.None` turns them all off.

## Move it by code

```kotlin
fun move(scene: SceneState) {
    scene.lookFrom(CameraView.Top)          // The whole model, from one side.
    scene.focusOn(listOf("Door", "Window")) // Some nodes, from where the camera is.
    scene.resetCamera()                     // Back to the start.
}
```

All of them are animated, and a gesture takes over at any time. glTF models face `CameraView.Front`, which is +Z.

## Where it starts

By default, the camera frames the whole model, whatever its size. `initialTheta` and `initialPhi` choose the angle, in
radians:

```kotlin
val fromTheSide = SceneConfig(
    camera = CameraConfig(
        initialTheta = 0.95f, // Around the vertical axis. PI / 2 is the front.
        initialPhi = 1.15f,   // From the vertical axis. PI / 2 is eye level.
    ),
)
```

Set `initialRadius` and `initialTarget` only to start from an exact place.

## Orthographic

Parallel edges stay parallel and sizes do not depend on distance, as in a drawing:

```kotlin
fun asInADrawing(scene: SceneState) {
    scene.projection = CameraProjection.Orthographic
    scene.lookFrom(CameraView.Front)
}
```

## Keep the view

`getCurrentSceneConfig()` returns the configuration with the current pose as the initial one. Give it to
`rememberSceneState` to open the same view later:

```kotlin
class ViewerMemory {
    var config = SceneConfig()
}

@Composable
fun RememberedViewer(memory: ViewerMemory, model: ByteArray) {
    val scene = rememberSceneState(memory.config)
    LaunchedEffect(model) { scene.load(model) }
    SceneView(
        state = scene,
        modifier = Modifier.fillMaxSize(),
        onCameraChanged = { memory.config = scene.getCurrentSceneConfig() },
    )
}
```

To save it to disk, keep the four values of the `CameraPose` that `onCameraChanged` receives.
