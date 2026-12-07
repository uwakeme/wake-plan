package com.wakeplan.app.data.security

import android.content.Context
import com.wakeplan.app.data.db.WakePlanDatabase
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 启动失败后的恢复动作。
 *
 * 场景：master key（AndroidKeyStore）失效，但 wrap 后的 passphrase 还在 DataStore。
 * 此时数据库文件无法解密 —— 自动换密钥会永久丢数据，只能由用户明确选择清除。
 *
 * 清除动作：删掉加密的 DB 文件 + 清掉 wrap 后的 passphrase（下次启动重新生成一对）。
 */
@Singleton
class StartupRecovery @Inject constructor(
    @ApplicationContext private val context: Context,
    private val keyStore: DatabaseKeyStore,
) {

    /**
     * 删除无法解密的本地数据，并重置密钥缓存。
     *
     * 不可逆：调用方必须先向用户明示后果。
     */
    suspend fun wipeEncryptedData() {
        context.deleteDatabase(WakePlanDatabase.DB_NAME)
        keyStore.reset()
    }
}
