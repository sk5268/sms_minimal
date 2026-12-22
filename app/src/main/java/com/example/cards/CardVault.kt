package com.example.cards

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Cards in one AES-GCM encrypted file. It lives in `noBackupFilesDir`, so it is never part of
 * Android backup or device transfer, and nothing here talks to the cloud.
 */
class CardVault(private val file: File, private val key: () -> SecretKey) {

    /** Null when nothing was ever saved. Throws if the file is there but cannot be read. */
    fun load(): List<CreditCard>? {
        val atomic = AtomicFile(file)
        val bytes = try {
            atomic.readFully()
        } catch (e: java.io.FileNotFoundException) {
            return null
        }
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, IV_BYTES))
        return CreditCard.decode(String(cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES), Charsets.UTF_8))
    }

    fun save(cards: List<CreditCard>) {
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val sealed = cipher.iv + cipher.doFinal(CreditCard.encode(cards).toByteArray(Charsets.UTF_8))
        val atomic = AtomicFile(file)
        val out = atomic.startWrite()
        try {
            out.write(sealed)
            atomic.finishWrite(out)
        } catch (e: Exception) {
            atomic.failWrite(out)
            throw e
        }
    }

    companion object {
        private const val TRANSFORM = "AES/GCM/NoPadding"
        private const val IV_BYTES = 12
        private const val ALIAS = "credit_cards"

        fun of(context: Context) = CardVault(File(context.noBackupFilesDir, "cards.bin"), ::keystoreKey)

        private fun keystoreKey(): SecretKey {
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
            return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
                init(
                    KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setKeySize(256)
                        .build()
                )
                generateKey()
            }
        }
    }
}
