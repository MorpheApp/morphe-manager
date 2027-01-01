/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.domain.manager

import app.morphe.manager.util.sha256Fingerprint
import app.morphe.patcher.apk.ApkSigner
import java.io.ByteArrayOutputStream
import java.security.KeyStore
import java.util.Date
import kotlin.time.Duration.Companion.days

/** A signing key of its own in a [keystore] that opens with Morphe's default credentials. */
class SigningKeyFixture {
    private val pair = ApkSigner.newPrivateKeyCertificatePair(
        commonName = KeystoreManager.DEFAULT,
        validUntil = Date(System.currentTimeMillis() + 1.days.inWholeMilliseconds)
    )

    val certificate: ByteArray = pair.certificate.encoded

    val sha256: String = certificate.sha256Fingerprint()

    val keystore: ByteArray = ByteArrayOutputStream().also {
        ApkSigner.writeKeyStore(it, KeystoreManager.DEFAULT, mapOf(KeystoreManager.DEFAULT to pair))
    }.toByteArray()

    /** The key as [alias] in a keystore of another [type], which has a password of its own or none. */
    fun keystore(type: String, alias: String, keyPassword: String, storePassword: String?): ByteArray =
        ByteArrayOutputStream().also {
            KeyStore.getInstance(type).apply {
                load(null, null)
                setKeyEntry(alias, pair.privateKey, keyPassword.toCharArray(), arrayOf(pair.certificate))
                store(it, storePassword?.toCharArray())
            }
        }.toByteArray()
}
