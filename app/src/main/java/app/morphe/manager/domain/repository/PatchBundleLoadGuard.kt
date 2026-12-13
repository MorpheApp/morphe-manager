/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.repository

import android.app.Application
import android.os.Build
import android.util.Log
import app.morphe.manager.BuildConfig
import app.morphe.manager.util.LOG_TAG
import java.io.File

/**
 * Keeps a patch bundle that cannot be read from taking the launch down with it.
 *
 * Reading a bundle runs its dex inside this process, so a fault in it arrives as a native signal
 * no catch block can reach: the process disappears without a stack trace and without naming the
 * bundle responsible. Both halves of this class exist for that failure mode, one to remove a known
 * cause and one to contain the rest.
 */
class PatchBundleLoadGuard(
    private val app: Application,
    private val bundlesDir: File,
) {
    private val dexCacheStamp = bundlesDir.resolve(DEX_CACHE_STAMP_FILE)
    private val ledgerFile = bundlesDir.resolve(LEDGER_FILE)

    // Guards the strike table and the ledger it is written to. Reads run outside it, so a reload
    // and a patcher run never wait on each other for the length of a dex load
    private val lock = Any()
    private val strikes = mutableMapOf<Int, Strike>()
    private var prepared = false

    /**
     * Settles the on-disk state left by earlier runs. Must run before the first bundle is read.
     */
    fun prepare() = synchronized(lock) {
        if (prepared) return@synchronized
        prepared = true

        strikes.putAll(readLedger())
        purgeDexCachesOfPreviousInstall()
        recordInterruptedLoads()
    }

    /**
     * Reads a bundle with [uid] attributed on disk, so a native death inside [load] is traced back
     * to it on the next launch. Throws [PatchBundleHeldBackException] once it has done so twice.
     */
    fun <T> read(uid: Int, patchesJar: File, load: () -> T): T {
        val stamp = stampOf(patchesJar)

        synchronized(lock) {
            val strike = strikes[uid]
            if (strike != null) {
                // An empty stamp means the file that died could not be told apart from this one,
                // so it holds this one back too; any other stamp that differs is a replaced bundle,
                // which ships a different dex and gets a cache of its own
                if (strike.stamp.isNotEmpty() && strike.stamp != stamp) {
                    strikes.remove(uid)
                    writeLedger()
                } else if (strike.count >= HELD_BACK_AFTER) {
                    throw PatchBundleHeldBackException(uid)
                }
            }
        }

        val marker = inFlightFileFor(uid)
        val marked = runCatching { marker.writeText(stamp) }
            .onFailure { Log.e(LOG_TAG, "Could not mark bundle $uid as loading", it) }
            .isSuccess
        if (!marked) {
            // Without its marker a death inside this read cannot be traced back to the bundle, so
            // leaving it uncounted would retry a crashing bundle on every launch. Count the
            // unmarked read itself and hold the bundle back once it reaches the limit
            val heldBack = synchronized(lock) {
                val previous = strikes[uid]?.takeIf { it.stamp == stamp }
                val count = (previous?.count ?: 0) + 1
                strikes[uid] = Strike(count, stamp)
                writeLedger()
                count >= HELD_BACK_AFTER
            }
            if (heldBack) throw PatchBundleHeldBackException(uid)
        }

        try {
            return load().also {
                synchronized(lock) {
                    if (strikes.remove(uid) != null) writeLedger()
                }
            }
        } finally {
            runCatching { marker.delete() }
        }
    }

    /**
     * Drops what is remembered about [uid], for a bundle that is being taken off disk.
     */
    fun forget(uid: Int) = synchronized(lock) {
        if (strikes.remove(uid) != null) writeLedger()
    }

    /**
     * Drops the dex caches built against an earlier install of the manager.
     *
     * Up to Android 10 the cache next to a bundle holds quickened bytecode, which carries vtable
     * indices of the manager's own classes. ART keeps reusing that cache after the manager is
     * replaced, so an updated manager calls through stale indices and dies on a signal. Later
     * runtimes dropped quickening and invalidate the cache on their own.
     */
    private fun purgeDexCachesOfPreviousInstall() {
        if (Build.VERSION.SDK_INT > Build.VERSION_CODES.Q) return

        val identity = installIdentity()
        if (runCatching { dexCacheStamp.readText() }.getOrNull() == identity) return

        var purged = true
        bundlesDir.listFiles()?.forEach { entry ->
            val oat = entry.resolve(DEX_CACHE_DIR)
            if (!oat.isDirectory) return@forEach
            if (oat.deleteRecursively()) {
                Log.d(LOG_TAG, "Dropped the stale dex cache of bundle ${entry.name}")
            } else {
                purged = false
                Log.w(LOG_TAG, "Could not drop the stale dex cache of bundle ${entry.name}")
            }
        }

        // Recording the identity while a stale cache survives would never retry the purge, so an
        // updated manager would keep calling through its vtable indices and dying on a signal
        if (!purged) return

        runCatching { dexCacheStamp.writeText(identity) }
            .onFailure { Log.e(LOG_TAG, "Could not record the dex cache identity", it) }
    }

    /**
     * Turns every read that never finished into a strike against the bundle it was reading.
     */
    private fun recordInterruptedLoads() {
        val markers = bundlesDir.listFiles { file -> file.name.startsWith(IN_FLIGHT_PREFIX) }
        markers?.forEach { marker ->
            val uid = marker.name.removePrefix(IN_FLIGHT_PREFIX).toIntOrNull()
            val stamp = runCatching { marker.readText() }.getOrNull()?.trim().orEmpty()
            runCatching { marker.delete() }
            if (uid == null) return@forEach

            // A marker can be left half-written by the death it records. Such a stamp matches no
            // file, so comparing it would reset the count on every death and never hold the bundle
            // back; an illegible stamp instead extends the previous strike, keeping its stamp, or
            // records an unattributed strike (empty stamp) where there is none yet
            val legible = STAMP.matches(stamp)
            val previous = strikes[uid]?.takeIf { !legible || it.stamp == stamp }
            val count = (previous?.count ?: 0) + 1
            strikes[uid] = Strike(count, if (legible) stamp else previous?.stamp.orEmpty())

            // A process can also die mid-read because the user swiped it away or the system
            // reclaimed it, so one interrupted read is not yet a verdict on the bundle
            Log.w(
                LOG_TAG,
                "Bundle $uid was being read when the previous process died ($count of $HELD_BACK_AFTER)"
            )
        }

        if (!markers.isNullOrEmpty()) writeLedger()
    }

    private fun readLedger(): Map<Int, Strike> {
        val lines = runCatching { ledgerFile.readLines() }.getOrNull() ?: return emptyMap()
        return lines.mapNotNull { line ->
            val parts = line.split('|')
            if (parts.size != 3) return@mapNotNull null
            val uid = parts[0].toIntOrNull() ?: return@mapNotNull null
            val count = parts[1].toIntOrNull() ?: return@mapNotNull null
            uid to Strike(count, parts[2])
        }.toMap()
    }

    private fun writeLedger() {
        runCatching {
            if (strikes.isEmpty()) {
                ledgerFile.delete()
                return@runCatching
            }

            ledgerFile.writeText(
                strikes.entries.joinToString("\n") { (uid, strike) ->
                    "$uid|${strike.count}|${strike.stamp}"
                }
            )
        }.onFailure { Log.e(LOG_TAG, "Could not record bundle read failures", it) }
    }

    private fun inFlightFileFor(uid: Int) = bundlesDir.resolve("$IN_FLIGHT_PREFIX$uid")

    /**
     * Identifies the installed manager the way ART does, by the APK it was loaded from.
     */
    private fun installIdentity() = "${BuildConfig.VERSION_CODE}|${app.applicationInfo.sourceDir}"

    /** Identifies the version of [patchesJar] on disk, which changes whenever the file is replaced. */
    fun stampOf(patchesJar: File) =
        runCatching { "${patchesJar.lastModified()}-${patchesJar.length()}" }.getOrDefault("unknown")

    private data class Strike(val count: Int, val stamp: String)

    private companion object {
        const val DEX_CACHE_DIR = "oat"
        const val DEX_CACHE_STAMP_FILE = "dex-cache-identity"
        const val IN_FLIGHT_PREFIX = "reading-"
        const val LEDGER_FILE = "read-failures"

        /** A [stampOf] value: the file's last-modified time and length joined by a dash. */
        val STAMP = Regex("""\d+-\d+""")

        /** Interrupted reads of the same file tolerated before the bundle is held back. */
        const val HELD_BACK_AFTER = 2
    }
}

/**
 * Thrown in place of reading a bundle that has already killed the process from the same file.
 */
class PatchBundleHeldBackException(val uid: Int) : Exception(
    "Bundle $uid killed the process while loading and will not be read again until it changes"
)
