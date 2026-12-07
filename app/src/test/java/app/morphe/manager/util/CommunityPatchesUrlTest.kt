/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.util

import kotlin.test.Test
import kotlin.test.assertEquals

/** The website is opened on what was searched for here, and as it is where nothing was. */
class CommunityPatchesUrlTest {
    @Test
    fun `no search opens the whole list`() {
        assertEquals(COMMUNITY_PATCHES_URL, communityPatchesUrl())
        assertEquals(COMMUNITY_PATCHES_URL, communityPatchesUrl("   "))
    }

    @Test
    fun `a search is carried over trimmed`() {
        assertEquals("$COMMUNITY_PATCHES_URL/?search=jiohotstar", communityPatchesUrl(" jiohotstar "))
    }

    @Test
    fun `characters a link gives a meaning of its own are escaped`() {
        assertEquals("$COMMUNITY_PATCHES_URL/?search=a%26b%3Dc+d%23e", communityPatchesUrl("a&b=c d#e"))
    }

    @Test
    fun `a name in another script survives the link`() {
        assertEquals("$COMMUNITY_PATCHES_URL/?search=%D0%A8%D0%B0%D1%85%D0%B8", communityPatchesUrl("Шахи"))
    }
}
