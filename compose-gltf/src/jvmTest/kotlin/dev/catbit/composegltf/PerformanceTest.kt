package dev.catbit.composegltf

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import dev.catbit.composegltf.internal.SceneController
import java.io.File
import kotlin.test.Test
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.Assume.assumeTrue

/** Prints what common operations cost the UI thread with the real model. Limits are lax on purpose. */
@OptIn(ExperimentalTestApi::class)
class PerformanceTest {

    private val file = File(System.getProperty("composegltf.testModel"))

    init {
        assumeEngine()
        // Machines without a GPU draw in software, which says nothing about the costs here.
        assumeTrue(System.getenv("CI") == null)
    }

    private lateinit var scene: SceneState
    private var isRendered = false
    private var pins by mutableStateOf(emptyList<String>())

    private fun perfTest(body: ComposeUiTest.() -> Unit) = runComposeUiTest {
        val data = file.readBytes()
        setContent {
            scene = rememberSceneState(SceneConfig(clickHighlight = ClickHighlight(Color.White)))
            LaunchedEffect(Unit) { scene.load(data) }
            Box(Modifier.size(1000.dp, 700.dp)) {
                SceneView(scene, Modifier.size(1000.dp, 700.dp), onModelRendered = { isRendered = true }) {
                    pins.forEach { Box(Modifier.anchorToNode(it, Alignment.Center).size(4.dp)) }
                }
            }
        }
        waitUntil(timeoutMillis = 20_000) { isRendered }
        waitForIdle()
        body()
    }

    private fun ComposeUiTest.report(what: String, repetitions: Int, limitMillis: Double, action: (Int) -> Unit) {
        val times = List(repetitions) { i ->
            val started = System.nanoTime()
            runOnUiThread { action(i) }
            waitForIdle()
            (System.nanoTime() - started) / 1e6
        }.drop(repetitions / 4).sorted()
        val median = times[times.size / 2]
        println("perf: %-46s median %7.2f ms, worst %7.2f ms".format(what, median, times.last()))
        check(median < limitMillis) { "$what took $median ms" }
    }

    @Test
    fun costs() = perfTest {
        val controller = scene as SceneController
        val parts = scene.nodes.filter { it.isPart }.map { it.name }

        report("orbit, one step", 80, 100.0) { controller.moveCamera { rotate(0.01f, 0f) } }
        report("hide every part, one call each", 6, 1000.0) { i ->
            parts.forEach { scene.setNodesVisibility(listOf(it), if (i % 2 == 0) NodeVisibility.Hidden else NodeVisibility.Visible) }
        }
        scene.let { runOnUiThread { it.resetVisibility(); it.ghostUnselected = true } }
        report("select with the rest ghosted", 40, 150.0) { scene.selectNodes(listOf(parts[it * 7])) }
        runOnUiThread { scene.ghostUnselected = false; scene.clearSelection() }
        report("select every part at once", 6, 300.0) { scene.selectNodes(parts) }
        runOnUiThread { scene.clearSelection() }
        runOnUiThread { pins = parts }
        waitForIdle()
        report("orbit with ${parts.size} pins, one step", 40, 300.0) { controller.moveCamera { rotate(0.01f, 0f) } }
        runOnUiThread { pins = parts.take(12) }
        waitForIdle()
        report("orbit with 12 pins, one step", 60, 100.0) { controller.moveCamera { rotate(0.01f, 0f) } }
    }

    /** The longest the UI thread is kept from doing anything else while a picture is taken. */
    @Test
    fun captureStall() = perfTest {
        var isDone = false
        CoroutineScope(Dispatchers.Default).launch { repeat(5) { checkNotNull(scene.captureImage()) }; isDone = true }
        val gaps = mutableListOf<Double>()
        val deadline = System.nanoTime() + 20_000_000_000
        while (!isDone && System.nanoTime() < deadline) {
            val started = System.nanoTime()
            waitForIdle()
            runOnUiThread { }
            gaps += (System.nanoTime() - started) / 1e6
        }
        check(isDone)
        println("perf: %-46s worst  %7.2f ms".format("UI stall while capturing 5 pictures", gaps.max()))
    }
}
