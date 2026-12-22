package dev.catbit.composegltf.internal

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.catbit.composegltf.CameraPose
import dev.catbit.composegltf.SceneConfig
import dev.catbit.composegltf.SceneGestures
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class SceneGesturesTest {

    private val backend = FakeBackend()
    private val controller = SceneController(SceneConfig(), EmptyCoroutineContext) { backend }
    private var scrolled = 0

    private val pose: CameraPose
        get() = controller.getCurrentSceneConfig().camera.run {
            CameraPose(initialTheta, initialPhi, initialRadius!!, initialTarget!!)
        }

    private fun gestureTest(gestures: SceneGestures = SceneGestures(), body: ComposeUiTest.() -> Unit) =
        runComposeUiTest {
            controller.resize(IntSize(400, 400))
            setContent {
                val scroll = rememberScrollState()
                scrolled = scroll.value
                Column(Modifier.height(400.dp).verticalScroll(scroll)) {
                    Box(Modifier.size(400.dp).testTag("scene").sceneGestures(controller, gestures))
                    Box(Modifier.size(400.dp))
                }
            }
            body()
        }

    private fun ComposeUiTest.touch(block: TouchInjectionScope.() -> Unit) {
        onNodeWithTag("scene").performTouchInput(block)
        waitForIdle()
    }

    @Test
    fun oneFingerOrbitsWithoutScrollingTheParent() = gestureTest {
        val before = pose
        touch { down(center); repeat(10) { moveBy(Offset(10f, -10f)) }; up() }
        assertTrue(pose.theta > before.theta)
        assertTrue(pose.phi > before.phi)
        assertEquals(before.radius, pose.radius)
        assertEquals(before.target, pose.target)
        assertEquals(0, scrolled)
    }

    @Test
    fun pinchingZooms() = gestureTest {
        val before = pose
        touch { pinch(center + Offset(-30f, 0f), center + Offset(-120f, 0f), center + Offset(30f, 0f), center + Offset(120f, 0f)) }
        assertEquals(before.radius / 4, pose.radius, before.radius * 0.05f)
        assertEquals(before.theta, pose.theta, 0.01f)
    }

    @Test
    fun twistingTurns() = gestureTest {
        val before = pose
        touch {
            down(0, center + Offset(-100f, 0f)); down(1, center + Offset(100f, 0f))
            for (i in 1..10) {
                val angle = i * PI.toFloat() / 20
                val arm = Offset(cos(angle), sin(angle)) * 100f
                updatePointerTo(0, center - arm); updatePointerTo(1, center + arm); move()
            }
            up(0); up(1)
        }
        assertEquals(before.theta + PI.toFloat() / 2, pose.theta, 0.05f)
        assertEquals(before.radius, pose.radius, before.radius * 0.05f)
    }

    @Test
    fun twoFingersPan() = gestureTest {
        val before = pose
        touch {
            down(0, center + Offset(-50f, 0f)); down(1, center + Offset(50f, 0f))
            repeat(10) { updatePointerBy(0, Offset(8f, 0f)); updatePointerBy(1, Offset(8f, 0f)); move() }
            up(0); up(1)
        }
        assertNotEquals(before.target, pose.target)
        assertEquals(before.theta, pose.theta, 0.01f)
        assertEquals(before.radius, pose.radius, before.radius * 0.01f)
    }

    @Test
    fun secondaryButtonPansAndWheelZooms() = gestureTest {
        val before = pose
        onNodeWithTag("scene").performMouseInput {
            moveTo(center); press(MouseButton.Secondary); moveBy(Offset(60f, 0f)); moveBy(Offset(10f, 0f)); release(MouseButton.Secondary)
        }
        waitForIdle()
        assertNotEquals(before.target, pose.target)
        assertEquals(before.theta, pose.theta)
        onNodeWithTag("scene").performMouseInput { scroll(-1f) }
        waitForIdle()
        assertTrue(pose.radius < before.radius)
        assertEquals(0, scrolled)
    }

    @Test
    fun disabledGesturesAreLeftToTheParent() = gestureTest(SceneGestures.None) {
        val before = pose
        touch { down(center); repeat(10) { moveBy(Offset(0f, -15f)) }; up() }
        assertEquals(before, pose)
        assertTrue(scrolled > 0)
    }

    @Test
    fun onlyAStillFingerIsATap() = gestureTest {
        val taps = mutableListOf<Int?>()
        backend.pickResult = 1
        controller.onNodeClick = { node, _ -> taps += node.index }
        val clock = BroadcastFrameClock()
        val running = CoroutineScope(Dispatchers.Unconfined + clock).launch { controller.run() }
        runBlocking { controller.load(glb("""{"asset":{},"nodes":[{"name":"a","children":[1]},{"name":"b"}]}""")) }
        fun frames() = repeat(5) { clock.sendFrame(it * 16_000_000L) }
        frames()
        touch { click(center) }
        frames()
        assertEquals(listOf<Int?>(1), taps)
        touch { down(center); repeat(10) { moveBy(Offset(10f, 0f)) }; up() }
        touch { down(0, center); down(1, center + Offset(40f, 0f)); up(1); up(0) }
        frames()
        assertEquals(1, taps.size)
        running.cancel()
    }
}
