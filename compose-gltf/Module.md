# Module ComposeGLTF

Interactive viewer of glTF and GLB models for Compose Multiplatform, rendered by Google Filament.

Start with [rememberSceneState][dev.catbit.composegltf.rememberSceneState], which owns the model, and
[SceneView][dev.catbit.composegltf.SceneView], which displays it.

The [guides](https://rodrigoferreira001.github.io/ComposeGLTF/) explain how everything fits together, and the
[live demo](https://rodrigoferreira001.github.io/ComposeGLTF/demo/) runs in the browser.

# Package dev.catbit.composegltf

| To | See |
|---|---|
| Display a model | [SceneView], [rememberSceneState], [SceneState] |
| Configure the scene | [SceneConfig], [CameraConfig], [LightingConfig], [PostProcessingConfig], [FogConfig] |
| Work with parts | [SceneNode], [NodeVisibility], [ClipPlane] |
| Move the camera | [CameraView], [CameraProjection], [CameraPose] |
| Place composables on the model | [SceneViewScope] |
| Save a picture | [encodeToPng] |
