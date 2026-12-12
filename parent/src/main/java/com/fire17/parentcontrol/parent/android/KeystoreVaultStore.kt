package com.fire17.parentcontrol.parent.android

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import com.fire17.parentcontrol.parent.logic.Vault
import com.fire17.parentcontrol.parent.logic.VaultCodec
import com.fire17.parentcontrol.parent.logic.VaultStore
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The [Vault] (children, their secret endpoint ids, this phone's iroh key, pending changes) encrypted
 * at rest: AES-256-GCM with a non-exportable key in the Android Keystore. File = 1 version byte +
 * 12-byte IV + ciphertext, written atomically ([AtomicFile]). Platform APIs only, no library.
 *
 * Backups are off in the manifest (allowBackup=false); the Keystore key never leaves the phone
 * anyway, so a copied file is unreadable elsewhere.
 */
class KeystoreVaultStore(context: Context) : VaultStore {
    private val file = AtomicFile(File(context.filesDir, FILE_NAME))

    override fun load(): VaultStore.Loaded {
        val bytes = try {
            if (!file.baseFile.exists()) return VaultStore.Loaded(Vault.EMPTY, corrupt = false)
            file.readFully()
        } catch (e: Exception) {
            return VaultStore.Loaded(Vault.EMPTY, corrupt = true)
        }
        return try {
            VaultStore.Loaded(VaultCodec.decode(decrypt(bytes)), corrupt = false)
        } catch (e: Exception) {
            // Unreadable (key lost after a device reset of the Keystore, or damage). Keep the file
            // untouched until the next successful save, and tell the parent.
            VaultStore.Loaded(Vault.EMPTY, corrupt = true)
        }
    }

    @Synchronized
    override fun save(vault: Vault): Boolean {
        val out = try { file.startWrite() } catch (e: Exception) { return false }
        return try {
            out.write(encrypt(VaultCodec.encode(vault)))
            file.finishWrite(out)
            true
        } catch (e: Exception) {
            file.failWrite(out)
            false
        }
    }

    @Synchronized
    override fun quarantine(): Boolean {
        val base = file.baseFile
        if (!base.exists()) return true
        val bad = File(base.parentFile, "$FILE_NAME.bad")
        if (bad.exists()) bad.renameTo(File(base.parentFile, "$FILE_NAME.bad.${System.currentTimeMillis()}"))
        return base.renameTo(bad)
    }

    private fun encrypt(text: String): ByteArray {
        val c = Cipher.getInstance(TRANSFORMATION)
        c.init(Cipher.ENCRYPT_MODE, key())
        val iv = c.iv
        val ct = c.doFinal(text.toByteArray(Charsets.UTF_8))
        return byteArrayOf(FORMAT) + iv + ct
    }

    private fun decrypt(b: ByteArray): String {
        require(b.size > 1 + IV_BYTES && b[0] == FORMAT) { "vault format" }
        val c = Cipher.getInstance(TRANSFORMATION)
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 1, IV_BYTES))
        return String(c.doFinal(b, 1 + IV_BYTES, b.size - 1 - IV_BYTES), Charsets.UTF_8)
    }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    private companion object {
        const val FILE_NAME = "vault.bin"
        const val KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "pcontrol-parent-vault"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val FORMAT: Byte = 1
    }
}
