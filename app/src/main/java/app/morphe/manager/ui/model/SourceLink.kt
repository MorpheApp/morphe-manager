/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.model

import android.net.Uri
import app.morphe.manager.util.ADD_SOURCE_PATH
import app.morphe.manager.util.CodeHost
import app.morphe.manager.util.MORPHE_WEBSITE_HOST
import kotlinx.serialization.Serializable

/** A source a link asks to add, as much of it as [scope] says. */
@Serializable
data class SourceLink(
    val url: String,
    val name: String?,
    val scope: SourceScope = SourceScope.Whole
) {
    companion object {
        /**
         * The source an add-source link asks for, null for any other link. The website fires one as
         * an explicit-package `intent://`.
         * Format: `https://morphe.software/add-source?<host>=owner/repo(&name=…)(&app=package&appName=…)`,
         * where the host is the [CodeHost.key] of the repository's host. Other hosts are not accepted.
         */
        fun from(link: Uri): SourceLink? {
            val isAddSource = link.scheme == "https" &&
                    link.host == MORPHE_WEBSITE_HOST &&
                    link.path?.startsWith(ADD_SOURCE_PATH) == true
            if (!isAddSource) return null

            fun param(key: String) = link.getQueryParameter(key)?.takeIf { it.isNotBlank() }

            // The website names the host by the same key the manager builds these links with
            val url = CodeHost.entries.firstNotNullOfOrNull { host ->
                param(host.key)?.let { "https://${host.host}/$it" }
            } ?: return null
            return SourceLink(
                url = url,
                name = param("name"),
                scope = SourceScope.fromLink(app = param("app"), appName = param("appName"))
            )
        }
    }
}
