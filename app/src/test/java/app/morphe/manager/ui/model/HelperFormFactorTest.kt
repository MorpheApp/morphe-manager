/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.model

import app.morphe.manager.domain.bundles.AbiBuild
import app.morphe.manager.domain.bundles.BundledAppTarget
import app.morphe.manager.patcher.patch.appIconArgbOf
import app.morphe.manager.util.ApkDownloadHelperContract
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.FormFactor
import app.morphe.patcher.patch.SupportedAbi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HelperFormFactorTest {
    private fun target(
        version: String,
        formFactor: FormFactor?,
        minSdk: Int? = null,
        abiCodes: Map<SupportedAbi, Int>? = null
    ) = BundledAppTarget(
        target = AppTarget(version = version, minSdk = minSdk, versionCodes = abiCodes),
        bundleUid = 0,
        bundleName = "bundle",
        formFactor = formFactor
    )

    @Test
    fun `a target naming no form factor is a phone app`() {
        assertEquals(
            ApkDownloadHelperContract.FORM_FACTOR_MOBILE,
            helperFormFactor(listOf(target("1.0", null)), "1.0")
        )
    }

    @Test
    fun `the requested version decides when targets differ`() {
        val compatible = listOf(target("2.0", FormFactor.MOBILE), target("5.0", FormFactor.TV))
        assertEquals(ApkDownloadHelperContract.FORM_FACTOR_TV, helperFormFactor(compatible, "5.0"))
        assertEquals(ApkDownloadHelperContract.FORM_FACTOR_MOBILE, helperFormFactor(compatible, "2.0"))
    }

    @Test
    fun `any version request uses what the targets declare`() {
        assertEquals(
            ApkDownloadHelperContract.FORM_FACTOR_WEARABLE,
            helperFormFactor(listOf(target("1.0", FormFactor.WEARABLE)), null)
        )
    }

    @Test
    fun `no targets is a phone app`() {
        assertEquals(ApkDownloadHelperContract.FORM_FACTOR_MOBILE, helperFormFactor(emptyList(), "1.0"))
    }

    @Test
    fun `device version code follows the ABI preference order`() {
        val compatible = listOf(
            target("1.0", null, abiCodes = mapOf(SupportedAbi.ARMEABI_V7A to 10, SupportedAbi.ARM64_V8A to 20))
        )
        assertEquals(20L, helperDeviceVersionCode(compatible, "1.0", arrayOf("arm64-v8a", "armeabi-v7a")))
        assertEquals(10L, helperDeviceVersionCode(compatible, "1.0", arrayOf("armeabi-v7a", "armeabi")))
    }

    @Test
    fun `device version code falls back to a later ABI`() {
        val compatible = listOf(target("1.0", null, abiCodes = mapOf(SupportedAbi.ARMEABI_V7A to 10)))
        assertEquals(10L, helperDeviceVersionCode(compatible, "1.0", arrayOf("arm64-v8a", "armeabi-v7a")))
    }

    @Test
    fun `the build names the ABI its code is declared for`() {
        val fallback = target("1.0", null, abiCodes = mapOf(SupportedAbi.ARMEABI_V7A to 10))
        assertEquals(AbiBuild("armeabi-v7a", 10), fallback.abiBuild(arrayOf("arm64-v8a", "armeabi-v7a")))
        assertNull(fallback.abiBuild(arrayOf("x86_64")))
    }

    @Test
    fun `device version code is null without a declared build`() {
        val compatible = listOf(target("1.0", null), target("2.0", null, abiCodes = mapOf(SupportedAbi.X86 to 5)))
        assertNull(helperDeviceVersionCode(compatible, "1.0", arrayOf("x86")))
        assertNull(helperDeviceVersionCode(compatible, "2.0", arrayOf("arm64-v8a", "unknown")))
        assertNull(helperDeviceVersionCode(compatible, null, arrayOf("x86")))
    }

    @Test
    fun `app color is made opaque`() {
        assertEquals(0xFF1A2B3C.toInt(), appIconArgbOf(0x1A2B3C))
        assertEquals(0xFF000000.toInt(), appIconArgbOf(0))
    }

    @Test
    fun `min sdk comes from the requested version only`() {
        val compatible = listOf(target("1.0", null, minSdk = 26), target("2.0", null, minSdk = 30))
        assertEquals(30, helperMinSdk(compatible, "2.0"))
        assertNull(helperMinSdk(compatible, "3.0"))
        assertNull(helperMinSdk(listOf(target("1.0", null)), "1.0"))
    }
}
