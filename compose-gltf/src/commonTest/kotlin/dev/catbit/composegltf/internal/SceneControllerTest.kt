package dev.catbit.composegltf.internal

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.IntSize
import dev.catbit.composegltf.CameraProjection
import dev.catbit.composegltf.ClickHighlight
import dev.catbit.composegltf.NodeVisibility
import dev.catbit.composegltf.SceneConfig
import dev.catbit.composegltf.SceneLoadState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import androidx.compose.runtime.BroadcastFrameClock
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class SceneControllerTest {

    private val model = glb(
        """{"asset":{"version":"2.0"},"nodes":[{"name":"root","children":[1,2,3]},{"name":"a"},{"name":"b"},{"name":"b"}]}"""
    )

    private class Fixture(scope: TestScope, config: SceneConfig) {
        val backend = FakeBackend()
        val events = mutableListOf<String>()
        val controller = SceneController(config, scope.coroutineContext) { backend }.apply {
            onModelLoaded = { events += "loaded" }
            onModelLoadFailed = { events += "failed" }
            onModelRendered = { events += "rendered" }
            onNodeClick = { node, _ -> events += "click ${node.name}#${node.index}" }
            onEmptyClick = { events += "empty" }
        }
        private val clock = BroadcastFrameClock()
        private val job: Job = scope.backgroundScope.launch(clock) { controller.run() }
        private var time = 0L

        /** Runs frames for as long as the controller asks for them. */
        fun TestScope.settle() {
            runCurrent()
            var frames = 0
            while (clock.hasAwaiters) {
                check(++frames < 1000) { "never settles" }
                time += 16_000_000
                clock.sendFrame(time)
                runCurrent()
            }
        }
    }

    private fun sceneTest(config: SceneConfig = SceneConfig(), body: suspend TestScope.(Fixture) -> Unit) = runTest {
        val fixture = Fixture(this, config)
        fixture.controller.resize(IntSize(100, 50))
        with(fixture) { settle() }
        body(fixture)
    }

    @Test
    fun loadsAndReportsTheFirstFrameOnce() = sceneTest { f ->
        f.controller.load(model)
        with(f) { settle() }
        assertEquals(SceneLoadState.Loaded, f.controller.loadState)
        assertEquals(listOf("loaded", "rendered"), f.events)
        assertEquals(4, f.controller.nodes.size)
        f.controller.moveCamera { zoom(2f) }
        with(f) { settle() }
        assertEquals(listOf("loaded", "rendered"), f.events)
    }

    @Test
    fun loadsWithoutASurface() = runTest {
        val f = Fixture(this, SceneConfig())
        f.backend.hasSurface = false
        with(f) { settle() }
        f.controller.load(model)
        assertEquals(listOf("loaded"), f.events)
    }

    @Test
    fun failuresAreReportedAndNeverThrown() = sceneTest { f ->
        f.controller.load(byteArrayOf(1, 2, 3))
        assertIs<SceneLoadState.Failed>(f.controller.loadState)
        f.backend.failsToLoad = true
        f.controller.load(model)
        assertEquals(listOf("failed", "failed"), f.events)
        assertFalse(f.backend.isLoaded)

        f.backend.failsToLoad = false
        f.controller.load(model)
        assertEquals(SceneLoadState.Loaded, f.controller.loadState)
    }

    @Test
    fun aMissingEngineIsALoadFailure() = runTest {
        val controller = SceneController(SceneConfig(), coroutineContext) { error("no engine") }
        var failures = 0
        controller.onModelLoadFailed = { failures++ }
        backgroundScope.launch(BroadcastFrameClock()) { controller.run() }
        controller.load(model)
        assertEquals(1, failures)
    }

    @Test
    fun aLaterLoadSupersedesAnEarlierOne() = sceneTest { f ->
        f.backend.loadPolls = 5
        val first = launch { f.controller.load(model) }
        runCurrent()
        f.backend.loadPolls = 0
        f.controller.load(model)
        first.join()
        assertEquals(listOf("loaded"), f.events)
        assertTrue(f.backend.isLoaded)
    }

    @Test
    fun cancellingALoadLeavesNothingBehind() = sceneTest { f ->
        f.backend.loadPolls = Int.MAX_VALUE
        val job = launch { f.controller.load(model) }
        testScheduler.advanceTimeBy(100)
        job.cancel()
        job.join()
        assertFalse(f.backend.isLoaded)
        assertEquals(SceneLoadState.Idle, f.controller.loadState)
    }

    @Test
    fun drawsNothingWhileIdle() = sceneTest { f ->
        f.controller.load(model)
        with(f) { settle() }
        val frames = f.backend.renderedFrames
        f.controller.paintNode("unknown", Color.Red)
        f.controller.removePaint("a")
        f.controller.resetAllPaintings()
        with(f) { settle() }
        assertEquals(frames, f.backend.renderedFrames)
    }

    @Test
    fun paintReachesEveryNodeWithTheName() = sceneTest { f ->
        f.controller.load(model)
        f.controller.paintNode("b", Color.Red)
        with(f) { settle() }
        assertEquals(setOf(2, 3), f.backend.assigned.keys.map { it.first }.toSet())
    }

    @Test
    fun paintAppliedWhileLoadingIsKeptAndOlderPaintIsNot() = sceneTest { f ->
        f.controller.load(model)
        f.controller.paintNode("root", Color.Red)
        with(f) { settle() }

        f.backend.loadPolls = 3
        val loading = launch { f.controller.load(model) }
        runCurrent()
        f.controller.paintNode("a", Color.Green)
        loading.join()
        with(f) { settle() }
        assertEquals(setOf(1), f.backend.assigned.keys.map { it.first }.toSet())
    }

    @Test
    fun tapsReportTheExactNode() = sceneTest(SceneConfig(clickHighlight = ClickHighlight(Color.White, enableToggle = true))) { f ->
        f.controller.load(model)
        with(f) { settle() }
        f.events.clear()

        f.backend.pickResult = 3
        f.controller.tap(0.5f, 0.5f)
        with(f) { settle() }
        assertEquals(3, f.controller.selectedNode?.index)
        assertEquals(setOf(3), f.backend.assigned.keys.map { it.first }.toSet())

        f.controller.tap(0.5f, 0.5f)
        with(f) { settle() }
        assertNull(f.controller.selectedNode)

        f.backend.pickResult = null
        f.controller.tap(0.5f, 0.5f)
        with(f) { settle() }
        assertEquals(listOf("click b#3", "click b#3", "empty"), f.events)
    }

    @Test
    fun selectingMovesTheCameraAndKeepsPaint() = sceneTest { f ->
        f.controller.load(model)
        f.controller.paintNode("a", Color.Red)
        f.controller.selectNode("a")
        with(f) { settle() }
        assertEquals(Triple(1f, 0f, 0f), f.controller.getCurrentSceneConfig().camera.initialTarget)
        f.controller.clearSelection()
        with(f) { settle() }
        assertEquals(setOf(1), f.backend.assigned.keys.map { it.first }.toSet())
    }

    @Test
    fun disposesOnceAndIgnoresLateCalls() = sceneTest { f ->
        f.controller.load(model)
        f.controller.dispose()
        f.controller.dispose()
        f.controller.load(model)
        f.controller.paintNode("a", Color.Red)
        f.controller.tap(0f, 0f)
        f.controller.selectNode("a")
        with(f) { settle() }
        assertTrue(f.backend.isDisposed)
    }

    @Test
    fun visibilityReachesDescendantsAndTheLeastVisibleWins() = sceneTest { f ->
        f.controller.load(model)
        f.controller.setNodesVisibility(listOf("root"), NodeVisibility.Ghosted)
        f.controller.setNodesVisibility(listOf("b"), NodeVisibility.Hidden)
        f.controller.setNodesVisibility(listOf("a"), NodeVisibility.Visible)
        with(f) { settle() }
        assertEquals(setOf(2, 3), f.backend.hidden)
        assertTrue(f.backend.ghosted().containsAll(setOf(0, 1)))
        assertFalse(f.backend.picksTransparent)
        assertNull(f.controller.anchorOf("b"))

        f.controller.resetVisibility()
        with(f) { settle() }
        assertEquals(emptySet(), f.backend.hidden)
        assertEquals(emptyMap(), f.backend.assigned)
        assertTrue(f.backend.picksTransparent)
        assertNotNull(f.controller.anchorOf("b"))
    }

    @Test
    fun isolatingReplacesTheEarlierIsolation() = sceneTest { f ->
        f.controller.load(model)
        f.controller.isolateNodes(listOf("a"), NodeVisibility.Hidden)
        with(f) { settle() }
        assertEquals(setOf(0, 2, 3), f.backend.hidden)
        f.controller.isolateNodes(listOf("b"), NodeVisibility.Hidden)
        with(f) { settle() }
        assertEquals(setOf(0, 1), f.backend.hidden)
        f.controller.isolateNodes(listOf("root"), NodeVisibility.Hidden)
        with(f) { settle() }
        assertEquals(emptySet(), f.backend.hidden)
    }

    @Test
    fun visibilitySetWhileLoadingIsKeptAndOlderIsNot() = sceneTest { f ->
        f.controller.load(model)
        f.controller.setNodesVisibility(listOf("a"), NodeVisibility.Hidden)
        f.backend.loadPolls = 3
        val loading = launch { f.controller.load(model) }
        runCurrent()
        f.controller.setNodesVisibility(listOf("b"), NodeVisibility.Hidden)
        loading.join()
        with(f) { settle() }
        assertEquals(setOf(2, 3), f.backend.hidden)
    }

    @Test
    fun ghostsWhatIsNotSelectedOnlyWhileThereIsASelection() = sceneTest { f ->
        f.controller.load(model)
        f.controller.ghostUnselected = true
        with(f) { settle() }
        assertEquals(emptySet(), f.backend.ghosted())

        f.controller.selectNode("b")
        with(f) { settle() }
        assertEquals(setOf(0, 1), f.backend.ghosted())
        // Otherwise, no other node could be tapped.
        assertTrue(f.backend.picksTransparent)

        f.controller.clearSelection()
        with(f) { settle() }
        assertEquals(emptyMap(), f.backend.assigned)
    }

    @Test
    fun tapsBuildUpAMultipleSelection() = sceneTest(
        SceneConfig(clickHighlight = ClickHighlight(Color.White)),
    ) { f ->
        f.controller.load(model)
        f.controller.isMultiSelection = true
        suspend fun tap(node: Int) {
            f.backend.pickResult = node
            f.controller.tap(0.5f, 0.5f)
            with(f) { settle() }
        }
        tap(1); tap(3); tap(2)
        assertEquals(listOf(1, 3, 2), f.controller.selectedNodes.map { it.index })
        assertEquals(2, f.controller.selectedNode?.index)
        tap(3)
        assertEquals(listOf(1, 2), f.controller.selectedNodes.map { it.index })
        assertEquals(setOf(1, 2), f.backend.assigned.keys.map { it.first }.toSet())
    }

    @Test
    fun framesSeveralNodesAtOnce() = sceneTest { f ->
        f.controller.load(model)
        f.controller.focusOn(listOf("a", "b", "unknown"))
        with(f) { settle() }
        // Nodes 1 to 3 sit at x = 1..3.
        assertEquals(Triple(2f, 0f, 0f), f.controller.getCurrentSceneConfig().camera.initialTarget)
        assertEquals(emptyList(), f.controller.selectedNodes)
    }

    @Test
    fun capturesOverTheBackgroundRetryingSkippedFrames() = sceneTest(SceneConfig(backgroundColor = Color.Red)) { f ->
        f.controller.load(model)
        f.backend.skipsCaptures = 2
        val images = List(2) { async { f.controller.captureImage() } }
        with(f) { settle() }
        images.forEach { assertEquals(1, assertNotNull(it.await()).width) }
        val cancelled = launch { f.controller.captureImage() }
        runCurrent()
        cancelled.cancel()
        with(f) { settle() }
    }

    @Test
    fun capturingGivesUpWithoutASurface() = sceneTest { f ->
        val image = async { f.controller.captureImage() }
        runCurrent()
        f.backend.hasSurface = false
        with(f) { settle() }
        assertNull(image.await())
        assertNull(f.controller.captureImage())
    }

    @Test
    fun theProjectionIsPartOfTheConfig() = sceneTest { f ->
        f.controller.load(model)
        f.controller.projection = CameraProjection.Orthographic
        assertEquals(CameraProjection.Orthographic, f.controller.getCurrentSceneConfig().camera.projection)
    }
}
