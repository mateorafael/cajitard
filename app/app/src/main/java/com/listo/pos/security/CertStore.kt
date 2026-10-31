package com.listo.pos.security

import android.security.keystore.KeyProperties
import android.security.keystore.KeyProtection
import java.io.ByteArrayInputStream
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate

/**
 * The business owner's own signing certificate (.p12) is imported into Android Keystore.
 * Nothing is embedded in the app; the .p12 bytes and password are never written to disk or the database.
 */
object CertStore {
    const val ALIAS = "listo_ecf_signing"
    private fun ks() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    data class Info(val subject: String, val issuer: String, val notAfter: java.util.Date)
    sealed interface ImportResult { data class Ok(val info: Info) : ImportResult; data class Error(val key: String, val detail: String?) : ImportResult }

    fun import(p12: ByteArray, password: CharArray): ImportResult = try {
        val src = KeyStore.getInstance("PKCS12").apply { load(ByteArrayInputStream(p12), password) }
        val alias = src.aliases().toList().firstOrNull { src.isKeyEntry(it) } ?: return ImportResult.Error("cert_err_nokey", null)
        val key = src.getKey(alias, password) as PrivateKey
        val chain = src.getCertificateChain(alias)
        val leaf = chain[0] as X509Certificate
        leaf.checkValidity()
        ks().setEntry(ALIAS, KeyStore.PrivateKeyEntry(key, chain),
            KeyProtection.Builder(KeyProperties.PURPOSE_SIGN).setDigests(KeyProperties.DIGEST_SHA256)
                .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1).build())
        ImportResult.Ok(Info(leaf.subjectX500Principal.name, leaf.issuerX500Principal.name, leaf.notAfter))
    } catch (e: java.security.cert.CertificateExpiredException) { ImportResult.Error("cert_err_expired", e.message)
    } catch (e: java.io.IOException) { ImportResult.Error("cert_err_password", e.message)
    } catch (e: Exception) { ImportResult.Error("cert_err_generic", e.message) } finally { password.fill('\u0000') }

    fun has(): Boolean = runCatching { ks().containsAlias(ALIAS) }.getOrDefault(false)
    fun key(): PrivateKey = ks().getKey(ALIAS, null) as PrivateKey
    fun cert(): X509Certificate = ks().getCertificate(ALIAS) as X509Certificate
    fun info(): Info? = runCatching { cert().let { Info(it.subjectX500Principal.name, it.issuerX500Principal.name, it.notAfter) } }.getOrNull()
    fun remove() = runCatching { ks().deleteEntry(ALIAS) }

    // ---- small secrets (provider API key): AES-256-GCM key that never leaves Android Keystore ----
    private const val AES = "listo_secret_aes"
    private fun aes(): javax.crypto.SecretKey {
        (ks().getKey(AES, null) as? javax.crypto.SecretKey)?.let { return it }
        val g = javax.crypto.KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(android.security.keystore.KeyGenParameterSpec.Builder(AES, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        return g.generateKey()
    }
    fun encrypt(plain: String): String {
        val c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding").apply { init(javax.crypto.Cipher.ENCRYPT_MODE, aes()) }
        val b = c.iv + c.doFinal(plain.toByteArray(Charsets.UTF_8))
        return "k1:" + java.util.Base64.getEncoder().encodeToString(b)
    }
    fun decrypt(stored: String): String {
        if (!stored.startsWith("k1:")) return stored
        val b = java.util.Base64.getDecoder().decode(stored.removePrefix("k1:"))
        val c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding").apply { init(javax.crypto.Cipher.DECRYPT_MODE, aes(), javax.crypto.spec.GCMParameterSpec(128, b, 0, 12)) }
        return String(c.doFinal(b, 12, b.size - 12), Charsets.UTF_8)
    }
}
