/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.installer

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.IntentCompat
import org.koin.android.ext.android.inject

/**
 * Shows the system installer's own install screen and passes its answer to
 * [SessionInstaller.installWithIntent]. The installer answers only an activity that waits for its
 * result: a start from the application, or in a new task, never learns how the screen was left.
 */
class IntentInstallActivity : ComponentActivity() {

    private val sessionInstaller: SessionInstaller by inject()

    private val installer = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        answer(installOutcome(it.resultCode, it.data))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Recreated with the installer already on screen, whose answer still comes back here
        if (savedInstanceState != null) return

        val install = IntentCompat.getParcelableExtra(intent, EXTRA_INSTALL, Intent::class.java)
        try {
            // Safe to launch: not exported, so only SessionInstaller builds this intent
            @Suppress("UnsafeIntentLaunch")
            installer.launch(checkNotNull(install) { "No install intent" })
        } catch (e: Exception) {
            answer(Result.failure(e))
        }
    }

    override fun onDestroy() {
        // Closed before the installer answered, as the system may close a screen left in the back.
        // A wait already answered is gone, so this ends nothing then
        if (isFinishing) {
            sessionInstaller.completeIntentInstall(requestId(), Result.failure(InstallCancelledException()))
        }
        super.onDestroy()
    }

    private fun answer(outcome: Result<InstallResult>) {
        sessionInstaller.completeIntentInstall(requestId(), outcome)
        finish()
    }

    private fun requestId() = intent.getIntExtra(EXTRA_REQUEST_ID, -1)

    companion object {
        private const val EXTRA_REQUEST_ID = "request_id"
        private const val EXTRA_INSTALL = "install"

        /** Starts [install], an [Intent.ACTION_INSTALL_PACKAGE], for the wait under [requestId]. */
        fun intent(context: Context, requestId: Int, install: Intent): Intent =
            Intent(context, IntentInstallActivity::class.java)
                .putExtra(EXTRA_REQUEST_ID, requestId)
                .putExtra(EXTRA_INSTALL, install)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

// Hidden in the SDK, the extra the installer returns a PackageManager.INSTALL_FAILED_* code in
private const val EXTRA_INSTALL_RESULT = "android.intent.extra.INSTALL_RESULT"

// INSTALL_FAILED_* codes of a conflict, named after the platform's, as the conflict handling
// reads the permission one from the message
private val CONFLICT_RESULTS = mapOf(
    -1 to "INSTALL_FAILED_ALREADY_EXISTS",
    -5 to "INSTALL_FAILED_DUPLICATE_PACKAGE",
    -7 to "INSTALL_FAILED_UPDATE_INCOMPATIBLE",
    -8 to "INSTALL_FAILED_SHARED_USER_INCOMPATIBLE",
    -13 to "INSTALL_FAILED_CONFLICTING_PROVIDER",
    -112 to "INSTALL_FAILED_DUPLICATE_PERMISSION"
)
private const val INSTALL_FAILED_ABORTED = -115

/** What the result the installer set for an [Intent.EXTRA_RETURN_RESULT] install means. */
private fun installOutcome(resultCode: Int, data: Intent?): Result<InstallResult> {
    if (resultCode == Activity.RESULT_OK) return Result.success(InstallResult.Success)
    val code = data?.getIntExtra(EXTRA_INSTALL_RESULT, 0) ?: 0
    return when {
        resultCode == Activity.RESULT_CANCELED || code == INSTALL_FAILED_ABORTED ->
            Result.failure(InstallCancelledException())
        code in CONFLICT_RESULTS -> Result.success(InstallResult.Conflict(CONFLICT_RESULTS[code]))
        else -> Result.success(InstallResult.Failure("INSTALL_FAILED ($code)"))
    }
}
