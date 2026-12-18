/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.patcher.runtime.jvm

import android.app.Application
import android.util.Log
import app.morphe.manager.BuildConfig
import app.morphe.manager.patcher.runtime.JvmUnavailableException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import app.morphe.manager.util.LOG_TAG
import app.morphe.manager.util.processAbi
import org.tukaani.xz.XZInputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.security.GeneralSecurityException
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * The JVM the app ships in its assets for patching, unpacked to storage the first time a run
 * needs it, since the JVM can only run from files.
 *
 * The runtime is unpacked once per runtime the app ships. The patcher host is part of the app's
 * own code and is unpacked once per install of the app. Both ship compressed with xz, which
 * takes a few seconds to undo on a phone. The image of the runtime, its lib/modules, ships once
 * for all ABIs, see [unpackImage].
 */
class JvmInstallation(private val app: Application) {
    /**
     * The ABI of the runtime this device gets, null where the app ships none for it. Matched to
     * the process rather than the device, as a 64 bit device can run the app as a 32 bit one and
     * an x86 device can run ARM code through translation, which the JVM cannot run under.
     */
    val abi: String? = app.processAbi()?.takeIf { it in BuildConfig.EMBEDDED_JVM_ABIS }

    val isAvailable get() = abi != null

    private val root = app.noBackupFilesDir.resolve(ROOT_DIR)

    // The AOT cache can always be made again, so it is kept with the app's cache, which clearing
    // the cache from the app info or the app's storage settings deletes, as Android may on its own
    private val aotDir = app.cacheDir.resolve(AOT_DIR)

    private val trustStore = root.resolve(TRUST_STORE)

    private val lock = Mutex()

    // Once per process, as the system's certificates rarely change
    private var trustStoreWritten = false

    /** The runtime and host ready to start, unpacked first if they are not yet. */
    suspend fun install(): Installed = lock.withLock {
        withContext(Dispatchers.IO) {
            val abi = abi ?: throw JvmUnavailableException(
                "No patcher JVM for ${app.processAbi() ?: "an unknown ABI"}"
            )

            try {
                val home = root.resolve("runtime-$abi-${BuildConfig.EMBEDDED_JVM_ID}")
                if (!home.isDirectory) unpackRuntime(abi, home)

                val hostJar = root.resolve("host-${BuildConfig.VERSION_CODE}-${BuildConfig.BUILD_ID}.jar")
                if (!hostJar.isFile) unpackHost(hostJar)

                if (!trustStoreWritten) writeTrustStore()

                val installed = Installed(home, hostJar, aotDir, trustStore.takeIf { it.isFile }, launcher())
                // Whatever an earlier version of the app unpacked or recorded is of no use to this one
                val keep = setOf(home, hostJar, trustStore)
                root.listFiles()?.filter { it !in keep }?.forEach { it.deleteRecursively() }
                val keepAot = installed.aotFiles.toSet()
                aotDir.listFiles()?.filter { it !in keepAot }?.forEach { it.deleteRecursively() }
                if (!aotDir.isDirectory && !aotDir.mkdirs()) throw IOException("Could not make $aotDir")

                installed
            } catch (e: IOException) {
                throw JvmUnavailableException("Could not unpack the patcher JVM", e)
            }
        }
    }

    /**
     * The launcher of the runtime, a native library of the app, which the system unpacked with the
     * app, the only files Android lets an app execute.
     */
    private fun launcher() = File(app.applicationInfo.nativeLibraryDir, BuildConfig.EMBEDDED_JVM_LAUNCHER_LIBRARY)
        .takeIf { it.isFile } ?: throw IOException("The app ships no ${BuildConfig.EMBEDDED_JVM_LAUNCHER_LIBRARY}")

    // Few patches download anything, so a run goes on without it, or with the one written before
    private fun writeTrustStore() {
        try {
            JvmTrustStore.write(
                JvmTrustStore.systemCertificates(),
                trustStore,
                staging = File(trustStore.path + STAGING_SUFFIX)
            )
            trustStoreWritten = true
        } catch (e: IOException) {
            Log.e(LOG_TAG, "Could not write the trust store of the patcher JVM", e)
        } catch (e: GeneralSecurityException) {
            Log.e(LOG_TAG, "Could not read the certificates of the system", e)
        }
    }

    // Unpacked beside the destination and renamed into place, so a half unpacked runtime left by
    // a process that died midway is never taken for a complete one
    private fun unpackRuntime(abi: String, home: File) {
        val staging = File(home.path + STAGING_SUFFIX).apply { deleteRecursively() }

        ZipInputStream(XZInputStream(app.assets.open("$ASSETS_DIR/$abi.zip.xz").buffered())).use { zip ->
            generateSequence { zip.nextEntry }.forEach { entry ->
                val target = staging.resolve(entry.name)
                if (!target.canonicalPath.startsWith(staging.canonicalPath + File.separator)) {
                    throw IOException("Runtime entry ${entry.name} points outside of it")
                }

                if (entry.isDirectory) {
                    target.mkdirs()
                } else {
                    target.parentFile?.mkdirs()
                    target.outputStream().use { zip.copyTo(it) }
                }
            }
        }

        unpackImage(abi, staging.resolve(IMAGE_PATH))

        if (!staging.renameTo(home)) throw IOException("Could not move the runtime into $home")
        Log.i(LOG_TAG, "Unpacked the patcher JVM for $abi")
    }

    // The app ships one image for all ABIs, and for each whose image differs the delta to it
    private fun unpackImage(abi: String, image: File) {
        image.parentFile?.mkdirs()
        val delta = "$abi$DELTA_SUFFIX"
        if (app.assets.list(ASSETS_DIR)?.contains(delta) != true) {
            unpackSharedImage(image)
            return
        }

        val base = File(image.path + BASE_SUFFIX)
        try {
            unpackSharedImage(base)
            RandomAccessFile(base, "r").use { baseImage ->
                XZInputStream(app.assets.open("$ASSETS_DIR/$delta").buffered()).use { input ->
                    image.outputStream().buffered().use { JvmImageDelta.apply(baseImage, input, it) }
                }
            }
        } finally {
            base.delete()
        }
    }

    private fun unpackSharedImage(target: File) {
        XZInputStream(app.assets.open("$ASSETS_DIR/$IMAGE_ASSET").buffered()).use { input ->
            target.outputStream().use { input.copyTo(it) }
        }
    }

    // The Android frameworks ARSCLib reads as resources are left out of the host by the build, as
    // the APK carries the very same files for patching inside the app. They are taken from it here.
    private fun unpackHost(hostJar: File) {
        val staging = File(hostJar.path + STAGING_SUFFIX)
        ZipOutputStream(staging.outputStream().buffered()).use { jar ->
            ZipInputStream(XZInputStream(app.assets.open("$ASSETS_DIR/$HOST_ARCHIVE").buffered())).use { host ->
                generateSequence { host.nextEntry }.filter { !it.isDirectory }.forEach { entry ->
                    jar.writeStored(entry.name, host.readBytes())
                }
            }

            ZipFile(app.applicationInfo.sourceDir).use { apk ->
                val frameworks = apk.entries().asSequence()
                    .filter { !it.isDirectory && it.name.startsWith(FRAMEWORKS_DIR) }
                    .toList()
                if (frameworks.isEmpty()) throw IOException("The app ships no Android frameworks for the patcher host")
                frameworks.forEach { entry -> jar.writeStored(entry.name, apk.getInputStream(entry).use { it.readBytes() }) }
            }
        }
        if (!staging.renameTo(hostJar)) throw IOException("Could not move the patcher host into $hostJar")
    }

    // Stored like the host ships, so the JVM reads its classes without inflating them
    private fun ZipOutputStream.writeStored(name: String, content: ByteArray) {
        putNextEntry(ZipEntry(name).apply {
            method = ZipEntry.STORED
            size = content.size.toLong()
            compressedSize = content.size.toLong()
            crc = CRC32().apply { update(content) }.value
        })
        write(content)
        closeEntry()
    }

    /**
     * @param aotDir Where the files of the AOT cache are kept, see [aotCache].
     * @param trustStore The certificates the JVM trusts, see [JvmTrustStore], null if they could not be written.
     * @param launcher The launcher of the runtime, see [command].
     */
    class Installed(
        val home: File,
        val hostJar: File,
        val aotDir: File,
        val trustStore: File?,
        private val launcher: File
    ) {
        /** The command that starts the JVM as a process of its own. */
        val command get() = listOf(launcher.path)

        /**
         * The environment the JVM starts with: the app's own, with the libraries of the runtime
         * where the dynamic linker looks first. Running from the app's native libraries, the
         * launcher finds the runtime from where it loaded libjli. Only the directory without the
         * VM goes there, as the launcher would otherwise start itself again to take it out, which
         * Android does not let it.
         */
        val environment get() = System.getenv() + (LIBRARY_PATH to home.resolve(LIBRARY_DIR).path)

        /**
         * The AOT cache of this runtime and host: the classes of a run loaded and linked, and its
         * profiles, so later runs start where it left off. It only fits the runtime and class path
         * it was made with, so it is named after both.
         */
        val aotCache get() = aotFile("aot")

        /** What a run recorded for [aotCache] to be made from. */
        val aotConfiguration get() = aotFile("aotconf")

        /** Where [aotCache] is written, renamed into place once complete. */
        val aotStaging get() = aotFile("aot$STAGING_SUFFIX")

        /** Why each attempt to make [aotCache] failed, one per line, so runs do not record for it over and over. */
        val aotFailed get() = aotFile("aotfailed")

        val aotFiles get() = listOf(aotCache, aotConfiguration, aotStaging, aotFailed)

        private fun aotFile(extension: String) =
            aotDir.resolve("${home.name}-${hostJar.nameWithoutExtension}.$extension")
    }

    private companion object {
        const val ROOT_DIR = "jvm"
        const val AOT_DIR = "jvm-aot"
        const val ASSETS_DIR = "jvm"
        const val HOST_ARCHIVE = "patcher-host.jar.xz"
        const val TRUST_STORE = "cacerts"
        const val STAGING_SUFFIX = ".staging"
        const val IMAGE_ASSET = "modules.xz"
        const val DELTA_SUFFIX = ".modules.delta.xz"
        const val IMAGE_PATH = "lib/modules"
        const val BASE_SUFFIX = ".base"
        const val FRAMEWORKS_DIR = "frameworks/"
        const val LIBRARY_PATH = "LD_LIBRARY_PATH"
        const val LIBRARY_DIR = "lib"
    }
}
