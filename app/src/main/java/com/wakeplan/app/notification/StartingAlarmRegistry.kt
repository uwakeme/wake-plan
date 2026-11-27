package com.wakeplan.app.notification

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
@SuppressLint("ApplySharedPref")
class StartingAlarmRegistry @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val preferences: SharedPreferences = context.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE,
    )

    private val lock = Any()

    fun snapshot(): Set<Int> = synchronized(lock) { snapshotLocked() }

    fun add(requestCode: Int) = synchronized(lock) {
        val updated = snapshotLocked() + requestCode
        // 必须同步落盘，避免进程在闹钟注册前退出后丢失取消依据。
        preferences.edit()
            .putStringSet(KEY_REQUEST_CODES, updated.map(Int::toString).toSet())
            .commit()
        Unit
    }

    /**
     * 整批替换已登记的 requestCode——一次落盘，替代逐条 [add] 的 N 次同步写。
     *
     * 调度整批重排时用它：[StartingAlarmScheduler.scheduleAll] 在主线程被调用，
     * 逐条 add() 会把 N 条 trigger 变成 N 次磁盘写。
     */
    fun replaceAll(requestCodes: Set<Int>) = synchronized(lock) {
        preferences.edit()
            .putStringSet(KEY_REQUEST_CODES, requestCodes.map(Int::toString).toSet())
            .commit()
        Unit
    }

    fun remove(requestCode: Int) = synchronized(lock) {
        val updated = snapshotLocked() - requestCode
        preferences.edit()
            .putStringSet(KEY_REQUEST_CODES, updated.map(Int::toString).toSet())
            .commit()
        Unit
    }

    fun clear() = synchronized(lock) {
        preferences.edit().remove(KEY_REQUEST_CODES).commit()
        Unit
    }

    private fun snapshotLocked(): Set<Int> = preferences.getStringSet(KEY_REQUEST_CODES, emptySet())
        .orEmpty()
        .mapNotNull(String::toIntOrNull)
        .toSet()

    companion object {
        private const val PREFS_NAME = "starting_alarm_registry"
        private const val KEY_REQUEST_CODES = "request_codes"
    }
}
