# Appearance

`SceneConfig` is read once, when the state is created. To change it, create another state with `key`:

```kotlin
@Composable
fun ThemedViewer(isDark: Boolean, model: ByteArray) = key(isDark) {
    val scene = rememberSceneState(
        SceneConfig(backgroundColor = if (isDark) Color(0xFF14181D) else Color.White),
    )
    LaunchedEffect(model) { scene.load(model) }
    SceneView(scene, Modifier.fillMaxSize())
}
```

That loads the model again.

## Lights

Lights are attached to the camera, so what people look at is always lit. The direction is where the light travels to: +X
is right, +Y is up, and +Z goes into the scene.

```kotlin
val softLight = SceneConfig(
    lighting = LightingConfig(
        mainLight = LightSource(
            color = Color.White,
            intensity = 80_000f,
            direction = Triple(0.3f, -0.6f, 1f),
            castShadows = true,
        ),
        fillLight = LightSource(
            color = Color(0xFFE6EDFF),
            intensity = 40_000f,
            direction = Triple(-0.3f, 0.3f, 1f),
        ),
    ),
)
```

`mainLight` is the only one that casts shadows. `fillLight` is approximated by the ambient light, and softens the other
side.

## Effects

```kotlin
val withEffects = SceneConfig(
    backgroundColor = Color(0xFFCCD6E0),
    postProcessing = PostProcessingConfig(
        bloom = BloomConfig(strength = 0.2f),
        antiAliasing = AntiAliasingMode.TAA,
    ),
    fog = FogConfig(startDistance = 20f, color = Color(0xFFCCD6E0)),
)
```

- **Anti-aliasing**: `FXAA` is the default. `TAA` is better with thin parts, and draws more frames after each change.
- **Bloom** makes bright areas glow.
- **Fog** starts at a distance in world units, so it depends on the size of the model. Use the color of the background.
