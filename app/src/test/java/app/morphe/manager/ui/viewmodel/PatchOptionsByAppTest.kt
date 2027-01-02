/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import app.morphe.manager.domain.manager.PatchOptionsPreferencesManager.Companion.PATCH_CHANGE_HEADER
import app.morphe.manager.domain.manager.PatchOptionsPreferencesManager.Companion.PATCH_CUSTOM_BRANDING
import app.morphe.manager.domain.manager.PatchOptionsPreferencesManager.Companion.PATCH_HIDE_SHORTS
import app.morphe.manager.patcher.patch.CompatiblePackage
import app.morphe.manager.patcher.patch.Option
import app.morphe.manager.patcher.patch.PatchInfo
import app.morphe.manager.util.KnownApps
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toPersistentList
import kotlin.reflect.typeOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Which options the settings offer for an app, by the patches the source has for it. */
class PatchOptionsByAppTest {
    private fun patch(name: String, packageName: String, vararg optionKeys: String) = PatchInfo(
        name = name,
        description = null,
        include = true,
        compatiblePackages = persistentListOf(CompatiblePackage(packageName = packageName, versions = null)),
        options = optionKeys.map { key ->
            Option(
                title = key,
                key = key,
                description = "",
                required = false,
                type = typeOf<String>(),
                default = null,
                presets = null,
                validator = { true }
            )
        }.toPersistentList()
    )

    private fun List<OptionInfo>?.keys() = this?.map { it.key }

    @Test
    fun `each app gets the options of its own patches`() {
        val options = patchOptionsByApp(
            listOf(
                patch(PATCH_CUSTOM_BRANDING, KnownApps.YOUTUBE, "name", "icon"),
                patch(PATCH_CUSTOM_BRANDING, KnownApps.YOUTUBE_MUSIC, "name"),
                patch(PATCH_HIDE_SHORTS, KnownApps.YOUTUBE, "shortcut")
            )
        )

        assertEquals(listOf("name", "icon"), options.getValue(KnownApps.YOUTUBE).branding.keys())
        assertEquals(listOf("shortcut"), options.getValue(KnownApps.YOUTUBE).hideShorts.keys())
        assertEquals(listOf("name"), options.getValue(KnownApps.YOUTUBE_MUSIC).branding.keys())
        assertNull(options.getValue(KnownApps.YOUTUBE_MUSIC).hideShorts)
    }

    @Test
    fun `a patch without options is told apart from one the source lacks`() {
        val options = patchOptionsByApp(listOf(patch(PATCH_CHANGE_HEADER, KnownApps.YOUTUBE))).getValue(KnownApps.YOUTUBE)

        assertEquals(emptyList(), options.header)
        assertNull(options.branding)
    }

    @Test
    fun `an app nothing can be set for is left out`() {
        val options = patchOptionsByApp(
            listOf(
                patch("Another patch", KnownApps.YOUTUBE_MUSIC, "key"),
                patch(PATCH_CUSTOM_BRANDING, "another.app", "name")
            )
        )

        assertEquals(emptyMap(), options)
    }
}
