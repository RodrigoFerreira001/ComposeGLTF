# Visibility and cuts

![A ghosted model, a section cut, and textured models](../assets/showcase/features.png)

## Hide and ghost

| `NodeVisibility` | Drawn | Can be tapped |
|---|---|---|
| `Visible` | As usual | Yes |
| `Ghosted` | Barely, for context | No: taps go through to what is behind |
| `Hidden` | No | No |

```kotlin
fun hideTheRoof(scene: SceneState) {
    scene.setNodesVisibility(listOf("Roof"), NodeVisibility.Hidden)
}
```

It applies to everything inside those nodes. When a node and its ancestors disagree, the least visible wins, so a part of a
hidden group cannot be shown by itself.

## Isolate

`isolateNodes` leaves only some nodes at full visibility. The others are ghosted, unless told otherwise:

```kotlin
fun isolateSelection(scene: SceneState) {
    val names = scene.selectedNodes.map { it.name }
    scene.isolateNodes(names, others = NodeVisibility.Hidden)
    scene.focusOn(names)
}
```

`resetVisibility` undoes both `isolateNodes` and `setNodesVisibility`.

!!! note

    While there are ghosted nodes, taps go through everything transparent, glass included.

## Cut

`clipPlane` removes one side of a plane. `modelBounds` tells where the model is:

```kotlin
@Composable
fun CutSlider(scene: SceneState) {
    val bounds = scene.modelBounds ?: return
    Slider(
        value = scene.clipPlane?.point?.second ?: bounds.max.second,
        onValueChange = { scene.clipPlane = ClipPlane.above(it) },
        valueRange = bounds.min.second..bounds.max.second,
    )
}
```

For a vertical cut, or any other, give the plane a point and the direction of the side to remove:

```kotlin
val rightHalf = ClipPlane(point = Triple(0f, 0f, 0f), normal = Triple(1f, 0f, 0f))
```

There is one cut at a time, and it is not capped: solids show their inside.
