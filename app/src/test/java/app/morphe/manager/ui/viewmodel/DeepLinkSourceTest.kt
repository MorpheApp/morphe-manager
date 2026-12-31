/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import android.app.Application
import androidx.core.net.toUri
import app.morphe.manager.ui.model.SourceScope
import app.morphe.manager.ui.viewmodel.HomeSources.DeepLinkSource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class DeepLinkSourceTest {
    private fun source(link: String) = DeepLinkSource.from(link.toUri())

    @Test
    fun `a link names a whole source`() = assertEquals(
        DeepLinkSource("https://github.com/owner/repo", name = "Patches", scope = SourceScope.Whole),
        source("https://morphe.software/add-source?github=owner/repo&name=Patches")
    )

    @Test
    fun `a link can name one app of a source`() = assertEquals(
        DeepLinkSource(
            "https://gitlab.com/owner/repo",
            name = null,
            scope = SourceScope.fromLink(app = "com.example", appName = "Example")
        ),
        source("https://morphe.software/add-source?gitlab=owner/repo&name=&app=com.example&appName=Example")
    )

    @Test
    fun `links of other sites, pages and hosts add nothing`() {
        assertNull(source("https://example.com/add-source?github=owner/repo"))
        assertNull(source("http://morphe.software/add-source?github=owner/repo"))
        assertNull(source("https://morphe.software/downloads?github=owner/repo"))
        assertNull(source("https://morphe.software/add-source?elsewhere=owner/repo"))
        assertNull(source("https://morphe.software/add-source?github="))
    }
}
