# Contributing

## Layout

| | |
|---|---|
| `compose-gltf` | The library. Most of it is in `commonMain`; each platform implements `RenderBackend` |
| `compose-gltf/native` | The C++ bridge to Filament, used on iOS and on the desktop |
| `docs` | The guides, published with the API reference and the demo |
| `sample` | The sample. It is in `shared`, and `androidApp`, `desktopApp`, `iosApp` and `webApp` run it |

## Changing the C++ bridge

**This is only for changing the C++ code.** Apps that use ComposeGLTF never compile or download anything by hand: the
published jar has the libraries for every system. Neither do those who clone this repository to run the sample or to
change the Kotlin code, as Gradle gets the libraries by itself.

They come from the release named in `compose-gltf/native/natives.properties`, which keeps binaries out of the history
of the repository. The build warns when the C++ code is no longer what they were made from. While changing it, have
Gradle build the library for your own system:

```shell
./gradlew :compose-gltf:jvmTest -Pcomposegltf.buildBridge
```

That takes Xcode on macOS, clang and libc++ on Linux, or a Visual Studio developer prompt on Windows.

Every push that touches the bridge builds and tests it on all systems. When it is ready, publish new libraries:

1. Push a tag with the next number: `git tag natives-2 && git push origin natives-2`.
2. The [Native libraries](.github/workflows/natives.yml) workflow creates a release with that name.
3. Copy the properties from the notes of the release to `compose-gltf/native/natives.properties`, and commit.

Releases that a commit already refers to must not be changed or deleted: their checksums are pinned.

## Tests

* `./gradlew :compose-gltf:jvmTest` renders with the real engine, and compares pixels.
* `./gradlew :compose-gltf:iosSimulatorArm64Test -Pcomposegltf.iosDevice=<UDID>` does so on a booted simulator. Without
  the property, tests that draw are skipped.
* `PerformanceTest` prints frame times. `SceneStressTest` and `EngineStressTest` try odd models, damaged files, absurd
  sizes and calls in any order.

## Documentation

[The site](https://rodrigoferreira001.github.io/ComposeGLTF/) has the guides of `docs`, the API reference made from the
KDoc, and the sample running on Wasm. The [Docs](.github/workflows/docs.yml) workflow publishes it on every push to
`main` that changes any of them.

```shell
# The guides, at http://127.0.0.1:8000
pip install -r docs/requirements.txt
mkdocs serve

# The API reference, in compose-gltf/build/dokka/html
./gradlew :compose-gltf:dokkaGeneratePublicationHtml
```

Everything public needs KDoc: the reference fails to build without it.

## Publishing to Maven Central

1. Set `composeGltf` in `gradle/libs.versions.toml`, and the versions in `README.md`.
2. Create a release of the repository, with a tag such as `0.1.0`. The [Publish](.github/workflows/publish.yml) workflow
   uploads every target.
3. Release the deployment at [central.sonatype.com](https://central.sonatype.com/publishing/deployments).

The repository needs the secrets `MAVEN_CENTRAL_USERNAME`, `MAVEN_CENTRAL_PASSWORD`, `SIGNING_KEY` and
`SIGNING_PASSWORD`. With the same credentials in `~/.gradle/gradle.properties`, `./gradlew :compose-gltf:publish` does it
from a Mac.
