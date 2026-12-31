package dev.catbit.composegltf.internal

import dev.catbit.composegltf.SceneConfig
import dev.catbit.composegltf.assumeEngine
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.test.Test

class ManyEnginesTest {

    init {
        assumeEngine()
    }

    /**
     * On Linux, the threads of the engine used to end the process if they started after it was created, which
     * takes a busy machine. See createEngine in scene_bridge.cpp.
     */
    @Test
    fun enginesStartOnABusyMachine() {
        val isDone = AtomicBoolean()
        val load = List(Runtime.getRuntime().availableProcessors() * 2) {
            thread(isDaemon = true) { while (!isDone.get()) Thread.onSpinWait() }
        }
        try {
            repeat(20) { DesktopRenderBackend(SceneConfig()).dispose() }
        } finally {
            isDone.set(true)
            load.forEach { it.join() }
        }
    }
}
