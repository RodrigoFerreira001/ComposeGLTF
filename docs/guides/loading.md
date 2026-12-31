# Loading models

`SceneState.load` takes the bytes of a **GLB**, or of a glTF with its buffers embedded, wherever they come from:

```kotlin
suspend fun loadFromResources(scene: SceneState) {
    scene.load(Res.readBytes("files/model.glb"))
}
```

The bytes are not retained.

## What happens while it loads

1. The previous model is discarded at once, along with its paint, selection and visibility.
2. `loadState` becomes `Loading`, until it is `Loaded` or `Failed`.
3. `onModelLoaded` is called, and `nodes` and `modelBounds` have the new model.
4. `onModelRendered` is called when its first frame has been drawn. Use it to remove a placeholder.

A call to `load` replaces one that is still running. Cancelling the coroutine leaves the state `Idle`.

Paint and visibility that are set *while* loading are kept, and show up along with the model. Loading and painting can
therefore be two independent effects:

```kotlin
@Composable
fun PaintedModel(scene: SceneState, model: ByteArray, colors: Map<String, Color>) {
    LaunchedEffect(model) { scene.load(model) }
    LaunchedEffect(model, colors) { scene.paintNodes(colors) }
    SceneView(scene, Modifier.fillMaxSize())
}
```

!!! note

    `clipPlane`, `projection`, `ghostUnselected` and `isMultiSelection` survive a change of model. Set `clipPlane` to
    `null` if the next model has another size.

## Files that fail

A damaged file is reported by `loadState` and `onModelLoadFailed`, never thrown. The structure is checked before Filament
sees it, because it ends the whole process on some of them.

## What files may have

| | |
|---|---|
| Buffers and images | Embedded. A `.gltf` that refers to other files is refused: convert it to a GLB |
| Textures | PNG and JPEG, and WebP inside a GLB (`EXT_texture_webp`), which is converted while loading |
| Animations | Ignored |

To turn a `.gltf` and its files into one GLB, use [glTF Transform](https://gltf-transform.dev/):

```shell
npx @gltf-transform/cli copy model.gltf model.glb
```

## Large models

- **Android** has to fit the file in the Java heap while it is read, and `Res.readBytes` takes twice its size. For tens of
  megabytes, set `android:largeHeap="true"`, or read into an array of the exact size.
- **Web** converts WebP textures on the only thread there is. The page keeps drawing, but large ones take longer.
