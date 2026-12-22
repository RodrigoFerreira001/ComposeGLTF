package dev.catbit.composegltf.internal

import dev.catbit.composegltf.SceneConfig
import dev.catbit.composegltf.assumeEngine
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertSame

class UiThreadTest {

    init {
        assumeEngine()
    }

    private fun <T> onUiThread(action: () -> T): T {
        var result: Result<T>? = null
        SwingUtilities.invokeAndWait { result = runCatching(action) }
        return result!!.getOrThrow()
    }

    /** AWT replaces its thread after a second without windows, and the engine aborts when called from another. */
    @Test
    fun theUiThreadOutlivesAPeriodWithoutWindows() {
        val (backend, thread) = onUiThread { DesktopRenderBackend(SceneConfig()) to Thread.currentThread() }
        Thread.sleep(3_500)
        try {
            assertSame(thread, onUiThread { Thread.currentThread() })
        } finally {
            if (thread.isAlive) onUiThread { backend.dispose() }
        }
    }
}
