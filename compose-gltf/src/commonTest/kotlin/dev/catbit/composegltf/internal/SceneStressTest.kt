package dev.catbit.composegltf.internal

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.IntSize
import dev.catbit.composegltf.CameraConfig
import dev.catbit.composegltf.CameraProjection
import dev.catbit.composegltf.CameraView
import dev.catbit.composegltf.ClickHighlight
import dev.catbit.composegltf.ClipPlane
import dev.catbit.composegltf.NodeVisibility
import dev.catbit.composegltf.SceneConfig
import dev.catbit.composegltf.SceneLoadException
import dev.catbit.composegltf.SceneLoadState
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import androidx.compose.runtime.BroadcastFrameClock

/** Uses nobody would call reasonable. [FakeBackend] fails on leaks, double frees and redundant changes. */
@OptIn(ExperimentalCoroutinesApi::class)
class SceneStressTest {

    private class Fixture(private val scope: TestScope, config: SceneConfig) {
        val backend = FakeBackend()
        var frames = 0
        val controller = SceneController(config, scope.coroutineContext) { backend }
        private val clock = BroadcastFrameClock()
        private var time = 0L

        init {
            scope.backgroundScope.launch(clock) { controller.run() }
            controller.resize(IntSize(100, 50))
        }

        fun frame() {
            scope.runCurrent()
            time += 16_000_000
            clock.sendFrame(time)
            scope.runCurrent()
        }

        fun settle() {
            frames = 0
            scope.runCurrent()
            while (clock.hasAwaiters) {
                check(++frames < 1000) { "never settles" }
                frame()
            }
        }
    }

    private fun stress(config: SceneConfig = SceneConfig(), body: suspend TestScope.(Fixture) -> Unit) = runTest {
        val fixture = Fixture(this, config)
        fixture.settle()
        body(fixture)
    }

    /** A tree of [count] nodes named n0 to n9, over and over. */
    private fun tree(count: Int, parentOf: (Int) -> Int): ByteArray {
        val children = (1 until count).groupBy(parentOf)
        val nodes = (0 until count).joinToString(",") { node ->
            val own = children[node]?.joinToString(",", ""","children":[""", "]").orEmpty()
            """{"name":"n${node % 10}"$own}"""
        }
        return glb("""{"asset":{"version":"2.0"},"nodes":[$nodes]}""")
    }

    @Test
    fun anyOrderOfCallsLeavesNothingBehind() = stress(SceneConfig(clickHighlight = ClickHighlight(Color.White))) { f ->
        val random = Random(20261222)
        val models = listOf(tree(40) { (it - 1) / 3 }, tree(25) { it - 1 }, byteArrayOf(1, 2))
        val names = List(12) { "n$it" } + ""
        fun some() = List(random.nextInt(4)) { names.random(random) }
        val scene = f.controller
        val background = CoroutineScope(coroutineContext)

        repeat(6_000) {
            when (random.nextInt(24)) {
                0 -> { f.backend.loadPolls = random.nextInt(3); background.launch { scene.load(models.random(random)) } }
                1, 2 -> scene.paintNode(names.random(random), Color(random.nextInt()))
                3 -> scene.paintNodes(some().associateWith { Color(random.nextInt()) })
                4 -> scene.removePaint(names.random(random))
                5 -> scene.resetAllPaintings()
                6, 7 -> scene.setNodesVisibility(some(), NodeVisibility.entries.random(random))
                8 -> scene.isolateNodes(some(), NodeVisibility.entries.random(random))
                9 -> scene.resetVisibility()
                10 -> scene.ghostUnselected = random.nextBoolean()
                11 -> scene.isMultiSelection = random.nextBoolean()
                12 -> scene.selectNodes(some())
                13 -> scene.clearSelection()
                14 -> scene.focusOn(some())
                15 -> scene.lookFrom(CameraView.entries.random(random))
                16 -> scene.projection = CameraProjection.entries.random(random)
                17 -> scene.clipPlane = if (random.nextBoolean()) null else ClipPlane.above(random.nextFloat() * 9)
                18, 19 -> {
                    f.backend.pickResult = random.nextInt(45).takeIf { it < 40 }
                    scene.tap(random.nextFloat() * 2 - 0.5f, random.nextFloat() * 2 - 0.5f)
                }
                20 -> { f.backend.skipsCaptures = random.nextInt(3); background.launch { scene.captureImage() } }
                21 -> f.backend.hasSurface = random.nextInt(4) > 0
                22 -> scene.resize(IntSize(random.nextInt(2000), random.nextInt(2000)))
                23 -> scene.resetCamera()
            }
            if (random.nextInt(3) > 0) f.frame()
        }

        f.backend.hasSurface = true
        f.backend.loadPolls = 0
        f.controller.load(models[0])
        scene.paintNodes(names.associateWith { Color.Red })
        scene.selectNodes(names)
        f.settle()
        assertEquals(SceneLoadState.Loaded, scene.loadState)
        scene.resetAllPaintings()
        scene.clearSelection()
        scene.resetVisibility()
        f.settle()
        assertEquals(emptyMap(), f.backend.materials)
        assertEquals(emptyMap(), f.backend.assigned)
        assertEquals(emptySet(), f.backend.hidden)
        assertTrue(f.backend.picksTransparent)
    }

    @Test
    fun manyCallsBetweenFramesCostOnePass() = stress { f ->
        f.controller.load(tree(2_000) { 0 })
        f.settle()
        repeat(5_000) { f.controller.setNodesVisibility(listOf("n${it % 10}"), NodeVisibility.entries[it % 2 * 2]) }
        f.controller.setNodesVisibility(List(10) { "n$it" }, NodeVisibility.Visible)
        f.settle()
        assertEquals(0, f.backend.visibilityChanges)
        val rendered = f.backend.renderedFrames
        f.controller.resetVisibility()
        f.controller.isolateNodes(listOf("n0"))
        f.controller.resetVisibility()
        f.settle()
        assertEquals(rendered, f.backend.renderedFrames, "nothing looks different")
    }

    @Test
    fun hierarchiesMayBeAsDeepAsTheyLike() = stress { f ->
        f.controller.load(tree(20_000) { it - 1 })
        f.controller.setNodesVisibility(listOf("n0"), NodeVisibility.Hidden)
        f.settle()
        assertEquals(20_000, f.backend.hidden.size)
        f.controller.isolateNodes(listOf("n5"))
        f.settle()
        f.controller.resetVisibility()
        f.settle()
        assertEquals(0, f.backend.hidden.size)
    }

    @Test
    fun modelsWithNothingToSeeStillWork() = stress { f ->
        val inverted = Bounds(Vec3(0f, 0f, 0f), Vec3(-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE))
        val broken = Bounds(Vec3(Float.NaN, 0f, 0f), Vec3(1f, 1f, 1f))
        for (bounds in listOf(inverted, broken)) {
            f.backend.bounds = bounds
            f.controller.load(tree(3) { 0 })
            f.settle()
            assertEquals(SceneLoadState.Loaded, f.controller.loadState)
            assertNull(f.controller.modelBounds)
            assertTrue(f.controller.getCurrentSceneConfig().camera.initialRadius!! > 0f)
        }
        // A single point.
        f.backend.bounds = Bounds(Vec3(5f, 5f, 5f), Vec3(0f, 0f, 0f))
        f.controller.load(tree(3) { 0 })
        CameraView.entries.forEach(f.controller::lookFrom)
        f.settle()
        f.controller.getCurrentSceneConfig().camera.run {
            assertTrue(initialRadius!! > 0f)
            assertEquals(Triple(5f, 5f, 5f), initialTarget)
        }
    }

    @Test
    fun camerasNeverGetMatricesTheEngineRefuses() {
        val sizes = listOf(1e-6f, 1f, 1e6f)
        for (size in sizes) for (aspect in listOf(1e-3f, 1f, 1e3f)) for (projection in CameraProjection.entries) {
            for (radius in listOf(null, 0f, -5f, Float.NaN, size * 1e-3f, size * 1e3f)) {
                val camera = OrbitCamera(CameraConfig(initialRadius = radius, projection = projection))
                camera.frameModel(Bounds(Vec3(size, 0f, 0f), Vec3(size, size, size)))
                camera.aspect = aspect
                fun check(what: String) {
                    val state = "$what, size $size, aspect $aspect, radius $radius, $projection"
                    assertTrue(camera.near > 0 && camera.far > camera.near && camera.far.isFinite(), "$state: ${camera.near}..${camera.far}")
                    assertTrue(camera.projectionOf().toMatrix().all { it.isFinite() }, state)
                }
                check("start")
                for (plane in listOf(ClipPlane.above(size), ClipPlane.below(0f), ClipPlane(camera.eye().toTriple(), camera.forward().toTriple()))) {
                    camera.clipPlane = plane
                    check("$plane")
                }
                repeat(50) { camera.zoom(3f) }
                check("closest")
                repeat(50) { camera.zoom(0.3f) }
                check("farthest")
            }
        }
    }

    @Test
    fun clipPlanesNeedADirectionAndAPlace() {
        val origin = Triple(0f, 0f, 0f)
        for (normal in listOf(origin, Triple(-0f, 0f, -0f), Triple(Float.NaN, 1f, 0f), Triple(0f, Float.POSITIVE_INFINITY, 0f))) {
            assertFailsWith<IllegalArgumentException>("$normal") { ClipPlane(origin, normal) }
        }
        assertFailsWith<IllegalArgumentException> { ClipPlane.above(Float.NaN) }
    }

    @Test
    fun unspecifiedColorsAreNoPaint() = stress { f ->
        f.controller.load(tree(5) { 0 })
        f.controller.paintNode("n1", Color.Red)
        f.settle()
        f.controller.paintNode("n1", Color.Unspecified)
        f.controller.paintNodes(mapOf("n2" to Color.Unspecified))
        f.settle()
        assertEquals(emptyMap(), f.backend.materials)
    }

    @Test
    fun capturesAreAnsweredEvenIfTheCameraNeverStops() = stress { f ->
        f.controller.load(tree(5) { 0 })
        f.settle()
        val done = mutableListOf<Any?>()
        val jobs = List(50) { launch { done += f.controller.captureImage() } }
        repeat(100) { f.controller.moveCamera { rotate(0.01f, 0f) }; f.frame() }
        jobs.forEach { it.join() }
        assertEquals(50, done.filterNotNull().size)
    }

    @Test
    fun capturingWhileDisposingAnswersNull() = stress { f ->
        val done = mutableListOf<Any?>()
        // Asks again as soon as it is answered, which happens while the others still are being answered.
        val jobs = List(5) { launch { repeat(3) { done += f.controller.captureImage() } } }
        runCurrent()
        f.controller.dispose()
        jobs.forEach { it.join() }
        assertEquals(List<Any?>(15) { null }, done)
    }

    @Test
    fun refusesFilesThatWouldCrashTheEngine() = runTest {
        fun file(rest: String, nodes: String = """[{"mesh":0}]""") = glb("""{"asset":{"version":"2.0"},"nodes":$nodes$rest}""", ByteArray(48))
        val view = ""","buffers":[{"byteLength":48}],"bufferViews":[{"buffer":0,"byteLength":48}]"""
        val bad = mapOf(
            "cycle" to file("", """[{"name":"a","children":[1]},{"name":"b","children":[0]}]"""),
            "own child" to file("", """[{"name":"a","children":[0]}]"""),
            "missing child" to file("", """[{"children":[7]}]"""),
            "two parents" to file("", """[{"children":[2]},{"children":[2]},{}]"""),
            "view past the chunk" to file(""","buffers":[{"byteLength":9999}],"bufferViews":[{"buffer":0,"byteLength":9999}]"""),
            "negative offset" to file(""","buffers":[{"byteLength":48}],"bufferViews":[{"buffer":0,"byteOffset":-4,"byteLength":8}]"""),
            "missing buffer" to file(""","bufferViews":[{"buffer":3,"byteLength":8}]"""),
            "too many vertices" to file("""$view,"accessors":[{"bufferView":0,"componentType":5126,"count":5,"type":"VEC3"}]"""),
            "endless vertices" to file("""$view,"accessors":[{"bufferView":0,"componentType":5126,"count":9223372036854775807,"type":"VEC3"}]"""),
            "unknown type" to file("""$view,"accessors":[{"bufferView":0,"componentType":1,"count":1,"type":"VEC3"}]"""),
            "missing view" to file(""","accessors":[{"bufferView":9,"componentType":5126,"count":1,"type":"VEC3"}]"""),
        )
        bad.forEach { (what, data) -> assertFailsWith<SceneLoadException>(what) { GlbDocument.parse(data) } }
        GlbDocument.parse(file("""$view,"accessors":[{"bufferView":0,"componentType":5126,"count":4,"type":"VEC3"}]"""))
    }
}
