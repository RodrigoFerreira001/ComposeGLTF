package dev.catbit.composegltf

import dev.catbit.composegltf.internal.NativeBridge
import dev.catbit.composegltf.internal.nativeLibraryPath
import org.junit.Assume.assumeTrue

/** Skips the test where there is no native library, unless the build was told that there has to be one. */
internal fun assumeEngine() {
    val exists = NativeBridge::class.java.getResource("/${nativeLibraryPath()}") != null
    check(exists || !System.getProperty("composegltf.requireEngine").toBoolean()) { "No ${nativeLibraryPath()}" }
    assumeTrue(exists)
}
