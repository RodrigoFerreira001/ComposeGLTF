import java.io.ByteArrayOutputStream
import java.net.URI
import java.security.MessageDigest
import java.util.Properties
import javax.inject.Inject
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.api.tasks.testing.logging.TestLogEvent
import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget
import org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeSimulatorTest

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidMultiplatformLibrary)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.dokka)
    alias(libs.plugins.vanniktech.mavenPublish)
}

mavenPublishing {
    publishToMavenCentral()
    signAllPublications()

    coordinates(
        groupId = "dev.catbit",
        artifactId = "compose-gltf",
        version = libs.versions.composeGltf.get()
    )

    pom {
        name = "ComposeGLTF"
        description = "Interactive 3D model viewer for Compose Multiplatform. Loads glTF and GLB files and renders them with Google Filament."
        url = "https://github.com/RodrigoFerreira001/ComposeGLTF"

        licenses {
            license {
                name = "Apache License 2.0"
                url = "https://www.apache.org/licenses/LICENSE-2.0"
            }
        }

        developers {
            developer {
                id = "RodrigoFerreira001"
                name = "Rodrigo Ferreira"
                url = "https://github.com/RodrigoFerreira001"
            }
        }

        scm {
            url = "https://github.com/RodrigoFerreira001/ComposeGLTF"
            connection = "scm:git:git://github.com/RodrigoFerreira001/ComposeGLTF.git"
            developerConnection = "scm:git:ssh://git@github.com/RodrigoFerreira001/ComposeGLTF.git"
        }
    }
}

// region API reference

dokka {
    moduleName = "ComposeGLTF"
    moduleVersion = libs.versions.composeGltf
    dokkaPublications.html {
        // Everything public has to be documented.
        failOnWarning = true
    }
    dokkaSourceSets.configureEach {
        // The API is all in common code. The others would only repeat it.
        suppress = name != "commonMain"
        reportUndocumented = true
        includes.from("Module.md")
        sourceLink {
            localDirectory = file("src")
            remoteUrl("https://github.com/RodrigoFerreira001/ComposeGLTF/tree/main/compose-gltf/src")
            remoteLineSuffix = "#L"
        }
    }
    pluginsConfiguration.html {
        footerMessage = "ComposeGLTF is under the Apache License 2.0"
        homepageLink = "https://rodrigoferreira001.github.io/ComposeGLTF/"
    }
}

// endregion

// region Filament binaries

/** Downloads a file and refuses it unless its content is the expected one. */
@CacheableTask
abstract class DownloadTask : DefaultTask() {
    @get:Input abstract val url: Property<String>
    @get:Input abstract val sha256: Property<String>
    @get:OutputFile abstract val destination: RegularFileProperty

    @TaskAction
    fun download() {
        val file = destination.get().asFile
        URI(url.get()).toURL().openStream().use { input -> file.outputStream().use(input::copyTo) }

        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            generateSequence { input.read(buffer).takeIf { it >= 0 } }.forEach { digest.update(buffer, 0, it) }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (actual != sha256.get()) {
            file.delete()
            throw GradleException("Checksum mismatch for ${url.get()}: expected ${sha256.get()}, got $actual")
        }
    }
}

val filamentVersion = libs.versions.filament.get()

// Update together with the version in gradle/libs.versions.toml.
val filamentChecksums = mapOf(
    "mac" to "7e2b8e2994321b5d3b0bccdda72aec64851de95566cdb64409fc6288d79eaf61",
    "ios" to "77ab0de0273976594bd43fecfd66b97fb93186e26748705eec89cce48f3df3c0",
    "web" to "2464726b62cdd5093d91e41a663ca84a24d5b218be4a13d3cee1376a25fa8aae",
    "linux" to "3812b82ed832a151c4011e3d18c5368e1572633a745fee1e06caea3ff08e1230",
    "arm-linux" to "329cd4add8e5c7a1991fa1917155e7c37a996351804b6f3b8a27a9b1a192b7f7",
    "windows" to "acf6c7fe79226235b82bdfdcd507bffb3c0ef1ee807426085b1e646c03f8a8b3",
)

fun String.toTaskSuffix() = split('-').joinToString("") { it.replaceFirstChar(Char::uppercase) }

/** Registers the tasks that fetch and unpack a Filament release, returning the unpacking one. */
fun registerFilament(platform: String): TaskProvider<Sync> {
    val suffix = platform.toTaskSuffix()
    val download = tasks.register<DownloadTask>("downloadFilament$suffix") {
        url = "https://github.com/google/filament/releases/download/v$filamentVersion/" +
            "filament-v$filamentVersion-$platform.tgz"
        sha256 = filamentChecksums.getValue(platform)
        destination = layout.buildDirectory.file("filament/filament-v$filamentVersion-$platform.tgz")
    }
    return tasks.register<Sync>("unpackFilament$suffix") {
        from(tarTree(download.flatMap { it.destination }))
        // The archive for Windows is the only one without a folder for everything.
        into(layout.buildDirectory.dir("filament/$platform" + if (platform == "windows") "/filament" else ""))
        exclude("**/bin/**", "**/docs/**")
        // Windows comes with every flavor of the C runtime. The bridge links the static one.
        exclude("**/md/**", "**/mdd/**", "**/mtd/**")
    }
}

// endregion

// region Native bridge

/** The Filament libraries gltfio needs. Order matters to linkers that resolve symbols in one pass. */
val filamentLibraries = listOf(
    "gltfio_core", "filament", "backend", "filabridge", "filaflat", "uberarchive", "uberzlib",
    "ktxreader", "image", "basis_transcoder", "dracodec", "meshoptimizer", "mikktspace", "geometry",
    "ibl-lite", "smol-v", "shaders", "stb", "utils", "abseil", "zstd", "perfetto",
)

/** Compiles the C++ bridge and packs it, along with the Filament libraries, into one library. */
abstract class BuildBridgeTask : DefaultTask() {
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val sources: ConfigurableFileCollection
    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) abstract val filament: DirectoryProperty
    @get:Internal abstract val libraries: ListProperty<File>
    @get:Input abstract val includeDirs: ListProperty<String>
    @get:OutputFile abstract val output: RegularFileProperty
    @get:Inject abstract val exec: ExecOperations

    @TaskAction
    fun build() {
        val includes = listOf(filament.get().asFile.resolve("filament/include").path) + includeDirs.get()
        val objects = sources.files.filter { it.extension == "cpp" }.map { source ->
            temporaryDir.resolve("${source.nameWithoutExtension}.o").path.also { compile(source.path, includes, it) }
        }
        link(objects, libraries.get().map { it.path }, output.get().asFile.path)
    }

    protected abstract fun compile(source: String, includes: List<String>, output: String)
    protected abstract fun link(objects: List<String>, archives: List<String>, output: String)

    protected fun run(command: List<String>) {
        exec.exec { commandLine(command) }
    }

    protected fun clangFlags(includes: List<String>) = listOf(
        "-std=c++20", "-O2", "-fno-exceptions", "-fno-rtti", "-fvisibility=hidden",
        "-Wall", "-Wno-nullability-completeness", "-Wno-unknown-pragmas",
    ) + includes.map { "-I$it" }
}

/** With Xcode: a dynamic library for macOS, or a static one, linked by the app, for iOS. */
abstract class BuildAppleBridgeTask : BuildBridgeTask() {
    @get:Input abstract val sdk: Property<String>
    @get:Input abstract val targetTriple: Property<String>
    @get:Input abstract val shared: Property<Boolean>

    override fun compile(source: String, includes: List<String>, output: String) =
        xcrun(listOf("clang++", "-c", source, "-o", output, "-target", targetTriple.get()) + clangFlags(includes))

    override fun link(objects: List<String>, archives: List<String>, output: String) = if (shared.get()) {
        val frameworks = listOf("Metal", "QuartzCore", "CoreVideo", "Cocoa", "IOKit", "IOSurface")
        xcrun(
            listOf("clang++", "-dynamiclib", "-target", targetTriple.get(), "-Wl,-dead_strip", "-o", output) +
                objects + archives + frameworks.flatMap { listOf("-framework", it) }
        )
    } else {
        xcrun(listOf("libtool", "-static", "-arch_only", "arm64", "-no_warning_for_no_symbols", "-o", output) + objects + archives)
    }

    private fun xcrun(command: List<String>) = run(listOf("xcrun", "--sdk", sdk.get()) + command)
}

/** With clang and libc++, which is what Filament is built with. It gets linked in, so that apps do not need it. */
abstract class BuildLinuxBridgeTask : BuildBridgeTask() {
    override fun compile(source: String, includes: List<String>, output: String) =
        run(listOf("clang++", "-c", source, "-o", output, "-fPIC", "-stdlib=libc++", "-ffunction-sections") + clangFlags(includes))

    override fun link(objects: List<String>, archives: List<String>, output: String) = run(
        listOf("clang++", "-shared", "-o", output, "-nostdlib++", "-static-libgcc") +
            listOf("-Wl,--gc-sections", "-Wl,--exclude-libs,ALL", "-Wl,-z,defs", "-Wl,-s") +
            objects + webGpuStubs(archives) + listOf("-Wl,--wrap=fmod", "-Wl,--wrap=fmodf", "-Wl,--start-group") + archives + listOf("-l:libc++.a", "-l:libc++abi.a", "-Wl,--end-group") +
            listOf("-lpthread", "-ldl", "-lm")
    )

    /**
     * Here Filament comes with its WebGPU backend, which nothing chooses. It needs Xlib and Dawn,
     * several times larger than everything else, so it gets functions that do nothing but crash instead.
     */
    private fun webGpuStubs(archives: List<String>): String {
        val symbols = ByteArrayOutputStream().also { out ->
            exec.exec {
                commandLine("nm", "-u", archives.first { it.endsWith("/libbackend.a") })
                standardOutput = out
            }
        }
        val functions = Regex("""\b(wgpu\w+|XGetWindowAttributes)""").findAll(symbols.toString()).map { it.value }.toSortedSet()
        val source = temporaryDir.resolve("webgpu_stubs.cpp")
        source.writeText(functions.joinToString("\n") { "extern \"C\" void $it() { __builtin_trap(); }" })
        return temporaryDir.resolve("webgpu_stubs.o").path.also { compile(source.path, emptyList(), it) }
    }
}

/** With MSVC, whose environment has to be set up already. The C runtime gets linked in. */
abstract class BuildWindowsBridgeTask : BuildBridgeTask() {
    override fun compile(source: String, includes: List<String>, output: String) = run(
        listOf("cl", "/nologo", "/c", source, "/Fo$output", "/std:c++20", "/O2", "/MT", "/GR-", "/EHsc", "/utf-8", "/bigobj") +
            listOf("/DWIN32", "/DNOMINMAX", "/D_USE_MATH_DEFINES", "/Zc:__cplusplus") + includes.map { "/I$it" }
    )

    override fun link(objects: List<String>, archives: List<String>, output: String) = run(
        listOf("cl", "/nologo", "/LD", "/MT") + objects + archives +
            listOf("opengl32", "gdi32", "user32", "shell32", "shlwapi", "advapi32", "ole32").map { "$it.lib" } +
            listOf("/Fe:$output", "/link", "/OPT:REF", "/OPT:ICF", "/IMPLIB:${temporaryDir.resolve("bridge.lib")}")
    )
}

val bridgeSources = layout.projectDirectory.dir("native")
val hostOs = providers.systemProperty("os.name").get()
val hostArch = providers.systemProperty("os.arch").get()

/** A system the desktop library runs on. [id] and [library] are where NativeBridge.kt looks for it. */
class DesktopSystem(val id: String, val library: String, val filament: String, val libraryDir: String) {
    val isWindows = id.startsWith("windows")
    val isMac = id.startsWith("macos")
}

val desktopSystems = listOf(
    DesktopSystem("macos-arm64", "libcomposegltf.dylib", "mac", "arm64"),
    DesktopSystem("linux-x64", "libcomposegltf.so", "linux", "x86_64"),
    DesktopSystem("linux-arm64", "libcomposegltf.so", "arm-linux", "aarch64"),
    DesktopSystem("windows-x64", "composegltf.dll", "windows", "x86_64/mt"),
)

val hostSystem = desktopSystems.find { system ->
    val os = when {
        hostOs == "Mac OS X" -> "macos"
        hostOs.startsWith("Windows") -> "windows"
        else -> "linux"
    }
    system.id == os + if (hostArch == "aarch64") "-arm64" else "-x64"
}

fun BuildBridgeTask.configureDesktop(system: DesktopSystem, unpack: TaskProvider<Sync>) {
    dependsOn(unpack)
    sources.from(listOf("scene_bridge.cpp", "scene_bridge_jni.cpp", "scene_bridge.h").map(bridgeSources::file))
    filament = layout.dir(unpack.map { if (system.isWindows) it.destinationDir.parentFile else it.destinationDir })
    libraries = (filamentLibraries + listOf("bluegl", "bluevk")).map { name ->
        val file = if (system.isWindows) "$name.lib" else "lib$name.a"
        layout.buildDirectory.file("filament/${system.filament}/filament/lib/${system.libraryDir}/$file").get().asFile
    }
    val javaHome = providers.systemProperty("java.home").get()
    val jniPlatform = if (system.isMac) "darwin" else if (system.isWindows) "win32" else "linux"
    includeDirs = listOf("$javaHome/include", "$javaHome/include/$jniPlatform")
    output = layout.buildDirectory.file("bridge/desktop/native/${system.id}/${system.library}")
}

/** Builds the desktop library for the system Gradle is running on. There is no cross compilation. */
val buildDesktopBridge = hostSystem?.let { system ->
    val unpack = registerFilament(system.filament)
    when {
        system.isMac -> tasks.register<BuildAppleBridgeTask>("buildDesktopBridge") {
            configureDesktop(system, unpack)
            sdk = "macosx"
            targetTriple = "arm64-apple-macos11.0"
            shared = true
        }
        system.isWindows -> tasks.register<BuildWindowsBridgeTask>("buildDesktopBridge") { configureDesktop(system, unpack) }
        else -> tasks.register<BuildLinuxBridgeTask>("buildDesktopBridge") {
            configureDesktop(system, unpack)
            sources.from(bridgeSources.file("glibc_compat.cpp"))
        }
    }
}

// The libraries for every system are built by .github/workflows/natives.yml, which publishes them as
// a release of the repository. natives.properties pins the one in use.
val natives = Properties().apply { bridgeSources.file("natives.properties").asFile.inputStream().use(::load) }

/** Changes along with anything that goes into the libraries: the bridge's sources and Filament's version. */
val bridgeFingerprint = MessageDigest.getInstance("SHA-256").run {
    update(filamentVersion.toByteArray())
    listOf("scene_bridge.cpp", "scene_bridge_jni.cpp", "scene_bridge.h", "glibc_compat.cpp").forEach {
        // Git may check files out with other line endings on Windows.
        update(bridgeSources.file(it).asFile.readText().replace("\r\n", "\n").toByteArray())
    }
    digest().joinToString("") { "%02x".format(it) }
}

val isBuildingBridge = providers.gradleProperty("composegltf.buildBridge").isPresent
if (!isBuildingBridge && natives["fingerprint"] != bridgeFingerprint) {
    logger.warn(
        "The native bridge has changed since the desktop libraries were published. Use " +
            "-Pcomposegltf.buildBridge to build it for this system, and see CONTRIBUTING.md to publish it."
    )
}

val bridgeDownloads = desktopSystems
    .filter { natives.getProperty(it.id) != null && !(isBuildingBridge && it == hostSystem) }
    .associateWith { system ->
        val release = natives.getProperty("release")
        tasks.register<DownloadTask>("downloadBridge${system.id.toTaskSuffix()}") {
            url = "https://github.com/RodrigoFerreira001/ComposeGLTF/releases/download/$release/${system.id}-${system.library}"
            sha256 = natives.getProperty(system.id)
            destination = layout.buildDirectory.file("bridge/$release/${system.id}/${system.library}")
        }
    }

val desktopLibraries = tasks.register<Sync>("prepareDesktopLibraries") {
    into(layout.buildDirectory.dir("desktopLibraries"))
    bridgeDownloads.forEach { (system, download) ->
        from(download.map { it.destination }) { into("native/${system.id}") }
    }
    if (isBuildingBridge) from(buildDesktopBridge!!) { into("native/${hostSystem!!.id}") }
}

// What is on Maven Central cannot be replaced, so it has to work on every system.
tasks.withType<PublishToMavenRepository>().configureEach {
    val isComplete = !isBuildingBridge && natives["fingerprint"] == bridgeFingerprint &&
        desktopSystems.all { natives.getProperty(it.id) != null }
    doFirst { check(isComplete) { "natives.properties must have the current library of every system. See CONTRIBUTING.md." } }
}

tasks.register("printBridgeFingerprint") {
    val fingerprint = bridgeFingerprint
    doLast { println(fingerprint) }
}

// endregion

// region Web runtime

val unpackFilamentWeb = registerFilament("web")

// Shipped as Compose resources, which are the only files that reach the apps using this library.
val webResources = tasks.register<Sync>("prepareWebResources") {
    from("src/webMain/composeResources")
    from(unpackFilamentWeb) {
        include("filament.js", "filament.wasm")
        into("files/filament")
    }
    into(layout.buildDirectory.dir("webResources"))
}

compose.resources {
    generateResClass = always
    packageOfResClass = "dev.catbit.composegltf.resources"
    customDirectory("webMain", layout.dir(webResources.map { it.destinationDir }))
}

// endregion

kotlin {
    listOf(
        iosArm64() to Triple("iphoneos", "arm64-apple-ios15.0", "ios-arm64"),
        iosSimulatorArm64() to Triple("iphonesimulator", "arm64-apple-ios15.0-simulator", "ios-arm64_x86_64-simulator"),
    ).let { targets ->
        if (hostOs != "Mac OS X") return@let
        val unpackIos = registerFilament("ios")
        targets.forEach { (target, apple) -> target.bridge(unpackIos, apple) }
    }

    jvm {
        compilerOptions { jvmTarget = JvmTarget.JVM_11 }
    }
    js { browser() }
    @OptIn(ExperimentalWasmDsl::class)
    wasmJs { browser() }

    android {
        namespace = "dev.catbit.composegltf"
        compileSdk {
            version = release(libs.versions.android.compileSdk.get().toInt()) {
                minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt()
            }
        }
        minSdk = libs.versions.android.minSdk.get().toInt()
        compilerOptions { jvmTarget = JvmTarget.JVM_11 }
    }

    applyDefaultHierarchyTemplate {
        common {
            // Where Compose draws with Skia itself, which is everywhere but on Android.
            group("skiko") {
                withJvm()
                withIos()
                withJs()
                withWasmJs()
            }
        }
    }

    compilerOptions { freeCompilerArgs.add("-Xexpect-actual-classes") }

    sourceSets {
        all { languageSettings.optIn("androidx.compose.ui.ExperimentalComposeUiApi") }
        commonMain.dependencies {
            api(libs.compose.runtime)
            api(libs.compose.ui)
            implementation(libs.compose.foundation)
            implementation(libs.compose.components.resources)
            implementation(libs.kotlinx.coroutinesCore)
            implementation(libs.kotlinx.serializationJson)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutinesTest)
        }
        androidMain.dependencies {
            implementation(libs.filament.android)
            implementation(libs.filament.gltfio)
        }
        jvmMain { resources.srcDir(desktopLibraries) }
        jvmTest.dependencies {
            implementation(compose.desktop.currentOs)
            implementation(libs.compose.uiTest)
        }
    }
}

fun KotlinNativeTarget.bridge(unpackIos: TaskProvider<Sync>, apple: Triple<String, String, String>) {
    val (appleSdk, triple, slice) = apple
    val suffix = targetName.replaceFirstChar(Char::uppercase)
    val directory = layout.buildDirectory.dir("bridge/$targetName")
    val build = tasks.register<BuildAppleBridgeTask>("buildBridge$suffix") {
        dependsOn(unpackIos)
        sources.from(listOf("scene_bridge.cpp", "scene_bridge.h").map(bridgeSources::file))
        filament = layout.dir(unpackIos.map { it.destinationDir })
        libraries = filamentLibraries.map { name ->
            layout.buildDirectory.file("filament/ios/filament/lib/lib$name.xcframework/$slice/lib$name.a").get().asFile
        }
        sdk = appleSdk
        targetTriple = triple
        shared = false
        includeDirs = emptyList()
        output = directory.map { it.file("libcomposegltf.a") }
    }
    compilations.getByName("main").cinterops.create("bridge") {
        definitionFile = layout.projectDirectory.file("native/bridge.def")
        includeDirs(bridgeSources)
        extraOpts("-libraryPath", directory.get().asFile.path)
        tasks.named(interopProcessingTaskName) {
            dependsOn(build)
            inputs.files(build)
        }
    }
}

// Tests that draw need a simulator that is already booted: see IosRenderTest.
providers.gradleProperty("composegltf.iosDevice").orNull?.let { booted ->
    tasks.withType<KotlinNativeSimulatorTest>().configureEach {
        device = booted
        standalone = false
    }
}

tasks.withType<Test>().configureEach {
    // The node contract is checked against a real model: one of the sample's.
    systemProperty("composegltf.testModel", rootProject.file("sample/shared/src/commonMain/composeResources/files/models/steel_hall.glb").path)
    // Nothing here needs a window. With one, macOS asks whether to reopen it after a crash, and waits.
    systemProperty("java.awt.headless", "true")
    // Set where tests that draw have to run, instead of being skipped for lack of a native library.
    systemProperty("composegltf.requireEngine", isBuildingBridge)
    maxHeapSize = "2g"
    testLogging {
        showStandardStreams = true
        exceptionFormat = TestExceptionFormat.FULL
        // Tells which test was running when the engine aborts, which takes the whole process with it.
        if (System.getenv("CI") != null) events(TestLogEvent.STARTED, TestLogEvent.FAILED)
    }
}
