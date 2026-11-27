package com.wakeplan.app.focus

import android.content.Context
import android.content.Intent
import com.wakeplan.app.data.prefs.FocusStateStore
import com.wakeplan.app.domain.model.FocusOutcome
import com.wakeplan.app.domain.model.FocusSession
import com.wakeplan.app.domain.model.Task
import com.wakeplan.app.domain.model.TaskCompletion
import com.wakeplan.app.domain.model.TaskStatus
import com.wakeplan.app.domain.repository.FocusSessionRepository
import com.wakeplan.app.domain.repository.PlanRepository
import com.wakeplan.app.domain.repository.TaskCompletionRepository
import com.wakeplan.app.domain.repository.newId
import com.wakeplan.app.domain.usecase.CompleteTaskUseCase
import com.wakeplan.app.notification.StartingAlarmScheduler
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Clock
import java.time.Duration
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 专注计时控制器 — v0.6 番茄钟核心
 *
 * 单例持有 [FocusState]（专注页 / 前台 Service 共同消费），自带 scope 每秒心跳：
 * - 阶段走完：FOCUS → 写 focus_session(FINISHED) → 进休息（长/短由轮数决定）；
 *   BREAK → 等待下一轮（autoStartNext 时自动开）
 * - 一场专注绑定一个 TaskCompletion；专注期间任务保持 IN_PROGRESS
 * - 打卡（completeTask）：走 [CompleteTaskUseCase]（与 Today 手动完成同一条链：
 *   级联落库 + 闹钟重排 + 完成通知），当前专注轮按实际时长记账后整场结束
 *
 * 纯逻辑部分抽在 [FocusPhaseMachine]（可单测）；本类只做状态搬运与 IO。
 */
@Singleton
class FocusTimerController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val focusSessionRepository: FocusSessionRepository,
    private val taskCompletionRepository: TaskCompletionRepository,
    private val completeTaskUseCase: CompleteTaskUseCase,
    private val startingAlarmScheduler: StartingAlarmScheduler,
    private val focusStateStore: FocusStateStore,
    private val planRepository: PlanRepository,
    private val clock: Clock,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _state = MutableStateFlow<FocusState?>(null)
    val state: StateFlow<FocusState?> = _state.asStateFlow()

    private val startMutex = Mutex()
    private val recordMutex = Mutex()
    private val stateLock = Any()
    private var restored = false
    private var generation = 0L
    private val completingGenerations = mutableSetOf<Long>()
    private val recordedRounds = mutableSetOf<RoundKey>()
    private var tickJob: Job? = null
    private var persistenceJob: Job? = null

    /**
     * 开始一场专注（同一时间只允许一场；已在跑的同任务幂等忽略）
     *
     * 守 TaskStatus.IN_PROGRESS 的不变量「同时只允许 1 个」（domain/model/Enums.kt）：
     * 专注页入口绕过了 TodayViewModel 点「开始」的守门，PENDING 目标在这里做
     * 同口径检查（前一天到当天窗口内已有其他任务进行中则拒绝）。本类是所有
     * 专注启动路径的单一入口，守门必须落在这里才兜得住。
     *
     * @return false = 被守门拒绝；true = 已开跑（含已在跑的幂等忽略）
     */
    suspend fun start(
        completion: TaskCompletion,
        task: Task,
        config: FocusConfig,
    ): Boolean = startMutex.withLock {
        restoreUnlocked()
        if (_state.value != null) return@withLock _state.value?.completionId == completion.id
        val running = taskCompletionRepository
            .observeByDateRangeInclusive(completion.scheduledDate.minusDays(1), completion.scheduledDate)
            .first()
            .firstOrNull { it.status == TaskStatus.IN_PROGRESS && it.id != completion.id }
        if (running != null) return@withLock false
        val now = Instant.now(clock)
        if (completion.status == TaskStatus.PENDING) {
            // 与 Today 点"开始"同语义：写 actualStart + 取消 starting 闹钟
            taskCompletionRepository.upsert(
                completion.copy(status = TaskStatus.IN_PROGRESS, actualStart = java.time.LocalDateTime.now(clock)),
            )
            startingAlarmScheduler.cancelStartingAlarm(completion.id)
        }
        val startedState = FocusState(
            completionId = completion.id,
            taskId = task.id,
            planId = completion.planId,
            taskTitle = task.title,
            phase = FocusPhase.FOCUS,
            phaseEndsAt = now.plusSeconds(config.focusMinutes * 60L),
            currentRoundStartedAt = now,
            completedFocusRounds = 0,
            running = true,
            config = config,
        )
        val pendingPersistence = synchronized(stateLock) { persistenceJob }
        pendingPersistence?.join()
        focusStateStore.save(startedState)
        synchronized(stateLock) {
            generation += 1
            _state.value = startedState
        }
        context.startForegroundService(
            Intent(context, FocusTimerService::class.java).apply { action = FocusTimerService.ACTION_START },
        )
        tickLoop()
        true
    }

    /** 用户点"下一轮"（running=false 等待时；休息结束等待 → 开下一专注轮） */
    fun advance() {
        val (s, sessionGeneration) = currentSession() ?: return
        if (s.running) return
        transitionIfCurrent(s.copy(phase = FocusPhase.FOCUS), s, sessionGeneration, autoStart = true)
    }

    /**
     * 跳过当前阶段：休息跳过直接进下一轮；专注跳过按 ABANDONED 记账进休息
     * （放弃的轮不计入长休进度）
     */
    fun skipPhase() {
        val (s, sessionGeneration) = currentSession() ?: return
        if (!s.running) {
            advance()
            return
        }
        val next = when (s.phase) {
            FocusPhase.FOCUS -> {
                recordRound(s, FocusOutcome.ABANDONED, sessionGeneration)
                s.copy(phase = FocusPhaseMachine.nextPhase(
                    current = s.phase,
                    completedFocusRoundsAfterThis = s.completedFocusRounds, // 不计入
                    roundsBeforeLongBreak = s.config.roundsBeforeLongBreak,
                ))
            }
            FocusPhase.SHORT_BREAK, FocusPhase.LONG_BREAK ->
                s.copy(phase = FocusPhase.FOCUS)
        }
        transitionIfCurrent(next, s, sessionGeneration, autoStart = true)
    }

    /**
     * 完成打卡：任务标记完成（CompleteTaskUseCase 全链），当前专注轮按实际
     * 时长记账（走满=FINISHED，提前=ABANDONED），整场结束并停前台 Service
     */
    fun completeTask() {
        val (s, sessionGeneration) = currentSession() ?: return
        val shouldComplete = synchronized(stateLock) {
            completingGenerations.add(sessionGeneration)
        }
        if (!shouldComplete) return
        scope.launch {
            try {
                if (s.isFocusPhase) {
                    val elapsedMin = Duration.between(s.currentRoundStartedAt, Instant.now(clock))
                        .toMinutes().toInt()
                    val outcome = if (elapsedMin >= s.config.focusMinutes) FocusOutcome.FINISHED else FocusOutcome.ABANDONED
                    recordRoundInternal(s, outcome, sessionGeneration)
                }
                val result = completeTaskUseCase(s.completionId)
                if (result != null) {
                    stop(sessionGeneration)
                } else {
                    val status = taskCompletionRepository.getById(s.completionId)?.status
                    if (status == TaskStatus.COMPLETED || status == TaskStatus.SKIPPED) {
                        stop(sessionGeneration)
                    }
                }
            } finally {
                synchronized(stateLock) { completingGenerations.remove(sessionGeneration) }
            }
        }
    }

    /** 放弃整场：当前专注轮 >=1 分钟按 ABANDONED 记账，任务保持 IN_PROGRESS */
    fun abandon() {
        val (s, sessionGeneration) = currentSession() ?: return
        if (s.isFocusPhase) {
            val elapsedMin = Duration.between(s.currentRoundStartedAt, Instant.now(clock)).toMinutes().toInt()
            if (elapsedMin >= MIN_RECORDED_MINUTES) {
                recordRound(s, FocusOutcome.ABANDONED, sessionGeneration)
            }
        }
        stop(sessionGeneration)
    }

    private fun stop(expectedGeneration: Long? = null) {
        // 先把 Intent 造好再清 state：state 置 null 是「整场结束」的对外信号，
        // 监听方看到 state==null 时，后台的 Intent 构造与记账都已就绪。
        // 顺序反过来会让 state==null 早于 Intent 构造落地。
        val serviceIntent = Intent(context, FocusTimerService::class.java)
        synchronized(stateLock) {
            if (expectedGeneration != null && generation != expectedGeneration) return
            val current = _state.value ?: return
            generation += 1
            tickJob?.cancel()
            tickJob = null
            _state.value = null
            enqueuePersistenceLocked { focusStateStore.clearIfMatches(current) }
            current
        }
        context.stopService(serviceIntent)
    }

    // ---- 内部 ----

    suspend fun restore() = startMutex.withLock { restoreUnlocked() }

    private suspend fun restoreUnlocked() {
        if (restored) return
        val saved = focusStateStore.read()
        if (saved != null) {
            val completion = taskCompletionRepository.getById(saved.completionId)
            val plan = completion?.let { planRepository.getById(it.planId) }
            val valid = completion?.status == TaskStatus.IN_PROGRESS &&
                plan?.isEffectiveOn(completion.scheduledDate) == true
            if (valid) {
                synchronized(stateLock) {
                    if (_state.value == null) {
                        generation += 1
                        _state.value = saved
                        tickLoop()
                    }
                }
                // 恢复出来的场次要重新拉起前台 Service：进程被杀 / 重启后系统未必会
                // 重启这个 Service，不补拉就没有常驻倒计时通知，计时也失去前台保活。
                startTimerServiceSafely()
            } else {
                focusStateStore.clearIfMatches(saved)
            }
        }
        restored = true
    }

    /**
     * 拉起专注前台 Service。
     *
     * Android 12+ 限制后台启动前台服务；从恢复路径调用时可能撞上这个限制。
     * 失败只丢通知，不丢计时状态（状态已落盘，下次启动会再恢复），所以吞掉异常。
     */
    private fun startTimerServiceSafely() {
        try {
            context.startForegroundService(
                Intent(context, FocusTimerService::class.java).apply {
                    action = FocusTimerService.ACTION_START
                },
            )
        } catch (_: RuntimeException) {
            // 后台启动前台服务被系统拒绝——只丢通知，状态照旧
        }
    }

    private fun tickLoop() {
        if (tickJob?.isActive == true) return
        tickJob = scope.launch {
            while (true) {
                delay(TICK_MS)
                val (s, sessionGeneration) = currentSession() ?: break
                if (s.running && !Instant.now(clock).isBefore(s.phaseEndsAt)) {
                    onPhaseFinished(s, sessionGeneration)
                }
            }
        }
    }

    private fun onPhaseFinished(s: FocusState, sessionGeneration: Long) {
        when (s.phase) {
            FocusPhase.FOCUS -> {
                recordRound(s, FocusOutcome.FINISHED, sessionGeneration)
                val nextRounds = s.completedFocusRounds + 1
                transitionIfCurrent(
                    s.copy(
                        phase = FocusPhaseMachine.nextPhase(
                            current = s.phase,
                            completedFocusRoundsAfterThis = nextRounds,
                            roundsBeforeLongBreak = s.config.roundsBeforeLongBreak,
                        ),
                        completedFocusRounds = nextRounds,
                    ),
                    s,
                    sessionGeneration,
                    autoStart = s.config.autoStartNext,
                )
            }
            FocusPhase.SHORT_BREAK, FocusPhase.LONG_BREAK -> {
                transitionIfCurrent(
                    s.copy(phase = FocusPhase.FOCUS),
                    s,
                    sessionGeneration,
                    autoStart = s.config.autoStartNext,
                )
            }
        }
    }

    private fun transitionIfCurrent(
        next: FocusState,
        previous: FocusState,
        sessionGeneration: Long,
        autoStart: Boolean,
    ) {
        val now = Instant.now(clock)
        val updated = next.copy(
            phaseEndsAt = now.plusSeconds(next.phaseMinutes * 60L),
            currentRoundStartedAt = if (next.phase == FocusPhase.FOCUS) now else next.currentRoundStartedAt,
            running = autoStart,
        )
        synchronized(stateLock) {
            if (generation != sessionGeneration || _state.value != previous) {
                false
            } else {
                _state.value = updated
                enqueuePersistenceLocked { focusStateStore.saveIfUnchanged(previous, updated) }
                true
            }
        }
    }

    // 状态迁移与停止在同一锁内排队，避免旧快照在清库后落盘。
    private fun enqueuePersistenceLocked(block: suspend () -> Unit) {
        val previous = persistenceJob
        persistenceJob = scope.launch {
            previous?.join()
            block()
        }
    }

    private fun currentSession(): Pair<FocusState, Long>? = synchronized(stateLock) {
        val current = _state.value ?: return@synchronized null
        current to generation
    }

    private fun recordRound(s: FocusState, outcome: FocusOutcome, sessionGeneration: Long) {
        scope.launch { recordRoundInternal(s, outcome, sessionGeneration) }
    }

    private suspend fun recordRoundInternal(
        s: FocusState,
        outcome: FocusOutcome,
        sessionGeneration: Long,
    ) {
        val key = RoundKey(sessionGeneration, s.phase, s.currentRoundStartedAt)
        recordMutex.withLock {
            if (!recordedRounds.add(key)) return@withLock
            val now = Instant.now(clock)
            focusSessionRepository.insert(
                FocusSession(
                    id = newId(),
                    completionId = s.completionId,
                    planId = s.planId,
                    startedAt = s.currentRoundStartedAt,
                    endedAt = now,
                    plannedMinutes = s.config.focusMinutes,
                    actualMinutes = Duration.between(s.currentRoundStartedAt, now).toMinutes().toInt()
                        .coerceAtLeast(0),
                    outcome = outcome,
                ),
            )
        }
    }

    private data class RoundKey(
        val generation: Long,
        val phase: FocusPhase,
        val startedAt: Instant,
    )

    companion object {
        private const val TICK_MS = 1_000L

        /** 放弃时少于这个分钟数不记账（误触保护） */
        const val MIN_RECORDED_MINUTES = 1
    }
}

/**
 * 阶段推进纯函数 — 可单测
 */
object FocusPhaseMachine {
    /** 专注轮结束后进哪种休息；休息结束后回专注 */
    fun nextPhase(
        current: FocusPhase,
        completedFocusRoundsAfterThis: Int,
        roundsBeforeLongBreak: Int,
    ): FocusPhase = when (current) {
        FocusPhase.FOCUS ->
            if (completedFocusRoundsAfterThis > 0 && completedFocusRoundsAfterThis % roundsBeforeLongBreak == 0) {
                FocusPhase.LONG_BREAK
            } else {
                FocusPhase.SHORT_BREAK
            }
        FocusPhase.SHORT_BREAK, FocusPhase.LONG_BREAK -> FocusPhase.FOCUS
    }
}
