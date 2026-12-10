/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.notification

import android.app.Application
import android.util.Log
import app.morphe.manager.domain.manager.PreferencesManager
import app.morphe.manager.domain.repository.PatchBundleRepository.Companion.DEFAULT_SOURCE_UID
import app.morphe.manager.worker.UpdateCheckWorker
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.firebase.messaging.FirebaseMessaging

private const val TAG = "Morphe UpdateDelivery"

/**
 * FCM topic strings used for update push notifications.
 *
 * Manager and patches topics are independent, each has a stable/dev pair:
 *
 * | Topic            | Audience                                      |
 * |------------------|-----------------------------------------------|
 * | [MANAGER_STABLE] | Manager stable releases (`main` branch)       |
 * | [MANAGER_DEV]    | Manager prerelease builds (`dev` branch)      |
 * | [PATCHES_STABLE] | Patch bundle stable releases                  |
 * | [PATCHES_DEV]    | Patch bundle prerelease releases              |
 *
 * Stable topics are always subscribed when notifications are enabled, as a stable release
 * (e.g. `1.5.0`) is always a valid upgrade from a dev build (e.g. `1.5.0-dev.1`). Dev topics
 * require explicit opt-in.
 */
private object FcmTopics {
    const val MANAGER_STABLE = "morphe_updates"
    const val MANAGER_DEV    = "morphe_updates_dev"
    const val PATCHES_STABLE = "morphe_patches_updates"
    const val PATCHES_DEV    = "morphe_patches_updates_dev"

    val all = listOf(MANAGER_STABLE, MANAGER_DEV, PATCHES_STABLE, PATCHES_DEV)
}

/**
 * How update notifications reach this device. FCM is the primary path, as it bypasses Doze, and
 * the periodic [UpdateCheckWorker] stands in for it where Google Play services are missing.
 *
 * Both are derived from the saved preferences alone, so every place that changes one of them
 * calls [sync] afterward rather than deciding the subscriptions on its own.
 */
class UpdateNotificationDelivery(
    private val app: Application,
    private val prefs: PreferencesManager
) {
    /** Whether Google Play services can deliver FCM here, which otherwise leaves update checks to WorkManager. */
    val hasGms: Boolean by lazy {
        GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(app) == ConnectionResult.SUCCESS
    }

    /**
     * Brings the FCM topic subscriptions and the fallback worker in line with the preferences.
     * Safe to call any number of times, as FCM and WorkManager both deduplicate.
     *
     * | Preference                        | stable topic | dev topic  |
     * |-----------------------------------|--------------|------------|
     * | Manager prereleases               | always       | if on only |
     * | Prereleases of the Morphe source  | always       | if on only |
     *
     * Custom third-party sources have no FCM topics, only the built-in Morphe source does.
     */
    suspend fun sync() {
        val enabled = prefs.backgroundUpdateNotifications.get()
        syncTopics(
            enabled = enabled,
            managerPrereleases = prefs.useManagerPrereleases.get(),
            patchesPrereleases = DEFAULT_SOURCE_UID.toString() in prefs.bundlePrereleasesEnabled.get()
        )

        if (enabled && !hasGms) {
            UpdateCheckWorker.schedule(app, prefs.updateCheckInterval.get())
        } else {
            UpdateCheckWorker.cancel(app)
        }
    }

    private fun syncTopics(enabled: Boolean, managerPrereleases: Boolean, patchesPrereleases: Boolean) {
        val messaging = FirebaseMessaging.getInstance()

        if (!enabled) {
            FcmTopics.all.forEach { messaging.syncTopic(it, subscribe = false) }
            return
        }

        messaging.syncTopic(FcmTopics.MANAGER_STABLE, subscribe = true)
        messaging.syncTopic(FcmTopics.MANAGER_DEV,    subscribe = managerPrereleases)
        messaging.syncTopic(FcmTopics.PATCHES_STABLE, subscribe = true)
        messaging.syncTopic(FcmTopics.PATCHES_DEV,    subscribe = patchesPrereleases)
    }

    private fun FirebaseMessaging.syncTopic(topic: String, subscribe: Boolean) {
        if (subscribe) {
            subscribeToTopic(topic).addOnCompleteListener { task ->
                Log.d(TAG, if (task.isSuccessful) "Subscribed to $topic" else "Failed to subscribe to $topic")
            }
        } else {
            unsubscribeFromTopic(topic).addOnCompleteListener {
                Log.d(TAG, "Unsubscribed from $topic")
            }
        }
    }
}
