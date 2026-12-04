package com.familyguard.child.router

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Router login details, kept only on this phone, encrypted with a key from the Android Keystore
 * (the key cannot be exported). Never sent to the FamilyGuard server or anywhere else.
 */
class RouterVault(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("router_vault", Context.MODE_PRIVATE)

    data class Saved(val address: String, val username: String, val password: String)

    fun save(s: Saved) {
        prefs.edit()
            .putString("address", s.address)
            .putString("username", encrypt(s.username))
            .putString("password", encrypt(s.password))
            .apply()
    }

    fun load(): Saved? {
        val address = prefs.getString("address", null) ?: return null
        val user = prefs.getString("username", null)?.let(::decrypt) ?: return null
        val pass = prefs.getString("password", null)?.let(::decrypt) ?: return null
        return Saved(address, user, pass)
    }

    fun clear() = prefs.edit().clear().apply()

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    private fun encrypt(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val out = c.iv + c.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(out, Base64.NO_WRAP)
    }

    private fun decrypt(stored: String): String? = runCatching {
        val all = Base64.decode(stored, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, all, 0, 12)) }
        String(c.doFinal(all, 12, all.size - 12), Charsets.UTF_8)
    }.getOrNull()

    private companion object {
        const val ALIAS = "familyguard_router_vault"
    }
}
