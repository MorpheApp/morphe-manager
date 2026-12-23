/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.bundles

/**
 * The bundles an update pass covers. Described declaratively rather than as a bare predicate
 * so a new request can be compared against the pass already in flight. [custom] is an opaque
 * selection for one-off callers - a request carrying one is never folded into another.
 */
data class BundleUpdateTarget(
    val allEnabled: Boolean = false,
    val uids: Set<Int> = emptySet(),
    val custom: ((RemotePatchBundle) -> Boolean)? = null,
) {
    fun covers(other: BundleUpdateTarget) =
        custom == null && other.custom == null &&
                (allEnabled || !other.allEnabled) &&
                uids.containsAll(other.uids)

    operator fun plus(other: BundleUpdateTarget): BundleUpdateTarget {
        val customs = listOfNotNull(custom, other.custom)
        return BundleUpdateTarget(
            allEnabled = allEnabled || other.allEnabled,
            uids = uids + other.uids,
            custom = if (customs.isEmpty()) null else ({ bundle -> customs.any { it(bundle) } }),
        )
    }
}

/** One pass over the sources asked for, and how it behaves. */
data class BundleUpdateRequest(
    val target: BundleUpdateTarget,
    val force: Boolean = false,
    val showMessage: Boolean = false,
    val allowUnsafeNetwork: Boolean = false,
    // False for a check that only speaks up once something arrives, and ends without a word
    // when nothing was new
    val reportUpToDate: Boolean = true,
    // The check opening Morphe runs, which the auto updates setting holds to less
    val onLaunch: Boolean = false,
) {
    /**
     * True when running this request already does everything [other] asks for. A request
     * carrying a message or a forced redownload has an observable effect of its own, so it
     * always runs even when its bundles are already being updated.
     */
    fun covers(other: BundleUpdateRequest) =
        !other.force &&
                !other.showMessage &&
                (allowUnsafeNetwork || !other.allowUnsafeNetwork) &&
                (reportUpToDate || !other.reportUpToDate) &&
                (!onLaunch || other.onLaunch) &&
                target.covers(other.target)

    companion object {
        /** One request that does what all of [requests] ask for. */
        fun merged(requests: List<BundleUpdateRequest>) = BundleUpdateRequest(
            force = requests.any { it.force },
            showMessage = requests.any { it.showMessage },
            allowUnsafeNetwork = requests.all { it.allowUnsafeNetwork },
            reportUpToDate = requests.any { it.reportUpToDate },
            onLaunch = requests.all { it.onLaunch },
            target = requests.map { it.target }.reduce(BundleUpdateTarget::plus)
        )
    }
}
