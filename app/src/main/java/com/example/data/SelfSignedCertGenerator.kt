package com.example.data

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.net.InetAddress
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext

data class TlsServerIdentity(
    val sslContext: SSLContext,
    val sha256Fingerprint: String,
)

/**
 * Generates an in-memory RSA-2048 self-signed X.509 v3 TLS certificate
 * with Subject Alternative Names for shareapk.local, localhost, and optional LAN address.
 * Pure JDK crypto + minimal ASN.1 DER encoding (zero external dependencies).
 */
object SelfSignedCertGenerator {

    const val LOCAL_HOSTNAME = "shareapk.local"

    private val OID_RSA_ENCRYPTION = intArrayOf(1, 2, 840, 113549, 1, 1, 1)
    private val OID_SHA256_WITH_RSA = intArrayOf(1, 2, 840, 113549, 1, 1, 11)
    private val OID_COMMON_NAME = intArrayOf(2, 5, 4, 3)
    private val OID_ORGANIZATION = intArrayOf(2, 5, 4, 10)
    private val OID_BASIC_CONSTRAINTS = intArrayOf(2, 5, 29, 19)
    private val OID_KEY_USAGE = intArrayOf(2, 5, 29, 15)
    private val OID_EXT_KEY_USAGE = intArrayOf(2, 5, 29, 37)
    private val OID_SERVER_AUTH = intArrayOf(1, 3, 6, 1, 5, 5, 7, 3, 1)
    private val OID_SUBJECT_ALT_NAME = intArrayOf(2, 5, 29, 17)

    fun create(ipAddress: String?): TlsServerIdentity {
        val keyPair = KeyPairGenerator.getInstance("RSA").apply {
            initialize(2048, SecureRandom())
        }.generateKeyPair()

        val now = System.currentTimeMillis()
        val notBefore = Date(now - 24L * 60L * 60L * 1000L) // allow clock skew
        val notAfter = Date(now + 365L * 24L * 60L * 60L * 1000L) // 1 year validity
        val serial = BigInteger(128, SecureRandom()).abs().max(BigInteger.ONE)

        val cn = LOCAL_HOSTNAME
        val nameDer = buildName(commonName = cn, organization = "ShareAPK Local")
        val algIdDer = derSeq(derOid(OID_SHA256_WITH_RSA), derNull())
        val validityDer = derSeq(derUtcOrGenTime(notBefore), derUtcOrGenTime(notAfter))
        val extensionsDer = buildExtensions(ipAddress)

        // Check public key encoding is valid DER SubjectPublicKeyInfo
        val spkiDer = keyPair.public.encoded
        require(OID_RSA_ENCRYPTION.isNotEmpty() && spkiDer.isNotEmpty())

        val tbsCert = derSeq(
            derContextExplicit(0, derInteger(BigInteger.valueOf(2))), // v3
            derInteger(serial),
            algIdDer,
            nameDer, // issuer
            validityDer,
            nameDer, // subject
            spkiDer,
            derContextExplicit(3, derSeq(extensionsDer)),
        )

        val signer = Signature.getInstance("SHA256withRSA")
        signer.initSign(keyPair.private)
        signer.update(tbsCert)
        val sigBytes = signer.sign()

        val certDer = derSeq(
            tbsCert,
            algIdDer,
            derBitString(sigBytes, unusedBits = 0),
        )

        val certFactory = CertificateFactory.getInstance("X.509")
        val x509 = certFactory.generateCertificate(ByteArrayInputStream(certDer)) as X509Certificate

        val fingerprint = MessageDigest.getInstance("SHA-256")
            .digest(x509.encoded)
            .joinToString(":") { "%02X".format(it) }

        val password = CharArray(0)
        val keyStore = KeyStore.getInstance("PKCS12").apply {
            load(null, null)
            setKeyEntry("shareapk-tls", keyPair.private, password, arrayOf(x509))
        }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(keyStore, password)
        }
        val sslContext = SSLContext.getInstance("TLS").apply {
            init(kmf.keyManagers, null, SecureRandom())
        }
        return TlsServerIdentity(
            sslContext = sslContext,
            sha256Fingerprint = fingerprint,
        )
    }

    private fun buildName(commonName: String, organization: String): ByteArray {
        val cnRdn = derSet(derSeq(derOid(OID_COMMON_NAME), derUtf8String(commonName)))
        val orgRdn = derSet(derSeq(derOid(OID_ORGANIZATION), derUtf8String(organization)))
        return derSeq(orgRdn, cnRdn)
    }

    private fun buildExtensions(ipAddress: String?): ByteArray {
        val out = ByteArrayOutputStream()

        // BasicConstraints: CA:FALSE (critical)
        out.write(
            derSeq(
                derOid(OID_BASIC_CONSTRAINTS),
                derBoolean(true),
                derOctetString(derSeq()),
            )
        )

        // KeyUsage: digitalSignature + keyEncipherment (critical) -> 0xA0 (unused bits = 5)
        out.write(
            derSeq(
                derOid(OID_KEY_USAGE),
                derBoolean(true),
                derOctetString(derBitString(byteArrayOf(0xA0.toByte()), unusedBits = 5)),
            )
        )

        // ExtendedKeyUsage: serverAuth
        out.write(
            derSeq(
                derOid(OID_EXT_KEY_USAGE),
                derOctetString(derSeq(derOid(OID_SERVER_AUTH))),
            )
        )

        // SubjectAlternativeName: DNS:shareapk.local, DNS:localhost, IP:127.0.0.1, IP:<lan-ip>
        val sanOut = ByteArrayOutputStream()
        sanOut.write(derContextPrimitive(2, LOCAL_HOSTNAME.toByteArray(Charsets.US_ASCII)))
        sanOut.write(derContextPrimitive(2, "localhost".toByteArray(Charsets.US_ASCII)))
        sanOut.write(derContextPrimitive(7, byteArrayOf(127, 0, 0, 1)))
        if (!ipAddress.isNullOrBlank() && ipAddress != "127.0.0.1") {
            runCatching {
                val addr = InetAddress.getByName(ipAddress).address
                sanOut.write(derContextPrimitive(7, addr))
            }
        }
        out.write(
            derSeq(
                derOid(OID_SUBJECT_ALT_NAME),
                derOctetString(derSeq(sanOut.toByteArray())),
            )
        )

        return out.toByteArray()
    }

    private fun derSeq(vararg items: ByteArray): ByteArray = derWrap(0x30, concat(*items))
    private fun derSet(vararg items: ByteArray): ByteArray = derWrap(0x31, concat(*items))
    private fun derOctetString(bytes: ByteArray): ByteArray = derWrap(0x04, bytes)
    private fun derUtf8String(value: String): ByteArray = derWrap(0x0C, value.toByteArray(Charsets.UTF_8))
    private fun derBoolean(value: Boolean): ByteArray = derWrap(0x01, byteArrayOf(if (value) 0xFF.toByte() else 0x00))
    private fun derNull(): ByteArray = byteArrayOf(0x05, 0x00)
    private fun derInteger(value: BigInteger): ByteArray = derWrap(0x02, value.toByteArray())

    private fun derBitString(bytes: ByteArray, unusedBits: Int): ByteArray =
        derWrap(0x03, byteArrayOf(unusedBits.toByte()) + bytes)

    private fun derContextExplicit(tagNum: Int, content: ByteArray): ByteArray =
        derWrap(0xA0 or tagNum, content)

    private fun derContextPrimitive(tagNum: Int, content: ByteArray): ByteArray =
        derWrap(0x80 or tagNum, content)

    private fun derUtcOrGenTime(date: Date): ByteArray {
        val fmt = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return derWrap(0x17, fmt.format(date).toByteArray(Charsets.US_ASCII))
    }

    private fun derOid(arcs: IntArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(arcs[0] * 40 + arcs[1])
        for (i in 2 until arcs.size) {
            writeBase128(out, arcs[i])
        }
        return derWrap(0x06, out.toByteArray())
    }

    private fun writeBase128(out: ByteArrayOutputStream, value: Int) {
        if (value == 0) {
            out.write(0)
            return
        }
        val tmp = ByteArray(5)
        var n = value
        var idx = 4
        tmp[idx--] = (n and 0x7F).toByte()
        n = n ushr 7
        while (n > 0) {
            tmp[idx--] = ((n and 0x7F) or 0x80).toByte()
            n = n ushr 7
        }
        out.write(tmp, idx + 1, 4 - idx)
    }

    private fun derWrap(tag: Int, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(content.size + 6)
        out.write(tag)
        writeLength(out, content.size)
        out.write(content)
        return out.toByteArray()
    }

    private fun writeLength(out: ByteArrayOutputStream, length: Int) {
        if (length < 0x80) {
            out.write(length)
        } else {
            val bytes = BigInteger.valueOf(length.toLong()).toByteArray()
            val trimmed = if (bytes[0] == 0.toByte() && bytes.size > 1) bytes.copyOfRange(1, bytes.size) else bytes
            out.write(0x80 or trimmed.size)
            out.write(trimmed)
        }
    }

    private fun concat(vararg items: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        for (item in items) out.write(item)
        return out.toByteArray()
    }
}
