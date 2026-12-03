package com.example.crypto

import android.content.Context
import com.example.model.SigningKeyInfo
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Calendar
import java.util.Date

data class LoadedSigningIdentity(
    val alias: String,
    val privateKey: PrivateKey,
    val certificate: X509Certificate
)

class KeystoreManager private constructor(
    private val keystoreDir: File,
    private val prefs: android.content.SharedPreferences?
) {

    constructor(context: Context) : this(
        keystoreDir = File(context.filesDir, "keystores").apply { mkdirs() },
        prefs = context.getSharedPreferences("zipbuilder_keystore_prefs", Context.MODE_PRIVATE)
    )

    internal constructor(customKeystoreDir: File) : this(
        keystoreDir = customKeystoreDir.apply { mkdirs() },
        prefs = null
    )

    private val keystoreFile = File(keystoreDir, "zipbuilder_keys.p12")
    private val activeAliasFallbackFile = File(keystoreDir, "active_alias.txt")
    private val storePassword = charArrayOf('z', 'i', 'p', 'b', 'u', 'i', 'l', 'd', 'e', 'r', '_', 'p', '1', '2')

    companion object {
        const val DEFAULT_ALIAS = "zipbuilder_release"
        private const val PREF_ACTIVE_ALIAS = "active_signing_alias"

        private const val OID_CN = "2.5.4.3"
        private const val OID_ORG = "2.5.4.10"
        private const val OID_COUNTRY = "2.5.4.6"
        private const val OID_SHA256_WITH_RSA = "1.2.840.113549.1.1.11"
    }

    @Synchronized
    fun ensureDefaultKeyExists() {
        val ks = loadOrCreateKeyStore()
        if (!ks.containsAlias(DEFAULT_ALIAS)) {
            generateAndStoreKey(
                alias = DEFAULT_ALIAS,
                commonName = "ZipBuilder Release",
                organization = "Herabarman Studio",
                country = "BD",
                validityYears = 25
            )
        }
        if (prefs != null) {
            if (prefs.getString(PREF_ACTIVE_ALIAS, null) == null) {
                prefs.edit().putString(PREF_ACTIVE_ALIAS, DEFAULT_ALIAS).apply()
            }
        } else if (!activeAliasFallbackFile.exists()) {
            activeAliasFallbackFile.writeText(DEFAULT_ALIAS)
        }
    }

    @Synchronized
    fun listSigningKeys(): List<SigningKeyInfo> {
        ensureDefaultKeyExists()
        val ks = loadOrCreateKeyStore()
        val activeAlias = getActiveAlias()
        val result = mutableListOf<SigningKeyInfo>()
        val aliases = ks.aliases()
        while (aliases.hasMoreElements()) {
            val alias = aliases.nextElement()
            val cert = ks.getCertificate(alias) as? X509Certificate ?: continue
            val principal = cert.subjectX500Principal.name
            val cn = extractDnField(principal, "CN") ?: alias
            val org = extractDnField(principal, "O") ?: "ZipBuilder"
            result.add(
                SigningKeyInfo(
                    alias = alias,
                    commonName = cn,
                    organization = org,
                    sha256Fingerprint = digestHex(cert.encoded, "SHA-256"),
                    sha1Fingerprint = digestHex(cert.encoded, "SHA-1"),
                    validUntilMillis = cert.notAfter.time,
                    isDefault = alias == activeAlias
                )
            )
        }
        return result.sortedByDescending { it.isDefault }
    }

    fun getActiveAlias(): String {
        if (prefs != null) {
            return prefs.getString(PREF_ACTIVE_ALIAS, DEFAULT_ALIAS) ?: DEFAULT_ALIAS
        }
        return if (activeAliasFallbackFile.exists()) {
            activeAliasFallbackFile.readText().trim().ifBlank { DEFAULT_ALIAS }
        } else {
            DEFAULT_ALIAS
        }
    }

    fun setActiveAlias(alias: String) {
        if (prefs != null) {
            prefs.edit().putString(PREF_ACTIVE_ALIAS, alias).apply()
        } else {
            activeAliasFallbackFile.writeText(alias)
        }
    }

    @Synchronized
    fun loadIdentity(alias: String? = null): LoadedSigningIdentity {
        ensureDefaultKeyExists()
        val targetAlias = alias ?: getActiveAlias()
        val ks = loadOrCreateKeyStore()
        val resolvedAlias = if (ks.containsAlias(targetAlias)) targetAlias else DEFAULT_ALIAS
        val key = ks.getKey(resolvedAlias, storePassword) as PrivateKey
        val cert = ks.getCertificate(resolvedAlias) as X509Certificate
        return LoadedSigningIdentity(resolvedAlias, key, cert)
    }

    @Synchronized
    fun generateAndStoreKey(
        alias: String,
        commonName: String,
        organization: String,
        country: String = "US",
        validityYears: Int = 25
    ): SigningKeyInfo {
        val cleanAlias = alias.trim().lowercase().replace(Regex("[^a-z0-9_-]"), "_")
            .ifBlank { "key_${System.currentTimeMillis()}" }

        val keyGen = KeyPairGenerator.getInstance("RSA")
        keyGen.initialize(2048, SecureRandom())
        val keyPair = keyGen.generateKeyPair()

        val now = Date()
        val cal = Calendar.getInstance().apply {
            time = now
            add(Calendar.YEAR, validityYears.coerceIn(1, 50))
        }
        val notAfter = cal.time

        val serial = BigInteger(63, SecureRandom()).abs().max(BigInteger.ONE)
        val subjectDn = DerEncoder.rdnSequence(
            listOf(
                OID_CN to commonName.ifBlank { cleanAlias },
                OID_ORG to organization.ifBlank { "ZipBuilder" },
                OID_COUNTRY to country.take(2).uppercase().ifBlank { "US" }
            )
        )

        val tbsCertificate = DerEncoder.sequence(
            DerEncoder.explicitTag(0, DerEncoder.integer(2)), // v3
            DerEncoder.integer(serial),
            DerEncoder.algorithmIdentifier(OID_SHA256_WITH_RSA),
            subjectDn, // issuer == subject (self-signed)
            DerEncoder.sequence(
                DerEncoder.x509Time(now),
                DerEncoder.x509Time(notAfter)
            ),
            subjectDn,
            keyPair.public.encoded
        )

        val sig = Signature.getInstance("SHA256withRSA").apply {
            initSign(keyPair.private)
            update(tbsCertificate)
        }.sign()

        val fullCertDer = DerEncoder.sequence(
            tbsCertificate,
            DerEncoder.algorithmIdentifier(OID_SHA256_WITH_RSA),
            DerEncoder.bitString(sig)
        )

        val certFactory = CertificateFactory.getInstance("X.509")
        val x509Cert = certFactory.generateCertificate(ByteArrayInputStream(fullCertDer)) as X509Certificate

        val ks = loadOrCreateKeyStore()
        ks.setKeyEntry(cleanAlias, keyPair.private, storePassword, arrayOf(x509Cert))
        saveKeyStore(ks)
        setActiveAlias(cleanAlias)

        return SigningKeyInfo(
            alias = cleanAlias,
            commonName = commonName.ifBlank { cleanAlias },
            organization = organization.ifBlank { "ZipBuilder" },
            sha256Fingerprint = digestHex(x509Cert.encoded, "SHA-256"),
            sha1Fingerprint = digestHex(x509Cert.encoded, "SHA-1"),
            validUntilMillis = x509Cert.notAfter.time,
            isDefault = true
        )
    }

    @Synchronized
    fun deleteKey(alias: String): Boolean {
        if (alias == DEFAULT_ALIAS) return false
        val ks = loadOrCreateKeyStore()
        if (!ks.containsAlias(alias)) return false
        ks.deleteEntry(alias)
        saveKeyStore(ks)
        if (getActiveAlias() == alias) {
            setActiveAlias(DEFAULT_ALIAS)
        }
        return true
    }

    private fun loadOrCreateKeyStore(): KeyStore {
        val ks = KeyStore.getInstance("PKCS12")
        if (keystoreFile.exists() && keystoreFile.length() > 0L) {
            FileInputStream(keystoreFile).use { fis ->
                ks.load(fis, storePassword)
            }
        } else {
            ks.load(null, storePassword)
        }
        return ks
    }

    private fun saveKeyStore(ks: KeyStore) {
        FileOutputStream(keystoreFile).use { fos ->
            ks.store(fos, storePassword)
        }
    }

    private fun extractDnField(dn: String, key: String): String? {
        val regex = Regex("(?:^|,\\s*)$key=([^,]+)")
        return regex.find(dn)?.groupValues?.getOrNull(1)?.trim()
    }

    private fun digestHex(bytes: ByteArray, algorithm: String): String {
        val digest = MessageDigest.getInstance(algorithm).digest(bytes)
        return digest.joinToString(":") { "%02X".format(it) }
    }
}
