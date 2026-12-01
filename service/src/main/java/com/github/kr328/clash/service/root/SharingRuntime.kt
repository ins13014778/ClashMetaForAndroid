package com.github.kr328.clash.service.root

import android.content.Context
import com.github.kr328.clash.core.Clash
import com.github.kr328.clash.core.model.ProxySort
import com.github.kr328.clash.service.model.SharedDevice
import com.github.kr328.clash.service.model.SharingStatus
import com.github.kr328.clash.service.model.SharingTest
import com.github.kr328.clash.service.store.ServiceStore
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

internal object SharingRuntime {
    const val MAX_PEER_BYTES = 48 * 1024

    private var active = false
    private var frameworkEvents = false
    private var clients = SharingPeers()
    private var policies = emptyMap<String, String>()
    private var activeRoutes = emptyMap<String, String>()
    private var test: SharingSpeedServer? = null
    private var testMac: String? = null

    @Synchronized
    fun start(context: Context) {
        close()
        policies = loadPolicies(context)
        active = true
    }

    @Synchronized
    fun update(peers: SharingPeers, events: Boolean) {
        if (!active) return
        frameworkEvents = events
        if (clients == peers) return
        clients = peers
        applyRoutes()
        val speedTest = test ?: return
        if (testMac?.let(clients::testAddress) != speedTest.addresses) stopTest()
    }

    @Synchronized
    fun status(context: Context): SharingStatus {
        val saved = if (active) policies else loadPolicies(context)
        val connected = clients.peers.groupBy { it.mac }
        val devices = (connected.keys + saved.keys).map { mac ->
            val records = connected[mac].orEmpty()
            SharedDevice(
                mac, records.map { it.device }.distinct(), records.mapNotNull { it.address.hostAddress }.distinct(),
                saved[mac], clients.testAddress(mac) != null,
            )
        }.sortedWith(compareBy<SharedDevice> { it.addresses.isEmpty() }.thenBy { it.mac })
        return SharingStatus(active, frameworkEvents, clients.interfaces, devices,
            Clash.queryTunnelState().mode.name, if (active) targets() else emptyList())
    }

    @Synchronized
    fun setPolicy(context: Context, mac: String, target: String?) {
        require(SharingPeers.macAddress.matches(mac))
        val saved = if (active) policies else loadPolicies(context)
        if (target != null) {
            require(active && clients.peers.any { it.mac == mac }) { "Device is no longer present" }
            require(target in targets()) { "Policy is missing from the active profile" }
            require(mac in saved || saved.size < 128) { "At most 128 devices can have policies" }
        }
        val next = if (target == null) saved - mac else saved + (mac to target)
        ServiceStore(context).sharedDevicePolicies = Json.encodeToString(next)
        policies = next
        applyRoutes()
    }

    @Synchronized
    fun startTest(context: Context, mac: String, internet: Boolean): SharingTest {
        check(active) { "Start Clash with Root tethering enabled" }
        val addresses = clients.testAddress(mac) ?: error("The device has no usable IPv4 address")
        val page = context.assets.open("cmfa-sharing-test.html").use { it.readBytes() }
        stopTest()
        val server = SharingSpeedServer(addresses, page, internet)
        test = server
        testMac = mac
        return server.status()
    }

    @Synchronized
    fun testStatus(): SharingTest? = test?.status()

    @Synchronized
    fun stopTest() {
        test?.close()
        test = null
        testMac = null
    }

    @Synchronized
    fun close() {
        stopTest()
        active = false
        frameworkEvents = false
        clients = SharingPeers()
        policies = emptyMap()
        applyRoutes()
    }

    private fun applyRoutes() {
        val routes = if (active) clients.routes(policies) else emptyMap()
        if (activeRoutes != routes) {
            Clash.setSharedDeviceRoutes(Json.encodeToString(routes))
            activeRoutes = routes
        }
    }

    private fun loadPolicies(context: Context): Map<String, String> =
        runCatching { Json.decodeFromString<Map<String, String>>(ServiceStore(context).sharedDevicePolicies) }
            .getOrDefault(emptyMap())

    private fun targets(): List<String> {
        val names = runCatching { Clash.queryGroup("GLOBAL", ProxySort.Title).proxies.map { it.name } }.getOrDefault(emptyList())
        return (listOf("DIRECT", "REJECT", "GLOBAL") + names).distinct().filter { it.length in 1..256 }.sorted()
    }
}
