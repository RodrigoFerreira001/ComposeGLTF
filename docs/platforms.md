# Platforms

| | Requires | How it gets to Compose |
|---|---|---|
| **Android** | API 24 | `AndroidEmbeddedExternalSurface` |
| **iOS** | iOS 15, arm64 devices and simulators | `UIKitView` with a `CAMetalLayer` |
| **macOS** | Apple silicon | Metal, read back into a Skia image |
| **Windows** | x64, OpenGL 4.1 | OpenGL, read back into a Skia image |
| **Linux** | x64 or arm64, OpenGL 4.1, X11 or XWayland, glibc 2.35 (Ubuntu 22.04) | OpenGL, read back into a Skia image |
| **Wasm, JS** | WebGL 2 | Copied to a Compose WebGL render target |

Filament {{ filament }} is the engine on all of them.

## Android

An activity that is recreated loses the state, as with any `remember`. See [Keep the view](guides/camera.md#keep-the-view)
to restore the camera, and [Large models](guides/loading.md#large-models) for memory.

## iOS

Filament is linked into the framework of your shared module. There are no pods or packages to add in Xcode.

## Desktop

One jar has the libraries for the four systems, and picks the right one when it runs.

Macs with Intel processors are not supported, as Filament does not publish desktop binaries for them. Loading a model there
fails with a message that says so, and the rest of the app is not affected.

## Web

Filament comes as Compose resources, which the usual web build copies next to the app. Serve that folder as it is. Browsers
without WebGL 2 get `SceneLoadState.Failed`.

The [demo](https://rodrigoferreira001.github.io/ComposeGLTF/demo/) is the sample compiled to Wasm, on GitHub Pages.
