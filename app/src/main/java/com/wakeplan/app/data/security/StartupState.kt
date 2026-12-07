package com.wakeplan.app.data.security

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 启动状态 —— 审查修复。
 *
 * 此前数据库 passphrase 解包失败会在 [com.wakeplan.app.App.onCreate] 的
 * runBlocking 里直接抛出，导致应用每次启动都崩溃、用户连设置页都进不去、
 * 无法自救。现在改成记录状态并展示恢复页。
 */
sealed interface StartupState {

    /** 正在 bootstrap（密钥解包 + 初始化） */
    data object Starting : StartupState

    /** 初始化完成，可以进主界面 */
    data object Ready : StartupState

    /**
     * 启动失败
     * @param reason 给用户看的书面语说明（不含异常类名等技术细节）
     */
    data class Failed(val reason: String) : StartupState
}

/** 进程级启动状态容器 */
@Singleton
class StartupStateHolder @Inject constructor() {

    private val _state = MutableStateFlow<StartupState>(StartupState.Starting)
    val state: StateFlow<StartupState> = _state.asStateFlow()

    fun markStarting() {
        _state.value = StartupState.Starting
    }

    fun markReady() {
        _state.value = StartupState.Ready
    }

    fun markFailed(reason: String) {
        _state.value = StartupState.Failed(reason)
    }
}
