package dev.asmrmoon.data.local

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class SecureSessionStore(context: Context) : SessionStore {
    private val prefs = context.getSharedPreferences("site_session", Context.MODE_PRIVATE)
    override val clientId by lazy {
        prefs.getString("client", null) ?: UUID.randomUUID().toString().also { id ->
            prefs.edit { putString("client", id) }
        }
    }

    private fun key(): SecretKey {
        val alias = "dev.asmrmoon.session"
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build()
        return KeyGenerator.getInstance("AES", "AndroidKeyStore").run { init(spec); generateKey() }
    }

    override fun read(): String? {
        val value = prefs.getString("session", null) ?: return null
        return try {
            val bytes = Base64.decode(value, Base64.NO_WRAP)
            require(bytes.size > 12)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
            cipher.doFinal(bytes, 12, bytes.size - 12).decodeToString()
        } catch (_: GeneralSecurityException) {
            write(null)
            null
        } catch (_: IllegalArgumentException) {
            write(null)
            null
        }
    }

    override fun deviceDigest() = prefs.getString("device_digest", null)

    /** 离线恢复画幅时沿用登录设备摘要。旧会话没有摘要时等待账号确认，不借用游客的缓存。仅在 IO 线程调用。 */
    internal fun videoScope(username: String?): String? {
        if (!prefs.contains("session")) return "guest"
        return deviceDigest()?.let { "session:$it" }
            ?: username?.takeUnless { it == "已保存的账号" }?.let { "account:$it" }
    }

    override fun begin(token: String, deviceDigest: String?) = persist(token, deviceDigest)

    override fun write(token: String?) = persist(token, if (token != null) deviceDigest() else null)

    /** 登录时原子写入会话与设备摘要，令牌轮换不改变设备，退出同时清除。 */
    private fun persist(token: String?, digest: String?) {
        if (token == null) {
            // 账号仓库在 IO 线程调用。退出和失效清理需等写盘结束，避免进程随即终止又恢复旧身份。
            prefs.edit(commit = true) { remove("session"); remove("device_digest") }
            return
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.iv + cipher.doFinal(token.encodeToByteArray())
        prefs.edit {
            putString("session", Base64.encodeToString(encrypted, Base64.NO_WRAP))
            putString("device_digest", digest)
        }
    }
}
