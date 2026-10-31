package com.listo.pos.ecf

import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.X509Certificate
import java.util.Base64

/** Pluggable XML signer. Signature algorithm (RSA-SHA256, SHA-256 digest, Reference URI="") VERIFIED from DGII "Firmado de e-CF". */
interface XmlSigner {
    data class Signed(val xml: String, val signatureValue: String, val securityCode: String)
    /** [canonicalXml] must be the C14N form of the document (EcfXmlBuilder output). [rootTag] is the document element. */
    fun sign(canonicalXml: String, rootTag: String): Signed
}

/**
 * Enveloped XMLDSig with inclusive C14N, RSA-SHA256, SHA-256, Reference URI="".
 * Works because our builder emits XML that is already canonical; verified in unit tests with the JDK's standard
 * javax.xml.crypto validator. Whether DGII also requires a specific KeyInfo layout or C14N variant: UNVERIFIED.
 */
class RsaXmlDsigSigner(private val key: () -> PrivateKey, private val cert: () -> X509Certificate) : XmlSigner {
    override fun sign(canonicalXml: String, rootTag: String): XmlSigner.Signed {
        val digest = b64(MessageDigest.getInstance("SHA-256").digest(canonicalXml.toByteArray(Charsets.UTF_8)))
        val siBody = "<CanonicalizationMethod Algorithm=\"http://www.w3.org/TR/2001/REC-xml-c14n-20010315\"></CanonicalizationMethod>" +
            "<SignatureMethod Algorithm=\"http://www.w3.org/2001/04/xmldsig-more#rsa-sha256\"></SignatureMethod>" +
            "<Reference URI=\"\"><Transforms><Transform Algorithm=\"http://www.w3.org/2000/09/xmldsig#enveloped-signature\"></Transform></Transforms>" +
            "<DigestMethod Algorithm=\"http://www.w3.org/2001/04/xmlenc#sha256\"></DigestMethod><DigestValue>$digest</DigestValue></Reference>"
        val siCanonical = "<SignedInfo xmlns=\"http://www.w3.org/2000/09/xmldsig#\">$siBody</SignedInfo>"
        val sig = Signature.getInstance("SHA256withRSA").apply { initSign(key()); update(siCanonical.toByteArray(Charsets.UTF_8)) }.sign()
        val sv = b64(sig)
        val block = "<Signature xmlns=\"http://www.w3.org/2000/09/xmldsig#\"><SignedInfo>$siBody</SignedInfo><SignatureValue>$sv</SignatureValue>" +
            "<KeyInfo><X509Data><X509Certificate>${b64(cert().encoded)}</X509Certificate></X509Data></KeyInfo></Signature>"
        val end = "</$rootTag>"
        require(canonicalXml.endsWith(end))
        val xml = canonicalXml.dropLast(end.length) + block + end
        return XmlSigner.Signed(xml, sv, securityCode(sv))
    }
    companion object {
        private fun b64(b: ByteArray) = Base64.getEncoder().encodeToString(b)
        /** CodigoSeguridad = "primeros seis dígitos del hash del SignatureValue". Interpreted as first 6 chars of SignatureValue (UNVERIFIED). */
        fun securityCode(signatureValue: String) = signatureValue.take(6)
    }
}

/** Placeholder used when no certificate is installed. Never produces a fiscally valid document. */
object NoSigner : XmlSigner {
    override fun sign(canonicalXml: String, rootTag: String) = throw IllegalStateException("No signing certificate installed")
}

/** Pluggable XSD validation. Android has no XSD SchemaFactory, so the default only checks structure. UNVERIFIED vs official XSD. */
interface XsdValidator { fun validate(xml: String, type: Int): List<String> }

object StructuralValidator : XsdValidator {
    private val required = listOf("Version", "TipoeCF", "eNCF", "RNCEmisor", "RazonSocialEmisor", "FechaEmision", "MontoTotal", "DetallesItems")
    override fun validate(xml: String, type: Int): List<String> {
        val errs = required.filter { !xml.contains("<$it>") }.map { "missing $it" }.toMutableList()
        if (type == 31 && !xml.contains("<RNCComprador>")) errs += "missing RNCComprador"
        if (type == 34 && !xml.contains("<NCFModificado>")) errs += "missing NCFModificado"
        return errs
    }
}
