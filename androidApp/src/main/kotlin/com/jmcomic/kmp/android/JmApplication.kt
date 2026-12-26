package com.jmcomic.kmp.android

import android.app.Application
import android.content.Intent
import android.os.Build
import com.jmcomic.kmp.core.storage.AndroidCoreContext
import com.jmcomic.kmp.ui.AppContainer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class JmApplication : Application() {
    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        AndroidCoreContext.init(this)
        container = AppContainer()

        // 监听活跃下载数：有任务时自动拉起 Android 15 dataSync 前台服务保活
        appScope.launch {
            container.downloadEngine.activeCountFlow
                .map { it > 0 }
                .distinctUntilChanged()
                .collect { hasActive ->
                    if (hasActive) {
                        val intent = Intent(this@JmApplication, DownloadForegroundService::class.java)
                        runCatching {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                startForegroundService(intent)
                            } else {
                                startService(intent)
                            }
                        }
                    }
                }
        }
    }

    override fun onTerminate() {
        super.onTerminate()
        container.shutdown()
    }
}
