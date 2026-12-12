package com.fire17.parentcontrol.parent.watchinstall

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.fire17.parentcontrol.parent.logic.AdbWire
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.security.spec.RSAKeyGenParameterSpec
import javax.security.auth.x500.X500Principal

/**
 * -Pnext only. This phone's ADB identity for the watch: an RSA-2048 key pair made INSIDE the Android Keystore,
 * non-exportable (the private key never exists outside the secure hardware / keystore daemon, never in a file, a log
 * or an exception). Created only by [create], which only the "Pair" button reaches (WatchInstallGate). [forget] deletes it.
 * The watch learns only the PUBLIC key (at pairing) and accepts this phone later because TLS proves the private key.
 */
object AdbKey {
    const val ALIAS = "parentcontrol.watch.adb"
    private const val STORE = "AndroidKeyStore"

    class Loaded(val privateKey: PrivateKey, val publicKey: RSAPublicKey, val certificate: X509Certificate)

    fun exists(): Boolean = try { store().containsAlias(ALIAS) } catch (e: Exception) { false }

    /** The key pair, or null when none exists (never creates one). */
    fun load(): Loaded? = try {
        val ks = store()
        val priv = ks.getKey(ALIAS, null) as? PrivateKey
        val cert = ks.getCertificate(ALIAS) as? X509Certificate
        val pub = cert?.publicKey as? RSAPublicKey
        if (priv != null && cert != null && pub != null) Loaded(priv, pub, cert) else null
    } catch (e: Exception) { null }

    /** Creates the key pair if there is none. Only on "Pair". */
    fun create(): Loaded? {
        load()?.let { return it }
        return try {
            val g = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, STORE)
            g.initialize(
                // WIDER THAN NEEDED, on purpose for the first real try (lead's ok, 2026-12-13): TLS 1.3 client auth only
                // needs an RSA-PSS SIGNATURE. But nobody has yet seen which path Conscrypt takes with a Keystore key on the
                // owner's phone: a Signature (SHA-256 + PSS) or a raw RSA private operation with the padding done by
                // BoringSSL itself, which the Keystore only allows as PURPOSE_DECRYPT + ENCRYPTION_PADDING_NONE +
                // DIGEST_NONE. So both are allowed on THIS key. It never leaves the Keystore, and is used for nothing but
                // the TLS handshake with the paired watch. If the handshake fails at our certificate, the page shows
                // CLIENT_KEY_FAILED with the exception class; once a device shows which path works, narrow this to it.
                // FIELD RESULT 2026-12-13: these exact parameters WORKED on the owner's phone with his Galaxy Watch (pair,
                // TLS connect, install). Which signing path Conscrypt took is still unknown, so nothing is narrowed yet.
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_DECRYPT)
                    .setAlgorithmParameterSpec(RSAKeyGenParameterSpec(2048, RSAKeyGenParameterSpec.F4))
                    .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA384, KeyProperties.DIGEST_SHA512)
                    .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PSS, KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE, KeyProperties.ENCRYPTION_PADDING_RSA_PKCS1)
                    .setRandomizedEncryptionRequired(false)
                    .setCertificateSubject(X500Principal("CN=parentcontrol"))
                    .setCertificateSerialNumber(BigInteger.ONE)
                    .build()
            )
            g.generateKeyPair()
            load()
        } catch (e: Exception) { null }
    }

    /** Deletes the key pair ("Forget this watch"). */
    fun forget() { try { store().deleteEntry(ALIAS) } catch (e: Exception) { } }

    private fun store(): KeyStore = KeyStore.getInstance(STORE).apply { load(null) }

    /** adb's public key line: base64(android_pubkey struct) + " " + name + NUL (adb's adb_auth / android_pubkey.cpp). */
    fun adbPublicKey(key: RSAPublicKey, name: String): ByteArray {
        val b64 = Base64.encodeToString(AdbWire.androidPubkey(key.modulus, key.publicExponent), Base64.NO_WRAP).toByteArray(Charsets.US_ASCII)
        return b64 + " $name\u0000".toByteArray(Charsets.UTF_8)
    }
}
