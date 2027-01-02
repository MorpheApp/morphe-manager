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
import app.morphe.manager.patcher.patch.CompatiblePackage
import app.morphe.manager.patcher.patch.PatchBundleInfo
import app.morphe.manager.patcher.patch.PatchBundleInfo.Extensions.patchNamesByUid
import app.morphe.manager.patcher.patch.PatchBundleInfo.Extensions.patchesLeftOutByUid
import app.morphe.manager.patcher.patch.PatchInfo
import app.morphe.patcher.patch.ApkArchitecture
import app.morphe.patcher.patch.InstallerType
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

private const val APP = "com.example.app"
private const val SOURCE = 1
private const val OLD_VERSION = "1.0"
private const val NEW_VERSION = "2.0"

/**
 * One source can carry separate patches for two versions of an app. Those for the version not being
 * patched stay out of the selection, and still follow their own default once their version is.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class OtherVersionPatchesTest {
    private val db = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext<Application>(),
        AppDatabase::class.java
    ).build()
    private val configuration = SavedPatchConfiguration(PatchSelectionRepository(db), PatchOptionsRepository(db), db)

    private val oldPatches = arrayOf(patch("Old", OLD_VERSION), patch("Old too", OLD_VERSION))
    private val newPatch = patch("New", NEW_VERSION)

    @BeforeTest
    fun addSource() = runBlocking {
        db.patchBundleDao().upsert(
            PatchBundleEntity(uid = SOURCE, name = "Source", source = Source.Local, sortOrder = 0)
        )
    }

    @AfterTest
    fun cleanUp() = db.close()

    private fun patch(name: String, version: String) = PatchInfo(
        name = name,
        description = null,
        include = true,
        compatiblePackages = persistentListOf(CompatiblePackage(APP, persistentSetOf(version))),
        options = null
    )

    private fun source(version: String, vararg patches: PatchInfo) = listOf(
        PatchBundleInfo.Global("Source", null, SOURCE, true, patches.toList()).forPackage(APP, version)
    )

    private suspend fun save(bundles: List<PatchBundleInfo.Scoped>, vararg selected: String) = configuration.save(
        configurationKey = APP,
        selection = mapOf(SOURCE to selected.toSet()).filterValues { it.isNotEmpty() },
        scope = setOf(SOURCE),
        options = emptyMap(),
        seenPatches = bundles.patchNamesByUid(),
        leftOutPatches = bundles.patchesLeftOutByUid(allowIncompatible = false),
        otherBuildPatches = emptyMap()
    )

    private suspend fun opened(bundles: List<PatchBundleInfo.Scoped>) = configuration.selection(
        APP, bundles, InstallerType.STANDARD, ApkArchitecture.UNIVERSAL, allowIncompatible = false
    )?.patches?.get(SOURCE)

    @Test
    fun `patches a source adds for another version wait for that version`() = runBlocking {
        save(source(OLD_VERSION, *oldPatches), "Old", "Old too")

        val updated = source(OLD_VERSION, *oldPatches, newPatch)
        assertEquals(setOf("Old", "Old too"), opened(updated))
        save(updated, "Old", "Old too")

        assertEquals(setOf("Old", "Old too", "New"), opened(source(NEW_VERSION, *oldPatches, newPatch)))
    }

    @Test
    fun `a patch turned off at its version stays off after a run at another`() = runBlocking {
        save(source(OLD_VERSION, *oldPatches, newPatch), "Old")
        save(source(NEW_VERSION, *oldPatches, newPatch), "Old", "New")

        assertEquals(setOf("Old", "New"), opened(source(OLD_VERSION, *oldPatches, newPatch)))
    }

    @Test
    fun `a patch picked against its version stays picked until it is turned off`() = runBlocking {
        val bundles = source(OLD_VERSION, *oldPatches, newPatch)
        save(bundles, "Old", "New")
        assertEquals(setOf("Old", "New"), opened(bundles))

        save(bundles, "Old")
        assertEquals(setOf("Old"), opened(source(NEW_VERSION, *oldPatches, newPatch)))
    }

    @Test
    fun `a restored selection without a snapshot turns nothing on at another version`() = runBlocking {
        PatchSelectionRepository(db).updateSelection(APP, mapOf(SOURCE to setOf("Old")))
        save(source(OLD_VERSION, *oldPatches, newPatch), "Old")

        assertEquals(setOf("Old"), opened(source(NEW_VERSION, *oldPatches, newPatch)))
    }
}
