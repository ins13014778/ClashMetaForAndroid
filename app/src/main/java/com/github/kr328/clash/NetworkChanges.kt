package com.github.kr328.clash

import android.content.Context
import android.net.VpnService
import com.github.kr328.clash.design.model.NetworkSettings
import com.github.kr328.clash.design.store.UiStore
import com.github.kr328.clash.remote.StatusClient
import com.github.kr328.clash.service.store.ServiceStore
import com.github.kr328.clash.util.startClashService
import com.github.kr328.clash.util.stopClashService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal object NetworkChanges {
    fun change(context: Context, transform: (NetworkSettings) -> NetworkSettings) = SettingsTransactions.submit {
        val app = context.applicationContext
        val ui = UiStore(app)
        val store = ServiceStore(app)
        val previous = NetworkSettings.read(ui, store)
        val next = transform(previous.copy())
        if (previous == next) return@submit "unchanged"
        require(next.tunStackMode in setOf("system", "gvisor", "mixed", "mips")) {
            "Invalid VPN stack"
        }
        require(!next.rootTethering || next.rootMode || next.enableVpn) {
            "Hotspot sharing requires Root mode or Android VPN"
        }
        val status = StatusClient(app)
        val running = status.runtimeState().running
        if (running && next.enableVpn && !next.rootMode) {
            require(VpnService.prepare(app) == null) { "Grant Android VPN permission in the app first" }
        }

        if (running) stop(app, status)
        try {
            next.save(ui, store)
            if (running) start(app, status, next.rootTethering)
        } catch (failure: Exception) {
            try {
                if (running) stop(app, status)
                previous.save(ui, store)
                if (running) start(app, status, previous.rootTethering)
            } catch (restoreFailure: Exception) {
                previous.save(ui, store)
                failure.addSuppressed(restoreFailure)
                throw IllegalStateException("Apply failed and the previous connection could not be restored", failure)
            }
            throw IllegalStateException("Apply failed. Previous settings restored. ${failure.message}", failure)
        }
        if (running) "restarted" else "saved"
    }

    private suspend fun stop(app: Context, status: StatusClient) {
        app.stopClashService()
        check(await { !status.runtimeState().running }) { "Clash did not stop in time" }
    }

    private suspend fun start(app: Context, status: StatusClient, needsSharing: Boolean) {
        withContext(Dispatchers.Main) {
            check(app.startClashService() == null) { "Android VPN permission is required" }
        }
        val ready = await {
            val runtime = status.runtimeState()
            runtime.ready && (!needsSharing || runtime.sharing)
        }
        check(ready) { "Clash or hotspot sharing could not start" }
    }

    private suspend fun await(condition: () -> Boolean): Boolean =
        withTimeoutOrNull(15_000) {
            while (!condition()) delay(150)
            true
        } ?: false
}
