/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.util

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Version strings reaching these functions come from GitHub tags, bundle manifests and the
 * database, so the cases below use the shapes this project actually ships: `1.25.0` releases,
 * `1.25.1-dev.1` pre-releases and `v`-prefixed tags.
 */
class VersionUtilsTest {
    @Test
    fun `tag prefix and whitespace are stripped`() {
        assertEquals("1.25.0", "v1.25.0".normalizeVersion())
        assertEquals("1.25.0", " 1.25.0 ".normalizeVersion())
    }

    @Test
    fun `display prefix is added exactly once`() {
        assertEquals("v1.25.0", "1.25.0".withVersionPrefix())
        assertEquals("v1.25.0", "v1.25.0".withVersionPrefix())
    }

    @Test
    fun `isNewerVersion only reports a strict increase`() {
        assertTrue(isNewerVersion("1.25.0", "1.25.1"))
        assertTrue(isNewerVersion("1.25.1-dev.1", "1.25.1"))
        assertFalse(isNewerVersion("1.25.1", "1.25.0"))
        assertFalse(isNewerVersion("1.25.0", "1.25.0"))
        assertFalse(isNewerVersion("1.25.0", "v1.25.0"))
    }

    @Test
    fun `release links follow the host's tag layout`() {
        assertEquals(
            "https://github.com/MorpheApp/morphe-manager/releases/tag/v1.25.0",
            releasePageUrl("https://github.com/MorpheApp/morphe-manager", "1.25.0")
        )
        assertEquals(
            "https://gitlab.com/group/project/-/releases/v1.25.0",
            releasePageUrl("https://gitlab.com/group/project", "v1.25.0")
        )
        assertEquals(
            "https://codeberg.org/owner/repo/releases/tag/v1.25.0",
            releasePageUrl("https://codeberg.org/owner/repo", "1.25.0")
        )
    }

    @Test
    fun `a copied version carries its build only when there is one`() {
        assertEquals("19.16.39", copyableVersion("19.16.39", null))
        assertEquals("19.16.39 (15230388)", copyableVersion("19.16.39", 15230388L))
    }
}
