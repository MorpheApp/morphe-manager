/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.backup

import android.app.Application
import androidx.core.net.toUri
import app.morphe.manager.data.platform.Filesystem
import app.morphe.manager.data.room.AppDatabase
import app.morphe.manager.di.startAppKoin
import app.morphe.manager.domain.manager.KeystoreManager
import app.morphe.manager.domain.manager.PreferencesManager
import app.morphe.manager.domain.manager.SigningKeyFixture
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.koin.core.context.stopKoin
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The copies in the backup folder outlive the record of them, which goes with the data of Morphe. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class SigningKeyBackupTest {
    private val app = RuntimeEnvironment.getApplication()
    private val koin = startAppKoin(app)
    private val folder = Files.createTempDirectory("morphe-backup").toFile()

    @AfterTest
    fun cleanUp() {
        koin.get<AppDatabase>().close()
        stopKoin()
        folder.deleteRecursively()
    }

    @Test
    fun `a key in the backup folder has a copy`() = runBlocking<Unit> {
        koin.get<Filesystem>().keystoreFile.writeBytes(SigningKeyFixture().keystore)
        val prefs = koin.get<PreferencesManager>()
        prefs.autoBackupFolder.update(folder.toUri().toString())
        prefs.autoBackupSigningKey.update(true)
        val keystoreManager = koin.get<KeystoreManager>()
        val autoBackup = koin.get<AutoBackup>()
        val key = assertNotNull(keystoreManager.signingKeyInfo())
        assertNull(autoBackup.signingKeyCopiedAt(key))

        assertTrue(autoBackup.backUp(force = true))

        assertNotNull(autoBackup.signingKeyCopiedAt(key))
        assertNull(autoBackup.signingKeyCopiedAt(key.copy(sha256 = key.sha256.reversed())))
        assertNotNull(keystoreManager.signingKeyInfo()?.copiedAt)
    }
}
