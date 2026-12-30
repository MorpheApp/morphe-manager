/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.installer

import android.content.pm.ApplicationInfo
import app.morphe.manager.domain.apk.PM
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Why an app opens the stock APK although the patched one is mounted over it. */
enum class HiddenMountCause {
    /** NoMount redirects nothing for the app, as its UID is on the exclusion list. */
    NO_MOUNT_EXCLUSION,

    /** The app runs without the bind mount, which the root manager or a module may lift from it. */
    BIND_MOUNT_MISSING
}

/**
 * Tells whether apps see the patched APK mounted over them. Root finds it in place either way, so
 * the mount looks fine while the app itself opens the stock APK. Only reads, and changes nothing.
 */
class HiddenMountChecker(
    private val pm: PM,
    private val rootInstaller: RootInstaller
) {
    /**
     * What hides the mount from each of [packageNames], null for an app nothing hides it from.
     *
     * A bind mount only shows in a running process, so an app that has one but is closed is left
     * out, and so is every app while root is unavailable.
     */
    suspend fun check(packageNames: Collection<String>): Map<String, HiddenMountCause?> =
        withContext(Dispatchers.IO) {
            if (packageNames.isEmpty() || !rootInstaller.hasRootAccess()) return@withContext emptyMap()
            val apps = packageNames.mapNotNull { pm.getApplicationInfo(it) }
            if (apps.isEmpty()) return@withContext emptyMap()

            val excluded = excludedFromNoMount(apps).associateWith { HiddenMountCause.NO_MOUNT_EXCLUSION }
            parseBindMountStates(rootInstaller.execute(bindMountStatesCommand(apps)).out) + excluded
        }

    /** The packages of [apps] that NoMount has a redirect for, but whose UID is on its exclusion list. */
    private suspend fun excludedFromNoMount(apps: List<ApplicationInfo>): Set<String> {
        val nm = rootInstaller.noMountBin()?.shellQuote() ?: return emptySet()
        val excludedUids = parseExcludedUids(rootInstaller.execute("$nm uid list 2>/dev/null").out)
        val candidates = apps.filter { it.uid in excludedUids }
        if (candidates.isEmpty()) return emptySet()

        // The list says nothing about an app that is mounted without NoMount
        val rules = rootInstaller.execute("$nm rule list 2>/dev/null").out
        return candidates
            .filter { app -> rules.any { it.startsWith("${app.sourceDir} -> ") } }
            .mapTo(HashSet()) { it.packageName }
    }

    // Prints a line per app, its package name and what its processes see of the mount root has at the
    // stock path. The table of a process that just ended reads empty and says nothing
    private fun bindMountStatesCommand(apps: List<ApplicationInfo>) = apps.joinToString("\n") { app ->
        val packageName = app.packageName.shellQuote()
        val stockPath = app.sourceDir.shellQuote()

        $$"""
            (
                state=$$STATE_VISIBLE;
                if grep -qF " "$$stockPath" " /proc/self/mountinfo; then
                    state=$$STATE_CLOSED;
                    for pid in $(pidof $$packageName); do
                        table=$(cat "/proc/$pid/mountinfo" 2>/dev/null);
                        [ -n "$table" ] || continue;
                        state=$$STATE_VISIBLE;
                        echo "$table" | grep -qF " "$$stockPath" " || { state=$$STATE_HIDDEN; break; };
                    done;
                fi;
                echo $$packageName "$state"
            )
        """.trimIndent()
    }
}

private const val STATE_VISIBLE = "visible"
private const val STATE_HIDDEN = "hidden"
private const val STATE_CLOSED = "closed"

/** The UIDs `nm uid list` prints, one per line within a JSON array. */
internal fun parseExcludedUids(output: List<String>): Set<Int> =
    output.mapNotNullTo(HashSet()) { it.trim().removeSuffix(",").toIntOrNull() }

/** What [output] tells about each app's bind mount, without the apps it could not tell. */
internal fun parseBindMountStates(output: List<String>): Map<String, HiddenMountCause?> = buildMap {
    output.forEach { line ->
        val packageName = line.substringBefore(' ')
        when (line.substringAfter(' ', "")) {
            STATE_VISIBLE -> put(packageName, null)
            STATE_HIDDEN -> put(packageName, HiddenMountCause.BIND_MOUNT_MISSING)
        }
    }
}

/**
 * These causes brought up to date with [checked] for [mountedApps]. An app the check could not tell
 * about keeps what was last known, as closing an app does not bring its mount back.
 */
internal fun Map<String, HiddenMountCause>.updatedWith(
    checked: Map<String, HiddenMountCause?>,
    mountedApps: Collection<String>
): Map<String, HiddenMountCause> = buildMap {
    mountedApps.forEach { packageName ->
        val cause = if (packageName in checked) checked[packageName] else this@updatedWith[packageName]
        if (cause != null) put(packageName, cause)
    }
}
