package com.example.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONArray
import org.json.JSONObject

data class StoredAuth(val principal: AccountPrincipal, val refreshToken: String, val refreshExpiresAt: String)
data class TokenState(val current: StoredAuth? = null, val pendingRevocations: List<StoredAuth> = emptyList())
interface AuthTokenStore { fun read(): TokenState; fun write(state: TokenState) }

class SecureTokenStore(context: Context) : AuthTokenStore {
    private val prefs = context.getSharedPreferences("auth_secure_v1", Context.MODE_PRIVATE)
    private val alias = "quizai.auth.v1"
    private fun key(create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        check(create) { "Không thể mở thông tin phiên trên thiết bị này. Hãy đăng nhập lại." }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
        }.generateKey()
    }
    private fun encode(value: StoredAuth) = JSONObject().put("id", value.principal.id).put("username", value.principal.username)
        .put("refreshToken", value.refreshToken).put("expiresAt", value.refreshExpiresAt)
    private fun decode(value: JSONObject) = StoredAuth(AccountPrincipal(value.getString("id"), value.getString("username")),
        value.getString("refreshToken"), value.getString("expiresAt"))
    @Synchronized override fun read(): TokenState {
        val blob = prefs.getString("blob", null) ?: return TokenState()
        val bytes = Base64.decode(blob, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        val json = JSONObject(String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8))
        val pending = json.getJSONArray("pending")
        return TokenState(json.optJSONObject("current")?.let(::decode), (0 until pending.length()).map { decode(pending.getJSONObject(it)) })
    }
    @Synchronized override fun write(state: TokenState) {
        val json = JSONObject().put("pending", JSONArray().also { array -> state.pendingRevocations.forEach { array.put(encode(it)) } })
        state.current?.let { json.put("current", encode(it)) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key(true)) }
        val bytes = cipher.iv + cipher.doFinal(json.toString().toByteArray(Charsets.UTF_8))
        check(prefs.edit().putString("blob", Base64.encodeToString(bytes, Base64.NO_WRAP)).commit()) { "Không thể lưu phiên đăng nhập." }
    }
}
