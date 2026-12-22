package dev.catbit.composegltf

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import dev.catbit.composegltf.internal.twoQuads
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** The public API from end to end, engine included. */
@OptIn(ExperimentalTestApi::class)
class SceneViewTest {

    init {
        assumeEngine()
    }

    private val config = SceneConfig(
        backgroundColor = Color(0xFF102030),
        // Looking at the quads from the front, which is where +Z points to.
        camera = CameraConfig(initialTheta = PI.toFloat() / 2, initialPhi = PI.toFloat() / 2, initialRadius = 4f),
    )
    private lateinit var scene: SceneState
    private val events = mutableListOf<String>()
    private var isShown by mutableStateOf(true)
    private var hit = Triple(0f, 0f, 0f)
    private var data by mutableStateOf(twoQuads())

    private fun sceneTest(body: ComposeUiTest.() -> Unit) = runComposeUiTest {
        setContent {
            scene = rememberSceneState(config)
            LaunchedEffect(data) { scene.load(data) }
            Box(Modifier.size(400.dp, 200.dp).testTag("scene")) {
                if (isShown) SceneView(
                    state = scene,
                    onNodeClick = { node, position -> events += "node ${node.index}"; hit = position },
                    onEmptyClick = { events += "empty" },
                    onModelLoaded = { events += "loaded" },
                    onModelLoadFailed = { events += "failed" },
                    onModelRendered = { events += "rendered" },
                ) {
                    Box(Modifier.anchorToNode("same", Alignment.BottomCenter).size(20.dp).testTag("pin").clickable { events += "pin" })
                }
            }
        }
        body()
    }

    private fun ComposeUiTest.awaitEvent(event: String) = waitUntil("$event in $events", 10_000) { event in events }

    private fun ComposeUiTest.colorAt(x: Float, y: Float) = onNodeWithTag("scene").captureToImage().run {
        toPixelMap()[(x * width).toInt(), (y * height).toInt()]
    }

    private fun ComposeUiTest.tap(x: Float, y: Float) =
        onNodeWithTag("scene").performTouchInput { click(Offset(x * width, y * height)) }

    @Test
    fun showsTheModelOverTheBackgroundAndReportsTaps() = sceneTest {
        awaitEvent("rendered")
        waitUntil(timeoutMillis = 5_000) { colorAt(0.35f, 0.5f).green > 0.4f }
        val background = colorAt(0.5f, 0.02f)
        // The engine dithers its output, transparent areas included.
        assertEquals(config.backgroundColor.red, background.red, 0.01f)
        assertEquals(config.backgroundColor.blue, background.blue, 0.01f)

        tap(0.35f, 0.5f)
        awaitEvent("node 1")
        tap(0.65f, 0.5f)
        awaitEvent("node 2")
        tap(0.5f, 0.02f)
        awaitEvent("empty")
    }

    @Test
    fun contentFollowsTheModelAndTakesItsOwnTaps() = sceneTest {
        awaitEvent("rendered")
        waitForIdle()
        fun pin() = onNodeWithTag("pin").fetchSemanticsNode().boundsInRoot
        fun assertPinAt(x: Float, y: Float) {
            val scene = onNodeWithTag("scene").fetchSemanticsNode().boundsInRoot
            assertEquals(scene.width * x, pin().center.x, 2f)
            assertEquals(scene.height * y, pin().bottom, 2f)
        }
        // Between both nodes with the name.
        assertPinAt(0.5f, 0.5f)
        onNodeWithTag("pin").performTouchInput { click() }
        awaitEvent("pin")
        waitForIdle()
        assertTrue(events.none { it == "empty" || it.startsWith("node") }, "$events")

        fun isPlaced() = onNodeWithTag("pin").fetchSemanticsNode().layoutInfo.isPlaced
        assertTrue(isPlaced())
        runOnIdle { scene.setNodesVisibility(listOf("group"), NodeVisibility.Hidden) }
        waitUntil(timeoutMillis = 5_000) { !isPlaced() }
        runOnIdle { scene.resetVisibility() }
        waitUntil(timeoutMillis = 5_000) { isPlaced() }
        runOnIdle { scene.clipPlane = ClipPlane.below(1f) }
        waitUntil(timeoutMillis = 5_000) { !isPlaced() }
    }

    @Test
    fun tapsTellThePositionAndCapturesTheScreen() = sceneTest {
        awaitEvent("rendered")
        tap(0.35f, 0.5f)
        awaitEvent("node 1")
        assertEquals(0f, hit.third, 0.03f)
        assertEquals(0f, hit.second, 0.05f)
        assertTrue(hit.first in -1.8f..-0.2f, "$hit")

        var image: ImageBitmap? = null
        val job = CoroutineScope(Dispatchers.Default).launch { image = scene.captureImage() }
        waitUntil(timeoutMillis = 10_000) { job.isCompleted }
        val pixels = assertNotNull(image).toPixelMap()
        assertEquals(config.backgroundColor.blue, pixels[pixels.width / 2, 3].blue, 0.02f)
        assertTrue(pixels[(pixels.width * 0.35f).toInt(), pixels.height / 2].green > 0.4f)
        val png = image!!.encodeToPng()
        assertEquals("PNG", png.decodeToString(1, 4))
    }

    @Test
    fun paintSurvivesTheViewLeavingAndComingBack() = sceneTest {
        awaitEvent("rendered")
        runOnIdle { scene.paintNode("same", Color.Red) }
        val isRed = { colorAt(0.35f, 0.5f).run { red > 0.4f && green < red / 2 } }
        waitUntil(timeoutMillis = 5_000) { isRed() }
        isShown = false
        waitForIdle()
        assertTrue(!isRed())
        isShown = true
        waitUntil(timeoutMillis = 5_000) { isRed() }
        assertEquals(1, events.count { it == "loaded" })
    }

    @Test
    fun recoversFromAnInvalidFile() = sceneTest {
        data = byteArrayOf(1, 2, 3)
        awaitEvent("failed")
        data = twoQuads()
        awaitEvent("rendered")
    }
}
