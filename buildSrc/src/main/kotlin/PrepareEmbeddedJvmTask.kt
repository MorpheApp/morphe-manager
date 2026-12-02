/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ArchiveOperations
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.FileSystemOperations
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.Nested
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.TaskAction
import org.gradle.jvm.toolchain.JavaLauncher
import org.gradle.process.ExecOperations
import org.tukaani.xz.ARM64Options
import org.tukaani.xz.ARMOptions
import org.tukaani.xz.FilterOptions
import org.tukaani.xz.X86Options
import org.tukaani.xz.XZInputStream
import java.io.File
import javax.inject.Inject

/**
 * Turns a build of the JVM into the runtime the app ships for one ABI: the modules the patcher
 * needs linked into a new image, next to the native libraries and configuration of the build,
 * packed into one archive for the app's assets, see [writeXzArchive]. The image is left out of the
 * archive, as [EmbeddedJvmAssetsTask] ships the images of all ABIs as one.
 *
 * The build ships every module of the JDK as a jmod, most of which patching never touches. Its own
 * are linked rather than those of another JDK, as an Android build carries changes of its own in them.
 *
 * Android lets an app execute only the files it ships as native libraries, so the launcher of the
 * build goes into [nativeLibraries] under a library name, from where the app starts the JVM.
 */
@CacheableTask
abstract class PrepareEmbeddedJvmTask : DefaultTask() {
    @get:Input
    abstract val url: Property<String>

    @get:Input
    abstract val sha256: Property<String>

    /** The architecture of the build, as Termux names it, such as aarch64. */
    @get:Input
    abstract val arch: Property<String>

    /** Modules of the image. Whatever they require is linked in with them. */
    @get:Input
    abstract val modules: ListProperty<String>

    /** Files and directories taken from the build as they are, relative to its root. */
    @get:Input
    abstract val runtimeFiles: ListProperty<String>

    /** The ABI the app ships the launcher for. */
    @get:Input
    abstract val abi: Property<String>

    /** The name the launcher, bin/java of the build, ships under, a library name. */
    @get:Input
    abstract val launcherLibraryName: Property<String>

    /** The JDK whose tools link the image, which has to be of the same feature release. */
    @get:Nested
    abstract val jdk: Property<JavaLauncher>

    /** Where downloaded builds are kept between builds, as they rarely change. */
    @get:Internal
    abstract val downloadCache: DirectoryProperty

    @get:OutputFile
    abstract val outputArchive: RegularFileProperty

    /** The linked image, lib/modules of the runtime. */
    @get:OutputFile
    abstract val outputImage: RegularFileProperty

    /** The launcher laid out as a native library of the app, in a directory per ABI. */
    @get:OutputDirectory
    abstract val nativeLibraries: DirectoryProperty

    @get:Inject
    abstract val archives: ArchiveOperations

    @get:Inject
    abstract val fileSystem: FileSystemOperations

    @get:Inject
    abstract val exec: ExecOperations

    @TaskAction
    fun prepare() {
        val work = temporaryDir.apply {
            deleteRecursively()
            mkdirs()
        }
        val jdkBin = jdk.get().metadata.installationPath.asFile.resolve("bin")
        fun tool(name: String) = jdkBin.resolve(name).takeIf { it.exists() }?.path ?: jdkBin.resolve("$name.exe").path

        val build = unpack(downloadPinned(url.get(), sha256.get(), downloadCache.get().asFile, logger), work)

        val linked = work.resolve("linked")
        run(
            tool("jlink"),
            "--module-path", build.resolve("jmods").path,
            "--add-modules", modules.get().joinToString(","),
            "--strip-debug",
            "--no-header-files",
            "--no-man-pages",
            "--output", linked.path
        )

        // The license notices of every module the link took in, which the GPL has go with the binaries
        val legal = linkedModules(linked.resolve("release")).map { "legal/$it" }

        linked.resolve(IMAGE_PATH).copyTo(outputImage.get().asFile, overwrite = true)

        val image = work.resolve("image")
        fileSystem.copy {
            from(linked) { include("release") }
            from(build) { (runtimeFiles.get() + legal).forEach { include(it, "$it/**") } }
            into(image)
        }
        build.resolve(LAUNCHER_PATH).copyTo(
            nativeLibraries.get().asFile.apply { deleteRecursively() }.resolve("${abi.get()}/${launcherLibraryName.get()}")
        )
        writeXzArchive(
            outputArchive.get().asFile,
            image.walkTopDown().filter { it.isFile }.map { file ->
                file.relativeTo(image).invariantSeparatorsPath to { file.readBytes() }
            },
            bcjFor(arch.get())
        )
    }

    // The native libraries take up most of the archive. For 32-bit ARM, the ARM converter packs
    // the build tighter than the Thumb one.
    private fun bcjFor(arch: String): FilterOptions = when (arch) {
        "aarch64" -> ARM64Options()
        "arm" -> ARMOptions()
        "x86_64" -> X86Options()
        else -> throw GradleException("No branch converter for $arch")
    }

    /**
     * Unpacks [archive] into the work directory, returning the root of the build. A build may
     * keep everything in a directory named after it, which is then its root.
     */
    private fun unpack(archive: File, work: File): File {
        val destination = work.resolve("build")
        val tar = work.resolve("build.tar")
        XZInputStream(archive.inputStream().buffered()).use { input -> tar.outputStream().use { input.copyTo(it) } }
        fileSystem.copy {
            from(archives.tarTree(tar))
            into(destination)
        }
        tar.delete()
        return destination.listFiles()?.singleOrNull()?.takeIf { it.isDirectory && !destination.resolve(IMAGE_PATH).exists() }
            ?: destination
    }

    // The modules jlink resolved, required ones included, as it lists them in the image's release file
    private fun linkedModules(release: File): List<String> =
        release.readLines()
            .firstOrNull { it.startsWith(RELEASE_MODULES) }
            ?.removePrefix(RELEASE_MODULES)
            ?.trim('"')
            ?.split(' ')
            ?.filter { it.isNotBlank() }
            ?: throw GradleException("$release lists no modules")

    private fun run(vararg command: String) {
        exec.exec { commandLine(*command) }
    }

    private companion object {
        const val RELEASE_MODULES = "MODULES="
        const val IMAGE_PATH = "lib/modules"
        const val LAUNCHER_PATH = "bin/java"
    }
}
