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
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * Told that there is a copy, the user makes no other, so only a complete file with this very key may
 * count as one.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class SigningKeyCopyTest {
    private val app = RuntimeEnvironment.getApplication()
    private val fs = Filesystem(app, AppCoroutineScope())
    private val manager = KeystoreManager(fs, PreferencesManager(app))

    private fun copiedAt() = runBlocking { assertNotNull(manager.signingKeyInfo()).copiedAt }

    @Test
    fun `a key never exported has no copy`() {
        fs.keystoreFile.writeBytes(key.keystore)

        assertNull(copiedAt())
    }

    @Test
    fun `an export makes a copy`() {
        fs.keystoreFile.writeBytes(key.keystore)

        runBlocking { manager.export(ByteArrayOutputStream()) }

        assertNotNull(copiedAt())
    }

    @Test
    fun `an export cut short makes none`() {
        fs.keystoreFile.writeBytes(key.keystore)
        val target = object : ByteArrayOutputStream() {
            override fun close() = throw IOException("No space left")
        }

        assertFailsWith<IOException> { runBlocking { manager.export(target) } }

        assertNull(copiedAt())
    }

    @Test
    fun `an imported key has the file it came from`() {
        val file = app.cacheDir.resolve("key.p12").apply { writeBytes(key.keystore) }

        runBlocking {
            manager.import(assertNotNull(manager.open(KeystoreManager.DEFAULT, KeystoreManager.DEFAULT, file)))
        }

        assertNotNull(copiedAt())
    }

    // As on a device Android restored the settings to, which the key itself does not come along to
    @Test
    fun `a copy of another key does not count`() {
        fs.keystoreFile.writeBytes(key.keystore)
        runBlocking { manager.export(ByteArrayOutputStream()) }

        fs.keystoreFile.writeBytes(otherKey.keystore)

        assertNull(copiedAt())
    }

    private companion object {
        val key by lazy { SigningKeyFixture() }
        val otherKey by lazy { SigningKeyFixture() }
    }
}
