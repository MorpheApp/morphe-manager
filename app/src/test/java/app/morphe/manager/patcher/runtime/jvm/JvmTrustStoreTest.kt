/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.patcher.runtime.jvm

import java.io.IOException
import java.security.KeyStore
import java.security.cert.Certificate
import java.security.cert.X509Certificate
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

/** The patcher JVM has to read the trust store the app writes, or no patch can download over HTTPS. */
class JvmTrustStoreTest {
    private val directory = createTempDirectory("trust-store").toFile()
    private val target = directory.resolve("cacerts")
    private val staging = directory.resolve("cacerts.staging")

    private val certificates: Map<String, Certificate> = acceptedIssuers(null)
        .mapIndexed { index, certificate -> "system:$index.0" to certificate }
        .toMap()

    @AfterTest
    fun deleteDirectory() {
        directory.deleteRecursively()
    }

    private fun acceptedIssuers(store: KeyStore?): List<X509Certificate> {
        val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(store) }
        return factory.trustManagers.filterIsInstance<X509TrustManager>().single().acceptedIssuers.toList()
    }

    private fun load(password: String?) = KeyStore.getInstance(JvmTrustStore.TYPE).apply {
        target.inputStream().use { load(it, password?.toCharArray()) }
    }

    @Test
    fun `the JVM trusts every certificate written`() {
        JvmTrustStore.write(certificates, target, staging)

        // Without a password, as the JVM opens it, and with the one that also checks the digest
        listOf(null, JvmTrustStore.PASSWORD).forEach { password ->
            val store = load(password)
            assertEquals(certificates, store.aliases().asSequence().associateWith { store.getCertificate(it) })
            assertEquals(certificates.values.toSet(), acceptedIssuers(store).toSet<Certificate>())
        }
        assertFalse(staging.exists())
    }

    @Test
    fun `a store without certificates is not written`() {
        assertFailsWith<IOException> { JvmTrustStore.write(emptyMap(), target, staging) }
        assertFalse(target.exists())
    }
}
