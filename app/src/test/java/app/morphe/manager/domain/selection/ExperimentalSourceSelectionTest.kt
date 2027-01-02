/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.selection

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.morphe.manager.data.room.AppDatabase
import app.morphe.manager.data.room.bundles.PatchBundleEntity
import app.morphe.manager.data.room.bundles.Source
import app.morphe.manager.domain.repository.PatchOptionsRepository
import app.morphe.manager.domain.repository.PatchSelectionRepository
import app.morphe.manager.patcher.patch.PatchBundleInfo
import app.morphe.manager.patcher.patch.PatchBundleInfo.Extensions.contributingAt
import app.morphe.manager.patcher.patch.PatchBundleInfo.Extensions.patchNamesByUid
import app.morphe.manager.patcher.patch.PatchInfo
import app.morphe.manager.util.PatchSelection
import app.morphe.patcher.patch.ApkArchitecture
import app.morphe.patcher.patch.InstallerType
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private const val PACKAGE = "com.example.app"
private const val STABLE = 1
private const val EXPERIMENTAL = 2

/**
 * A source marking the app version experimental is left out of a run until the user picks patches
 * from it. What was picked has to be there the next time, or the next save clears it for good.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ExperimentalSourceSelectionTest {
    private val db = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext<Application>(),
        AppDatabase::class.java
    ).build()
    private val configuration = SavedPatchConfiguration(PatchSelectionRepository(db), PatchOptionsRepository(db), db)

    private val bundles = listOf(bundle(STABLE, experimental = false), bundle(EXPERIMENTAL, experimental = true))

    @AfterTest
    fun cleanUp() = db.close()

    private fun bundle(uid: Int, experimental: Boolean): PatchBundleInfo.Scoped {
        val patches = listOf("Default" to true, "Opt-in" to false).map { [name, include] ->
            PatchInfo(name = name, description = null, include = include, compatiblePackages = null, options = null)
        }
        return PatchBundleInfo.Scoped(
            name = "Source $uid",
            version = null,
            uid = uid,
            enabled = true,
            patches = patches,
            compatible = patches,
            incompatible = emptyList(),
            universal = emptyList(),
            isVersionExperimental = experimental
        )
    }

    private suspend fun save(selection: PatchSelection) {
        bundles.forEach { bundle ->
            db.patchBundleDao().upsert(
                PatchBundleEntity(uid = bundle.uid, name = bundle.name, source = Source.Local, sortOrder = bundle.uid)
            )
        }
        configuration.save(
            configurationKey = PACKAGE,
            selection = selection,
            scope = setOf(STABLE, EXPERIMENTAL),
            options = emptyMap(),
            seenPatches = bundles.patchNamesByUid(),
            leftOutPatches = emptyMap(),
            otherBuildPatches = emptyMap()
        )
    }

    private suspend fun contributing() =
        bundles.contributingAt(emptySet(), pickedUids = configuration.pickedSources(PACKAGE, bundles))

    private suspend fun reopened() = configuration.selection(
        PACKAGE, contributing(), InstallerType.STANDARD, ApkArchitecture.UNIVERSAL, allowIncompatible = false
    )?.patches

    @Test
    fun `patches picked from an experimental source are there the next time`() = runBlocking {
        val picked = mapOf(STABLE to setOf("Default"), EXPERIMENTAL to setOf("Opt-in"))
        save(picked)

        assertEquals(picked, reopened())
    }

    @Test
    fun `patches picked from an experimental source alone do not fall back to the defaults`() = runBlocking {
        val picked = mapOf(EXPERIMENTAL to setOf("Opt-in"))
        save(picked)

        assertEquals(picked, reopened())
    }

    @Test
    fun `an experimental source nothing was picked from stays left out`() = runBlocking {
        assertNull(reopened())
        save(mapOf(STABLE to setOf("Default")))

        assertEquals(listOf(STABLE), contributing().map { it.uid })
    }
}
