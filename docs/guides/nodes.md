# Nodes

A glTF model is a tree of nodes. Each may have geometry, other nodes, or both. `SceneState.nodes` lists them all, in the
order of the file, and everything in the API refers to them by name.

## Names

`SceneNode.name` is the `node.name` of the file, character by character: not trimmed, and not made unique. It can be a
key to data that you keep elsewhere.

- **Repeated names** address all the nodes that have them. `SceneNode.index` tells them apart.
- **Unknown names** are ignored.
- **Nodes without a name** get a path from their closest named ancestor, such as `Armature>[0]`, and `hasOwnName` is
  `false`.

## Listing the parts

Most models have nodes that only group others. `isPart` is `true` for named leaves that have a parent, which is usually
what a list should have:

```kotlin
@Composable
fun PartList(scene: SceneState) {
    val parts = remember(scene.nodes) { scene.nodes.filter { it.isPart } }
    LazyColumn {
        items(parts, key = { it.index }, contentType = { "part" }) { part ->
            Text(part.name, Modifier.clickable { scene.selectNode(part.name) })
        }
    }
}
```

## Groups

| Applies to everything inside | Applies only to the node itself |
|---|---|
| `selectNode`, `selectNodes`, `focusOn` | `paintNode`, `paintNodes`, `removePaint` |
| `setNodesVisibility`, `isolateNodes` | |

To paint a group, paint what it has inside:

```kotlin
fun paintChildren(scene: SceneState, group: String, color: Color) {
    scene.nodes.filter { it.parentName == group }.forEach { scene.paintNode(it.name, color) }
}
```

## Custom properties

`extras` has the custom properties of a node as JSON text, or `null`. In Blender, they are the *Custom Properties* of an
object, exported by ticking *Custom Properties* in the options of the glTF exporter.
