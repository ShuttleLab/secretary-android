package org.shuttlelab.secretary.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 设备 API key 的加密落地。
 *
 * key 等同于账号的完整访问权,明文放在 SharedPreferences 里意味着任何能读到 App
 * 私有目录的途径(root、部分厂商的"应用克隆"、取证工具)都能直接拿走。这里用
 * Android Keystore 里的 AES-256-GCM 主密钥把它包一层:主密钥由系统硬件/TEE 托管,
 * **永远不会离开 Keystore**,应用只能请求它做加解密,拿不到密钥本身。
 *
 * 不引 androidx.security-crypto:那个库为了兼容做了很多事,而我们只需要
 * "加密一个短字符串",标准库 Keystore API 三十行就够 —— 与项目的轻依赖原则一致。
 *
 * 存储格式:`v1:<base64(iv)>:<base64(密文)>`。带版本前缀是为了能识别旧的明文值并
 * 就地迁移(见 [Prefs.getSecret])。
 *
 * 注意:Keystore 主密钥与应用安装绑定,卸载重装或清除数据后旧密文**解不开** ——
 * 这正是我们想要的(旧凭据自然失效),调用方按"未登录"处理即可。
 *
 * EN: encrypted storage for the device API key. The key is full account access,
 * and plaintext in SharedPreferences is readable by anything that can reach the
 * app's private dir (root, vendor "app clone" features, forensic tooling). This
 * wraps it with an AES-256-GCM master key held in the Android Keystore: the
 * master key lives in hardware/TEE and never leaves it — the app can only ask
 * it to encrypt and decrypt.
 *
 * No androidx.security-crypto dependency: that library does a lot for
 * compatibility, while all we need is "encrypt one short string", which the
 * stock Keystore API does in thirty lines — consistent with the project's
 * lean-dependency rule.
 *
 * Format: `v1:<base64(iv)>:<base64(ciphertext)>`. The version prefix lets us
 * recognise and migrate legacy plaintext values (see [Prefs.getSecret]).
 *
 * Note: the master key is bound to the install, so ciphertext does NOT survive
 * a reinstall or data clear — which is what we want (stale credentials die);
 * callers treat a decryption failure as "logged out".
 */
object SecureStore {
    private const val TAG = "SecureStore"
    private const val KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "secretary_prefs_key"
    private const val TRANSFORM = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    private const val PREFIX = "v1:"

    /** 该字符串是否已是本模块加密过的密文。 */
    fun isEncrypted(value: String): Boolean = value.startsWith(PREFIX)

    /** 加密;Keystore 不可用时原样返回明文(功能优先于加密,总比登录不了强)。 */
    fun encrypt(plain: String): String {
        if (plain.isEmpty()) return plain
        return try {
            val cipher = Cipher.getInstance(TRANSFORM)
            cipher.init(Cipher.ENCRYPT_MODE, masterKey())
            val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            PREFIX + b64(cipher.iv) + ":" + b64(ct)
        } catch (e: Exception) {
            Log.w(TAG, "encrypt failed, storing as-is: ${e.message}")
            plain
        }
    }

    /** 解密;失败(密钥已失效/数据损坏)返回空串,调用方按未登录处理。 */
    fun decrypt(stored: String): String {
        if (stored.isEmpty() || !isEncrypted(stored)) return stored
        return try {
            val parts = stored.removePrefix(PREFIX).split(":")
            if (parts.size != 2) return ""
            val cipher = Cipher.getInstance(TRANSFORM)
            cipher.init(Cipher.DECRYPT_MODE, masterKey(), GCMParameterSpec(GCM_TAG_BITS, unb64(parts[0])))
            String(cipher.doFinal(unb64(parts[1])), Charsets.UTF_8)
        } catch (e: Exception) {
            Log.w(TAG, "decrypt failed (key rotated or data cleared): ${e.message}")
            ""
        }
    }

    /** 取(或首次创建)Keystore 里的 AES 主密钥。 */
    private fun masterKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (ks.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                // 不要求设备已解锁:提醒操作按钮、FCM 注册这些后台路径也要读 key,
                // 锁屏状态下必须能解密。
                // EN: no user-authentication requirement — background paths
                // (notification actions, FCM registration) must read the key
                // while the device is locked.
                .setUserAuthenticationRequired(false)
                .build(),
        )
        return gen.generateKey()
    }

    private fun b64(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP)
    private fun unb64(s: String): ByteArray = Base64.decode(s, Base64.NO_WRAP)
}
