/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.patcher.runtime.jvm

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.Certificate

/**
 * The certificate authorities of the system as a file the JVM reads, for patches that download over
 * HTTPS. The runtime ships none of its own, so that it trusts what the device does.
 *
 * Written by hand as JKS: Android cannot write that format, and the JVM does not take the
 * certificates of a PKCS12 file that Android writes as trusted.
 */
object JvmTrustStore {
    /** The type of the file, for `javax.net.ssl.trustStoreType`. */
    const val TYPE = "JKS"

    /** The password Java gives its own trust store, which patches that open the file expect. */
    const val PASSWORD = "changeit"

    private const val SYSTEM_STORE = "AndroidCAStore"
    // Apps do not trust what the user installed by default, so neither does the JVM
    private const val SYSTEM_ALIAS_PREFIX = "system:"

    private const val MAGIC = 0xFEEDFEED.toInt()
    private const val VERSION = 2
    private const val TRUSTED_CERTIFICATE_TAG = 2
    private const val DIGEST_SALT = "Mighty Aphrodite"

    /** The authorities of the system the user left turned on, by alias. */
    fun systemCertificates(): Map<String, Certificate> {
        val store = KeyStore.getInstance(SYSTEM_STORE).apply { load(null) }
        return store.aliases().asSequence()
            .filter { it.startsWith(SYSTEM_ALIAS_PREFIX) }
            .mapNotNull { alias -> store.getCertificate(alias)?.let { alias to it } }
            .toMap()
    }

    /** Writes [certificates] to [target], going through [staging] so a JVM never reads half a file. */
    fun write(certificates: Map<String, Certificate>, target: File, staging: File) {
        if (certificates.isEmpty()) throw IOException("No certificates to trust")
        staging.writeBytes(encode(certificates))
        if (!staging.renameTo(target)) throw IOException("Could not move the trust store into $target")
    }

    internal fun encode(certificates: Map<String, Certificate>): ByteArray {
        val content = ByteArrayOutputStream()
        val output = DataOutputStream(content)
        output.writeInt(MAGIC)
        output.writeInt(VERSION)
        output.writeInt(certificates.size)
        certificates.forEach { (alias, certificate) ->
            val encoded = certificate.encoded
            output.writeInt(TRUSTED_CERTIFICATE_TAG)
            output.writeUTF(alias)
            // The creation date, which nothing reads
            output.writeLong(0)
            output.writeUTF(certificate.type)
            output.writeInt(encoded.size)
            output.write(encoded)
        }

        val digest = MessageDigest.getInstance("SHA-1").run {
            update(PASSWORD.toByteArray(Charsets.UTF_16BE))
            update(DIGEST_SALT.toByteArray())
            digest(content.toByteArray())
        }
        output.write(digest)
        return content.toByteArray()
    }
}
