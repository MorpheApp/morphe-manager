/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.ui.viewmodel

import android.app.Application
import android.os.Looper
import androidx.core.net.toUri
import app.morphe.manager.data.platform.Filesystem
import app.morphe.manager.data.room.AppDatabase
import app.morphe.manager.di.startAppKoin
import app.morphe.manager.domain.manager.KeystoreManager
import app.morphe.manager.domain.manager.SigningKeyFixture
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.koin.core.context.stopKoin
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** An import takes the place of the current key, which nothing brings back unless a file holds a copy. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class SigningKeyImportTest {
    private val app = RuntimeEnvironment.getApplication()
    private val koin = startAppKoin(app)
    private val keystoreManager = koin.get<KeystoreManager>()
    private val viewModel =
        AppSigningKeyViewModel(app, koin.get(), keystoreManager, koin.get(), koin.get(), koin.get())

    @BeforeTest
    fun setUp() = koin.get<Filesystem>().keystoreFile.writeBytes(key.keystore)

    @AfterTest
    fun cleanUp() {
        koin.get<AppDatabase>().close()
        stopKoin()
    }

    private val currentKey get() = runBlocking { keystoreManager.signingKeyInfo()?.sha256 }

    private fun import(imported: SigningKeyFixture) {
        val file = app.cacheDir.resolve("key.p12").apply { writeBytes(imported.keystore) }
        viewModel.import(file.toUri()).finish()
    }

    // Joining would block the main thread, which the view model works on
    private fun Job.finish() {
        while (!isCompleted) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
    }

    @Test
    fun `a key without a copy is only replaced with consent`() {
        import(otherKey)

        assertTrue(viewModel.needsConsent)
        assertEquals(key.sha256, currentKey)

        viewModel.replaceKey().finish()

        assertFalse(viewModel.needsConsent)
        assertEquals(otherKey.sha256, currentKey)
    }

    @Test
    fun `a key with a copy is replaced at once`() {
        runBlocking { keystoreManager.export(ByteArrayOutputStream()) }

        import(otherKey)

        assertFalse(viewModel.needsConsent)
        assertEquals(otherKey.sha256, currentKey)
    }

    @Test
    fun `the same key replaces nothing`() {
        import(key)

        assertFalse(viewModel.needsConsent)
        assertEquals(key.sha256, currentKey)
    }

    private companion object {
        val key by lazy { SigningKeyFixture() }
        val otherKey by lazy { SigningKeyFixture() }
    }
}
