package com.github.kr328.clash

import android.content.Context
import android.os.Build
import com.github.kr328.clash.core.Clash
import com.github.kr328.clash.core.model.ConfigurationOverride
import com.github.kr328.clash.core.model.CustomRouting
import com.github.kr328.clash.core.model.PortForward
import com.github.kr328.clash.service.remote.IClashManager
import com.github.kr328.clash.core.model.ProxySort
import com.github.kr328.clash.remote.StatusClient
import com.github.kr328.clash.service.store.ServiceStore
import com.github.kr328.clash.util.withClash
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import java.net.IDN

internal object ProxyConfiguration {
    val json = Json { ignoreUnknownKeys = false }
    private val port = "[0-9]{1,5}".toRegex()
    private val endpoint = Regex("""(?:\[[a-fA-F0-9:]+]|[a-zA-Z0-9._-]+):([0-9]{1,5})""")

    suspend fun targets(): List<String> = withClash {
        (listOf("DIRECT", "REJECT", "GLOBAL") + queryProxyGroup("GLOBAL", ProxySort.Title).proxies.map { it.name })
            .distinct().filter { it == it.trim() && it.none { c -> c in ",\r\n" } }.sorted()
    }

    fun applications(context: Context): List<Pair<String, String>> {
        val pm = context.packageManager
        val packages = pm.getInstalledApplications(0)
        val uidCounts = packages.groupingBy { it.uid }.eachCount()
        return packages.asSequence()
            .filter { it.packageName != context.packageName && uidCounts[it.uid] == 1 }
            .map { it.packageName to it.loadLabel(pm).toString() }
            .sortedBy { it.second.lowercase() }
            .toList()
    }

    fun normalize(context: Context, rule: CustomRouting): CustomRouting {
        val value = when (rule.type) {
            CustomRouting.Type.App -> {
                require(Build.VERSION.SDK_INT >= 29 && !ServiceStore(context).rootMode) {
                    "App-to-node rules require Android VPN mode on Android 10 or newer"
                }
                val app = context.packageManager.getApplicationInfo(rule.value, 0)
                require(context.packageManager.getPackagesForUid(app.uid)?.size == 1 && app.packageName != context.packageName) {
                    "This app does not have a distinct Android UID"
                }
                rule.value
            }
            else -> {
                val domain = IDN.toASCII(rule.value.trim().trimEnd('.'), IDN.USE_STD3_ASCII_RULES).lowercase()
                require(domain.length in 1..253 && domain.split('.').all { it.length in 1..63 }) { "Invalid domain" }
                domain
            }
        }
        require(rule.target.length in 1..256 && rule.target == rule.target.trim() && rule.target.none { it in ",\r\n" }) {
            "Invalid routing target"
        }
        return rule.copy(value = value)
    }

    fun checkTunnels(tunnels: List<PortForward>) {
        require(tunnels.size <= 64) { "At most 64 port forwards are supported" }
        val bindings = mutableSetOf<Pair<String, String>>()
        for (tunnel in tunnels) {
            require('/' !in tunnel.proxy) { "The forward proxy name cannot contain '/'" }
            require(tunnel.network.isNotEmpty() && tunnel.network.toSet().size == tunnel.network.size &&
                tunnel.network.all { it == "tcp" || it == "udp" }) { "Use tcp and/or udp" }
            for (address in listOf(tunnel.address, tunnel.target)) {
                val number = endpoint.matchEntire(address)?.groupValues?.get(1)
                require(number != null && port.matches(number) && number.toInt() in 1..65535) {
                    "Expected host:port or [IPv6]:port"
                }
            }
            require(tunnel.address.startsWith("127.0.0.1:")) { "Forward listeners must bind to 127.0.0.1" }
            val binding = tunnel.address.substringAfterLast(':').toInt().toString()
            tunnel.network.forEach { require(bindings.add(it to binding)) { "Duplicate forward listener" } }
        }
    }

    fun change(context: Context, transform: suspend (ConfigurationOverride) -> ConfigurationOverride) = SettingsTransactions.submit {
        val status = StatusClient(context.applicationContext)
        val previous = manager { queryOverride(Clash.OverrideSlot.Persist) }
        val next = transform(previous)
        if (next == previous) return@submit "unchanged"
        val ports = listOf(next.httpPort, next.socksPort, next.mixedPort, next.redirectPort, next.tproxyPort)
            .filterNotNull()
        require(ports.all { it in 0..65535 } && ports.filter { it != 0 }.let { it.size == it.distinct().size }) {
            "Use distinct ports from 1 to 65535 or 0 to disable a listener"
        }
        val before = status.runtimeState()
        try {
            manager { patchOverride(Clash.OverrideSlot.Persist, next) }
            check(manager { queryOverride(Clash.OverrideSlot.Persist) } == next) { "Configuration was not saved" }
            if (!before.ready) return@submit "saved"
            awaitReload(status, before.configRevision)
            val bound = manager { queryConfiguration() }
            val changes = listOf(
                Triple(previous.httpPort, next.httpPort, bound.httpPort),
                Triple(previous.socksPort, next.socksPort, bound.socksPort),
                Triple(previous.mixedPort, next.mixedPort, bound.mixedPort),
                Triple(previous.redirectPort, next.redirectPort, bound.redirectPort),
                Triple(previous.tproxyPort, next.tproxyPort, bound.tproxyPort),
            )
            check(changes.all { (old, requested, actual) -> old == requested || requested == null || requested == actual }) {
                "The requested proxy port could not bind"
            }
            "reloaded"
        } catch (failure: Exception) {
            val restore = runCatching {
                val revision = status.runtimeState()
                manager { patchOverride(Clash.OverrideSlot.Persist, previous) }
                if (revision.ready) awaitReload(status, revision.configRevision)
            }
            if (restore.isFailure) throw IllegalStateException("Apply failed and rollback could not be confirmed", failure)
            throw IllegalStateException(failure.message, failure)
        }
    }

    private suspend fun <T> manager(block: suspend IClashManager.() -> T): T =
        withTimeout(5000) { withClash(block = block) }

    private suspend fun awaitReload(status: StatusClient, revision: Long) {
        withTimeout(10_000) {
            while (true) {
                val state = status.runtimeState()
                check(state.running) { "Clash stopped during reload" }
                if (state.configRevision != revision) {
                    check(state.configSucceeded) { "Mihomo rejected the configuration" }
                    break
                }
                delay(100)
            }
        }
    }
}
