package com.listo.pos.relay

import java.io.ByteArrayInputStream
import java.security.MessageDigest
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Base64

/**
 * Verifies an enveloped XMLDSig (RSA-SHA256, SHA-256, Reference URI="") when the document is already in canonical form.
 * Android has no javax.xml.crypto, so this is a minimal verifier. LIMITATION (UNVERIFIED): no full C14N, so a valid
 * signature from another system with different whitespace/attribute order can fail as "digest".
 */
object XmlSigVerifier {
    data class Result(val ok: Boolean, val reason: String? = null, val cert: X509Certificate? = null)
    private const val DSIG = "http://www.w3.org/2000/09/xmldsig#"

    fun stripDecl(xml: String) = xml.replace(Regex("^\\uFEFF?\\s*<\\?xml[^>]*\\?>\\s*", RegexOption.IGNORE_CASE), "")
    fun tag(xml: String, name: String): String? =
        Regex("<(?:[\\w-]+:)?$name(?:\\s[^>]*)?>([\\s\\S]*?)</(?:[\\w-]+:)?$name>").find(xml)?.groupValues?.get(1)?.trim()

    fun verify(xml: String, now: Long = System.currentTimeMillis()): Result {
        val body = stripDecl(xml)
        val m = Regex("<Signature\\b[\\s\\S]*</Signature>").find(body) ?: return Result(false, "sin_firma")
        val sig = m.value
        val unsigned = body.removeRange(m.range)
        val digest = tag(sig, "DigestValue"); val sv = tag(sig, "SignatureValue"); val certB64 = tag(sig, "X509Certificate")
        var si = Regex("<SignedInfo\\b[\\s\\S]*?</SignedInfo>").find(sig)?.value
        if (digest == null || sv == null || certB64 == null || si == null) return Result(false, "firma_incompleta")
        if (!si.startsWith("<SignedInfo xmlns=")) si = si.replaceFirst("<SignedInfo", "<SignedInfo xmlns=\"$DSIG\"")
        val calc = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(unsigned.toByteArray(Charsets.UTF_8)))
        if (calc != digest.filterNot(Char::isWhitespace)) return Result(false, "digest")
        val cert = runCatching {
            CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(Base64.getMimeDecoder().decode(certB64))) as X509Certificate
        }.getOrElse { return Result(false, "certificado") }
        val ok = runCatching {
            Signature.getInstance("SHA256withRSA").run { initVerify(cert.publicKey); update(si.toByteArray(Charsets.UTF_8)); verify(Base64.getMimeDecoder().decode(sv)) }
        }.getOrDefault(false)
        if (!ok) return Result(false, "firma")
        if (now < cert.notBefore.time || now > cert.notAfter.time) return Result(false, "certificado_vencido", cert)
        return Result(true, null, cert)
    }
}
