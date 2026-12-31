/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.model

import app.morphe.manager.domain.bundles.BundledAppTarget
import app.morphe.patcher.patch.AppTarget

/** What stands in the way of patching the app [appName], most of it found in the APK picked for it. */
sealed interface ApkProblem {
    val packageName: String
    val appName: String

    /** Every version the sources cover needs a newer Android than the device has. */
    data class NoCompatibleVersions(
        override val packageName: String,
        override val appName: String
    ) : ApkProblem

    /** The APK is of another app, [actualPackage]. */
    data class WrongPackage(
        override val packageName: String,
        override val appName: String,
        val actualPackage: String
    ) : ApkProblem

    /** The APK is split, where the sources want a full one. */
    data class SplitArchive(
        override val packageName: String,
        override val appName: String
    ) : ApkProblem

    /** The APK has native code for [apkAbis] only, none of which [deviceAbis] includes. */
    data class ForeignAbi(
        override val packageName: String,
        override val appName: String,
        val apkAbis: List<String>,
        val deviceAbis: List<String>
    ) : ApkProblem

    /**
     * The signing certificate of the APK is not one the sources declare for the app.
     *
     * @param expectedCertificates SHA-256 fingerprints the sources declare for the app.
     * @param apkCertificates SHA-256 fingerprints of the certificates the APK verifies with.
     */
    data class InvalidSignature(
        override val packageName: String,
        override val appName: String,
        val expectedCertificates: Set<String>,
        val apkCertificates: Set<String>
    ) : ApkProblem {
        /** No signature of the APK verifies at all, which points at a damaged file, not another signer. */
        val isBroken: Boolean get() = apkCertificates.isEmpty()
    }

    /**
     * The sources do not stand behind the version of the APK.
     *
     * @param compatibleVersions The versions offered instead, each under the source that names it.
     * @param isExperimental Whether the sources mark the version experimental, rather than leave it out.
     */
    data class UnsupportedVersion(
        override val packageName: String,
        override val appName: String,
        val version: String,
        val versionCode: Long?,
        val recommendedVersion: AppTarget?,
        val compatibleVersions: List<BundledAppTarget>,
        val isExperimental: Boolean
    ) : ApkProblem {
        /** The sources name this version and refuse only this build of it. */
        val isBuildRefused: Boolean
            get() = !isExperimental && versionCode != null &&
                    compatibleVersions.any { it.target.version == version }
    }

    /** The version of the APK is experimental, which the user has the sources offer. */
    data class ExperimentalVersion(
        override val packageName: String,
        override val appName: String
    ) : ApkProblem
}
