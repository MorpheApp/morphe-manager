/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.manager

import android.app.Application
import app.morphe.manager.data.platform.Filesystem
import app.morphe.manager.util.AppCoroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** A key can come from any tool, in the format and under the alias that tool gave it. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class KeystoreFormatsTest {
    private val app = RuntimeEnvironment.getApplication()
    private val manager = KeystoreManager(Filesystem(app, AppCoroutineScope()), PreferencesManager(app))

    private val keystores = mapOf(
        "PKCS12" to key.keystore("PKCS12", ALIAS, PASSWORD, storePassword = PASSWORD),
        "JKS" to key.keystore("JKS", ALIAS, PASSWORD, storePassword = PASSWORD),
        "BKS" to key.keystore("BKS", ALIAS, PASSWORD, storePassword = null)
    )

    private suspend fun open(keystore: ByteArray, password: String): OpenedKey? {
        val file = app.cacheDir.resolve("keystore").apply { writeBytes(keystore) }
        return manager.open(ALIAS.uppercase(), password, file)
    }

    @Test
    fun `a key of every format becomes the one that signs`() = runBlocking {
        keystores.forEach { [format, keystore] ->
            manager.import(assertNotNull(open(keystore, PASSWORD), format))

            assertEquals(key.sha256, manager.signingKeyInfo()?.sha256, format)
        }
    }

    @Test
    fun `a wrong password opens none`() = runBlocking {
        keystores.forEach { [format, keystore] -> assertNull(open(keystore, "wrong"), format) }
    }

    private companion object {
        const val ALIAS = "mykey"
        const val PASSWORD = "secret"

        val key by lazy { SigningKeyFixture() }
    }
}
