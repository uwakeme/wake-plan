package com.wakeplan.app.data.security

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.SecureRandom
import javax.crypto.SecretKey
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 数据库加密密钥管理 — Phase 5.8
 *
 * 流程：
 * 1. MasterKeyProvider 拿到 master key（生产 = AndroidKeyStore AES-GCM 256；测试 = SecretKeySpec）
 * 2. 首次启动：随机 32 字节 DB passphrase
 *    → 用 master key wrap（IV 12B || ciphertext + GCM tag 16B）→ 存 DataStore
 * 3. 后续启动：unwrap 取出明文 → 缓存
 * 4. SupportOpenHelperFactory 接 passphrase 打开 SQLCipher DB
 *
 * 关键属性：
 * - master key 不可导出（生产实现用 AndroidKeyStore）
 * - DataStore 本身是明文（应用沙盒内），但 wrap 后的密文 + IV 即使被读也无法解密
 * - 卸载后 AndroidKeyStore 自动清理，DB 文件无法再读
 *
 * 线程安全：
 * - masterKey 是 `by lazy`（thread-safe by default in Kotlin）
 * - cachedPassphrase 是 `@Volatile`
 * - mutex 保护 read-modify-write 临界区（不能用 synchronized — Kotlin 禁止 suspend 在其中）
 *
 * 安全失败：
 * - 已存在 wrapped passphrase 但解包失败时保留密文与数据库文件并抛出异常。
 *   此时旧密钥无法解密，自动换密钥会永久丢失数据；应提示用户从备份恢复。
 */
@Singleton
class DatabaseKeyStore @Inject constructor(
    private val masterKeyProvider: MasterKeyProvider,
    private val dataStore: DataStore<Preferences>,
) {

    private val masterKey: SecretKey by lazy { masterKeyProvider.getOrCreate() }
    private val mutex = Mutex()

    @Volatile
    private var cachedPassphrase: ByteArray? = null

    /**
     * 取出（或生成）32 字节的 DB passphrase
     *
     * 多次调用：第一次真做 Keystore + DataStore 操作，之后走 cachedPassphrase
     * 调用方负责在合适线程（Dispatchers.IO）跑；App.onCreate 用 runBlocking 强制同步
     */
    suspend fun getOrCreatePassphrase(): ByteArray {
        cachedPassphrase?.let { return it }
        return mutex.withLock {
            cachedPassphrase?.let { return@withLock it }
            val stored = dataStore.data.first()[KEY_WRAPPED_PASSPHRASE]
            val passphrase = if (stored == null) {
                generateAndStore()
            } else {
                unwrapWithKey(stored, masterKey)
            }
            cachedPassphrase = passphrase
            passphrase
        }
    }

    private suspend fun generateAndStore(): ByteArray {
        val fresh = ByteArray(PASSPHRASE_BYTES).also { SecureRandom().nextBytes(it) }
        val wrapped = wrapWithKey(fresh, masterKey)
        dataStore.edit { it[KEY_WRAPPED_PASSPHRASE] = wrapped }
        return fresh
    }

    /**
     * 同步取 cached passphrase。Cache miss 时自动同步 bootstrap（runBlocking + IO）。
     * 已有密文无法解包时异常原样向上抛出，不会删除数据库或覆盖密钥。
     *
     * 这个方法必须能在 Hilt 注入期间同步调用：Hilt 解析 `DatabaseKeyStore` → `WakePlanDatabase`
     * 链时，`provideDatabase` 会立刻执行，那时 App.onCreate 的 warm-up 还没跑。
     * 用 runBlocking 把 Keystore + DataStore 阻塞起来（< 100ms 在主线程可接受）。
     *
     * App.onCreate 里仍建议显式调一次 `getOrCreatePassphrase()` 做 warm-up（避免后续访问首延迟）。
     */
    fun getCachedOrThrow(): ByteArray = cachedPassphrase ?: runBlocking(Dispatchers.IO) {
        getOrCreatePassphrase()
    }

    /**
     * 清空缓存和 DataStore（开发用：reset DB 时配套调用）
     * 不会动 AndroidKeyStore 里的 master key（重新 wrap 时仍用同一 key）
     */
    suspend fun reset() {
        mutex.withLock {
            cachedPassphrase?.fill(0)
            cachedPassphrase = null
            dataStore.edit { it.remove(KEY_WRAPPED_PASSPHRASE) }
        }
    }

    companion object {
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_IV_BYTES = 12
        private const val GCM_TAG_BITS = 128
        private const val GCM_TAG_BYTES = 16  // 128 bits = 16 bytes
        private const val PASSPHRASE_BYTES = 32

        private val KEY_WRAPPED_PASSPHRASE = stringPreferencesKey("db_passphrase_wrapped")

        /**
         * 测试可见：AES-GCM wrap with any SecretKey。
         * 生产用 AndroidKeyStore 的 master key；测试用 SecretKeySpec 注入固定字节。
         */
        @JvmStatic
        fun wrapWithKey(plaintext: ByteArray, key: SecretKey): String {
            val cipher = javax.crypto.Cipher.getInstance(TRANSFORMATION)
            cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            val ciphertext = cipher.doFinal(plaintext)
            val combined = ByteArray(iv.size + ciphertext.size)
            System.arraycopy(iv, 0, combined, 0, iv.size)
            System.arraycopy(ciphertext, 0, combined, iv.size, ciphertext.size)
            return java.util.Base64.getEncoder().withoutPadding().encodeToString(combined)
        }

        @JvmStatic
        fun unwrapWithKey(wrapped: String, key: SecretKey): ByteArray {
            val combined = java.util.Base64.getDecoder().decode(wrapped)
            require(combined.size > GCM_IV_BYTES + GCM_TAG_BYTES) { "Wrapped DB passphrase too short" }
            val iv = combined.copyOfRange(0, GCM_IV_BYTES)
            val ciphertext = combined.copyOfRange(GCM_IV_BYTES, combined.size)
            val cipher = javax.crypto.Cipher.getInstance(TRANSFORMATION)
            cipher.init(javax.crypto.Cipher.DECRYPT_MODE, key, javax.crypto.spec.GCMParameterSpec(GCM_TAG_BITS, iv))
            return cipher.doFinal(ciphertext)
        }
    }
}
