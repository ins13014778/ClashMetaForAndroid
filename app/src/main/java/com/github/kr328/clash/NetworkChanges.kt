package com.github.kr328.clash

import android.content.Context
import android.net.VpnService
import com.github.kr328.clash.design.model.NetworkSettings
import com.github.kr328.clash.design.store.UiStore
import com.github.kr328.clash.remote.StatusClient
import com.github.kr328.clash.service.root.RootAccess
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
        if (!next.rootTethering) next.rootHotspotLog = false
        require(next.tunStackMode in setOf("system", "gvisor", "mixed", "mips")) {
            "Invalid VPN stack"
        }
        require(!next.rootTethering || next.rootMode || next.enableVpn) {
            "Hotspot sharing requires Root mode or Android VPN"
        }
        if (next.requiresRoot) RootAccess.requireAvailable(app)
        val status = StatusClient(app)
        val runtime = status.runtimeState()
        val reconnect = runtime.running && (requiresReconnection(previous, next) ||
            (next.rootMode && !runtime.rootRouting) || (next.rootTethering && !runtime.sharing))
        if (previous == next && !reconnect) return@submit "unchanged"
        if (reconnect && next.enableVpn && !next.rootMode) {
            require(VpnService.prepare(app) == null) { "Grant Android VPN permission in the app first" }
        }

        if (reconnect) stop(app, status)
        try {
            next.save(ui, store)
            if (reconnect) start(app, status, next)
        } catch (failure: Exception) {
            try {
                if (reconnect) stop(app, status)
                previous.save(ui, store)
                if (reconnect) start(app, status, previous)
            } catch (restoreFailure: Exception) {
                previous.save(ui, store)
                failure.addSuppressed(restoreFailure)
                throw IllegalStateException("Apply failed and the previous connection could not be restored", failure)
            }
            throw IllegalStateException("Apply failed. Previous settings restored. ${failure.message}", failure)
        }
        if (reconnect) "restarted" else "saved"
    }

    private fun requiresReconnection(old: NetworkSettings, new: NetworkSettings): Boolean {
        if (old.rootMode != new.rootMode || old.rootTethering != new.rootTethering ||
            old.dynamicNotification != new.dynamicNotification) return true
        if (new.rootTethering && old.rootHotspotLog != new.rootHotspotLog) return true
        if (new.rootMode) return old.allowIpv6 != new.allowIpv6
        if (old.enableVpn != new.enableVpn) return true
        return new.enableVpn && (old.allowIpv6 != new.allowIpv6 ||
            old.bypassPrivateNetwork != new.bypassPrivateNetwork || old.allowBypass != new.allowBypass ||
            old.dnsHijacking != new.dnsHijacking || old.systemProxy != new.systemProxy ||
            old.tunStackMode != new.tunStackMode || old.accessControlMode != new.accessControlMode ||
            (new.accessControlMode != com.github.kr328.clash.service.model.AccessControlMode.AcceptAll &&
                old.accessControlPackages != new.accessControlPackages))
    }

    private suspend fun stop(app: Context, status: StatusClient) {
        app.stopClashService()
        check(await { !status.runtimeState().running }) { "Clash did not stop in time" }
    }

    private suspend fun start(app: Context, status: StatusClient, settings: NetworkSettings) {
        withContext(Dispatchers.Main) {
            check(app.startClashService() == null) { "Android VPN permission is required" }
        }
        val ready = await {
            val runtime = status.runtimeState()
            if (runtime.ready && settings.rootTethering && !runtime.sharing && runtime.rootFailure != null) {
                error(runtime.rootFailure)
            }
            runtime.ready && (!settings.rootMode || runtime.rootRouting) && (!settings.rootTethering || runtime.sharing)
        }
        check(ready) { status.runtimeState().rootFailure ?: "Clash or hotspot sharing could not start" }
    }

    private suspend fun await(condition: () -> Boolean): Boolean =
        withTimeoutOrNull(15_000) {
            while (!condition()) delay(150)
            true
        } ?: false
}
