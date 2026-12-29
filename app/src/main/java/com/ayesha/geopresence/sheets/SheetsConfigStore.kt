package com.ayesha.geopresence.sheets

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class SheetsConfig(val url: String, val token: String)

/**
 * Each teacher's Web App URL and secret token, encrypted with a key that never leaves the
 * phone's Android Keystore. Nothing here is written to Firestore or to the source code.
 */
class SheetsConfigStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun get(teacherUid: String): SheetsConfig? {
        val saved = prefs.getString(teacherUid, null) ?: return null
        return runCatching {
            val bytes = Base64.decode(saved, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, IV_SIZE))
            )
            val plain = cipher.doFinal(bytes.copyOfRange(IV_SIZE, bytes.size))
            val json = JSONObject(String(plain, Charsets.UTF_8))
            SheetsConfig(json.getString("url"), json.getString("token"))
        }.getOrNull()     // for example after a restore to a new phone: the teacher enters it again
    }

    fun save(teacherUid: String, config: SheetsConfig): Result<Unit> = runCatching {
        val json = JSONObject().put("url", config.url).put("token", config.token).toString()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val bytes = cipher.iv + cipher.doFinal(json.toByteArray(Charsets.UTF_8))
        val saved = prefs.edit()
            .putString(teacherUid, Base64.encodeToString(bytes, Base64.NO_WRAP))
            .commit()
        check(saved) { "The phone could not save the settings." }
    }

    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    private companion object {
        const val PREFS_NAME = "sheets_sync_config"
        const val KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "geopresence_sheets_config"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
    }
}