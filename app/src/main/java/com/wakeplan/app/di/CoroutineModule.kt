package com.wakeplan.app.di

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import javax.inject.Qualifier
import javax.inject.Singleton

/** IO 调度器限定符 —— 让「重活离开主线程」在单测里可替换成测试调度器 */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class IoDispatcher

/**
 * 协程调度器
 *
 * 【审查修复 v0.6.1】备份导出 / 导入 / CSV 导出，以及调度刷新都搬到了 IO 线程
 * （PBKDF2 60 万次迭代留在主线程会冻结界面甚至 ANR）。
 * 调度器做成可注入，否则单测里 withContext(Dispatchers.IO) 会挂住，
 * 断言会在 IO 线程跑完前就执行。
 */
@Module
@InstallIn(SingletonComponent::class)
object CoroutineModule {

    @Provides
    @Singleton
    @IoDispatcher
    fun provideIoDispatcher(): CoroutineDispatcher = Dispatchers.IO
}
