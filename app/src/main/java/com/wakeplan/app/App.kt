package com.wakeplan.app

import android.app.Application
import androidx.work.Configuration
import androidx.work.WorkManager
import com.wakeplan.app.data.db.DatabaseSeeder
import com.wakeplan.app.data.prefs.LocaleHelper
import com.wakeplan.app.data.security.DatabaseKeyStore
import com.wakeplan.app.data.security.StartupRecovery
import com.wakeplan.app.data.security.StartupState
import com.wakeplan.app.data.security.StartupStateHolder
import com.wakeplan.app.focus.FocusTimerController
import com.wakeplan.app.notification.NotificationChannels
import com.wakeplan.app.notification.OverdueWorkScheduler
import com.wakeplan.app.notification.WorkManagerConfigProvider
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Provider

/**
 * Application — @HiltAndroidApp 开启 Hilt 编译期生成
 * 启动时同时初始化：
 * - WorkManager（用 HiltWorkerFactory 注入 @HiltWorker）
 * - DatabaseKeyStore bootstrap：Keystore master key 生成 + 第一次 wrap 32 字节随机 passphrase
 *   → 同步跑（< 100ms）；后续 DatabaseModule.provideDatabase 拿 cached
 * - DatabaseSeeder.seedIfEmpty（首启 seed 3 个内置模板）
 * - NotificationChannels.createAll（4 个通知渠道）
 * - OverdueWorkScheduler.start（启动 15min 周期检查）
 * - LocaleHelper.restoreOnStartup：用户上次切过语言时恢复（Per-app locale）
 *
 * Phase 5.8 SQLCipher：
 * - System.loadLibrary("sqlcipher") 必须在任何 SupportOpenHelperFactory 代码路径前跑
 *   （Room.databaseBuilder → openHelperFactory 内部会访问 native）
 * - Keystore AES-GCM 操作在 IO 线程，< 50ms；runBlocking 阻塞主线程短暂可接受
 *
 * 【审查修复 v0.6.1】所有依赖 DB 的组件改成惰性注入（Provider）：
 * 密钥解包失败时 Hilt 的字段注入不会连带炸掉，可以在 onCreate 里捕获，
 * 进入恢复模式而不是每次启动崩溃。
 */
@HiltAndroidApp
class App : Application(), Configuration.Provider {

    // Application 级 CoroutineScope，用于启动时的 seed 任务
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Inject lateinit var startupState: StartupStateHolder

    // 惰性注入：取 Provider 不会触发 DB / Worker 的创建
    @Inject lateinit var keyStoreProvider: Provider<DatabaseKeyStore>
    @Inject lateinit var startupRecoveryProvider: Provider<StartupRecovery>
    @Inject lateinit var databaseSeederProvider: Provider<DatabaseSeeder>
    @Inject lateinit var workManagerConfigProviderProvider: Provider<WorkManagerConfigProvider>
    @Inject lateinit var overdueWorkSchedulerProvider: Provider<OverdueWorkScheduler>
    @Inject lateinit var recapSchedulerProvider: Provider<com.wakeplan.app.notification.RecapScheduler>
    @Inject lateinit var localeHelperProvider: Provider<LocaleHelper>
    @Inject lateinit var widgetDataRefresherProvider: Provider<com.wakeplan.app.widget.WidgetDataRefresher>
    @Inject lateinit var retentionCleanerProvider: Provider<com.wakeplan.app.data.db.CompletionRetentionCleaner>
    @Inject lateinit var focusTimerControllerProvider: Provider<FocusTimerController>

    @Volatile
    private var restInitialized = false

    override fun onCreate() {
        super.onCreate()
        // 1. SQLCipher native lib（必须在 DatabaseModule 解析前；v0.1 注释掉的 4.5.x 系列不兼容 Android 15+）
        System.loadLibrary("sqlcipher")
        // 2. 同步 bootstrap DB passphrase（Keystore AES-GCM < 50ms；之后 DatabaseModule 走 cached）
        //    解包失败不抛：进恢复模式，由界面给「重试 / 清除本地数据」出口
        if (!bootstrapPassphrase()) return
        startupState.markReady()
        initRest()
    }

    /**
     * 密钥 bootstrap。失败时记录状态并返回 false —— 不抛异常，避免启动崩溃循环。
     */
    private fun bootstrapPassphrase(): Boolean = try {
        runBlocking(Dispatchers.IO) {
            keyStoreProvider.get().getOrCreatePassphrase()
        }
        true
    } catch (e: Throwable) {
        android.util.Log.e(TAG, "DB passphrase bootstrap failed", e)
        startupState.markFailed(getString(R.string.recovery_reason))
        false
    }

    /**
     * 其余初始化。幂等 —— 恢复页重试成功后可能重复调用。
     */
    private fun initRest() {
        if (restInitialized) return
        restInitialized = true
        // 2. 手动初始化 WorkManager（用 HiltWorkerFactory）— Manifest 已禁用自动初始化
        WorkManager.initialize(this, workManagerConfigProviderProvider.get().createConfiguration())
        // 3. Seed 3 个内置模板（first install 才插入）
        databaseSeederProvider.get().seedIfEmpty(applicationScope)
        // 4. 创建 4 个通知渠道（Android 8+；幂等；用户对 importance 的修改会被系统保留）
        NotificationChannels.createAll(this)
        // 5. 启动 15min 周期 overdue 检查（UPDATE 策略）
        overdueWorkSchedulerProvider.get().start()
        // 5.5 v0.5 每日回顾：24h 周期对齐 21:00（Worker 内自读偏好，关则空转）
        recapSchedulerProvider.get().start()
        // 6. v0.3 Per-app locale：恢复用户上次选的语言（SharedPreferences → AppCompatDelegate）
        //    第一次启动 prefs 为空 → AppCompatDelegate 保留 system default（中文系统就是中文）
        localeHelperProvider.get().restoreOnStartup()
        // 7. v0.4 widget 数据驱动刷新：打卡 / 延期后桌面组件即时更新
        widgetDataRefresherProvider.get().start(applicationScope)
        // 8. v0.5 数据保留：冷启按配置清理终态超龄 completion（默认永久不删）
        applicationScope.launch(Dispatchers.IO) { retentionCleanerProvider.get().cleanIfConfigured() }
        applicationScope.launch(Dispatchers.IO) { focusTimerControllerProvider.get().restore() }
    }

    /** 恢复页「重试」：重新 bootstrap 密钥；成功则补齐其余初始化 */
    fun retryStartup() {
        applicationScope.launch {
            startupState.markStarting()
            val ok = withContext(Dispatchers.IO) {
                try {
                    keyStoreProvider.get().getOrCreatePassphrase()
                    true
                } catch (e: Throwable) {
                    android.util.Log.e(TAG, "DB passphrase retry failed", e)
                    false
                }
            }
            if (ok) {
                startupState.markReady()
                initRest()
            } else {
                startupState.markFailed(getString(R.string.recovery_reason))
            }
        }
    }

    /**
     * 恢复页「清除本地数据」：删除无法解密的 DB 文件并重建空库。
     * 不可逆 —— 调用方（恢复页）必须先向用户明示后果。
     */
    fun wipeAndRestart() {
        applicationScope.launch {
            startupState.markStarting()
            val ok = withContext(Dispatchers.IO) {
                try {
                    startupRecoveryProvider.get().wipeEncryptedData()
                    keyStoreProvider.get().getOrCreatePassphrase()
                    true
                } catch (e: Throwable) {
                    android.util.Log.e(TAG, "wipe & restart failed", e)
                    false
                }
            }
            if (ok) {
                startupState.markReady()
                initRest()
            } else {
                startupState.markFailed(getString(R.string.recovery_reason))
            }
        }
    }

    // WorkManager Configuration.Provider — WorkManager.getInstance(context) 时如果未初始化会调这个
    override val workManagerConfiguration: Configuration
        get() = workManagerConfigProviderProvider.get().createConfiguration()

    companion object {
        private const val TAG = "WakePlanApp"
    }
}
