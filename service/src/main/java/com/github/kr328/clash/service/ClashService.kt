package com.github.kr328.clash.service

import android.content.Intent
import android.os.Binder
import android.os.IBinder
import com.github.kr328.clash.common.log.Log
import com.github.kr328.clash.service.clash.clashRuntime
import com.github.kr328.clash.service.clash.module.*
import com.github.kr328.clash.service.root.RootTunSession
import com.github.kr328.clash.service.store.ServiceStore
import com.github.kr328.clash.service.util.cancelAndJoinBlocking
import com.github.kr328.clash.service.util.sendClashStarted
import com.github.kr328.clash.service.util.sendClashStopped
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext

class ClashService : BaseService() {
    private val self: ClashService
        get() = this

    private var reason: String? = null

    private val runtime = clashRuntime {
        val store = ServiceStore(self)

        val close = install(CloseModule(self))
        val config = install(ConfigurationModule(self))
        val network = install(NetworkObserveModule(self))

        if (store.dynamicNotification)
            install(DynamicNotificationModule(self))
        else
            install(StaticNotificationModule(self))

        install(AppListCacheModule(self))
        install(TimeZoneModule(self))
        install(SuspendModule(self))

        var root: RootTunSession? = null
        var rootStopped: Deferred<String>? = null
        try {
            if (store.rootMode) {
                val session = coroutineScope {
                    val opening = async {
                        config.ready.await()
                        RootTunSession.open(self, true, store.rootTethering, store.allowIpv6)
                            .also { root = it }
                    }
                    select<RootTunSession?> {
                        close.onEvent {
                            opening.cancelAndJoin()
                            null
                        }
                        opening.onAwait { it }
                    }
                } ?: return@clashRuntime
                rootStopped = async(Dispatchers.IO) { session.awaitStopped() }
            }
            config.ready.await()
            StatusProvider.rootRoutingReady = root != null
            StatusProvider.tetheringReady = root != null && store.rootTethering
            StatusProvider.runtimeReady = true

            while (isActive) {
                val quit = select<Boolean> {
                    rootStopped?.onAwait {
                        reason = it
                        StatusProvider.rootFailure = it
                        true
                    }
                    close.onEvent {
                        true
                    }
                    config.onEvent {
                        reason = it.message

                        true
                    }
                    network.onEvent {
                        false
                    }
                }

                if (quit) break
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("Create clash runtime: ${e.message}", e)

            reason = e.message
            if (store.rootMode) StatusProvider.rootFailure = reason
        } finally {
            withContext(NonCancellable) {
                StatusProvider.runtimeReady = false
                StatusProvider.rootRoutingReady = false
                StatusProvider.tetheringReady = false
                rootStopped?.cancelAndJoin()
                root?.close()
                stopSelf()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()

        if (StatusProvider.serviceRunning)
            return stopSelf()

        StatusProvider.serviceRunning = true

        StaticNotificationModule.createNotificationChannel(this)
        StaticNotificationModule.notifyLoadingNotification(this)

        runtime.launch()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        sendClashStarted()

        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder {
        return Binder()
    }

    override fun onDestroy() {
        cancelAndJoinBlocking()

        StatusProvider.serviceRunning = false
        sendClashStopped(reason)

        Log.i("ClashService destroyed: ${reason ?: "successfully"}")

        super.onDestroy()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)

        runtime.requestGc()
    }
}
