# Troubleshooting

## Nothing is displayed

- **Look at `loadState`.** `Failed` has a message that says what is wrong with the file.
- **Give the viewer a size.** `SceneView` has none of its own: use `fillMaxSize`, or `height` in a list.
- **Look at the background.** It is black by default, and so are some models. Set `SceneConfig.backgroundColor`.

## `External buffer "…" is not supported; use a GLB`

The file is a `.gltf` that refers to other files. [Convert it to a GLB](guides/loading.md#what-files-may-have).

## Tapping does nothing

- `clickHighlight` is `null` by default, and then taps only call `onNodeClick`.
- Ghosted nodes let taps through. See [Visibility](guides/visibility.md#hide-and-ghost).
- Something on top may be taking them. Content of the viewer without clicks of its own does not.

## Painting does nothing

- The name has to be exactly the one in the file. Compare it with `scene.nodes`.
- It may be a group, which [is not painted](guides/nodes.md#groups).
- `load` clears the paint. If the colors were set before it, set them again: see
  [Loading models](guides/loading.md#what-happens-while-it-loads).

## The painted color is darker than expected

The node has a texture, which the color tints. Lights matter too: a side that they do not reach is darker.

## The model is loaded again when the window changes size

`rememberSceneState` is called inside something that is replaced. Move it up: see
[the recipe](recipes.md#keep-the-model-when-the-layout-changes).

## `OutOfMemoryError` on Android

The file does not fit in the Java heap. See [Large models](guides/loading.md#large-models).

## `Filament could not start on this system`

On Linux, there is no X server to connect to. With Wayland, install XWayland.

## Something else

[Open an issue](https://github.com/RodrigoFerreira001/ComposeGLTF/issues), with the platform and, if possible, the model.
