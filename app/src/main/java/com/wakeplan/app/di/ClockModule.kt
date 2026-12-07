package com.wakeplan.app.di

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import javax.inject.Singleton

/**
 * 时间源 — Hilt 全局单例 Clock
 *
 * 默认跟随系统时区；测试时可以替换成 Clock.fixed(...)
 * TodayViewModel 用它决定 AutoExtend 算法的「现在」
 *
 * 【审查修复 v0.6.1】不用 Clock.systemDefaultZone()：它在创建时就把时区固化，
 * 进程存活期间用户改了系统时区（出差 / 换时区）后，LocalDateTime.now(clock)
 * 仍按旧时区算，而闹钟换算用的是活的 ZoneId.systemDefault() —— 两套口径混用。
 * 这里改成 getZone() 每次返回当前系统默认时区。
 */
@Module
@InstallIn(SingletonComponent::class)
object ClockModule {

    @Provides
    @Singleton
    fun provideClock(): Clock = LiveSystemClock()
}

/** 随时区变化的系统时钟（时区在每次取 zone 时重新解析） */
class LiveSystemClock : Clock() {

    override fun getZone(): ZoneId = ZoneId.systemDefault()

    override fun withZone(zone: ZoneId?): Clock = this

    override fun instant(): Instant = Instant.now()
}
