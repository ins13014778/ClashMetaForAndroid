package com.github.kr328.clash.design.model

import com.github.kr328.clash.design.store.UiStore
import com.github.kr328.clash.service.model.AccessControlMode
import com.github.kr328.clash.service.store.ServiceStore

data class NetworkSettings(
    var enableVpn: Boolean,
    var bypassPrivateNetwork: Boolean,
    var dnsHijacking: Boolean,
    var allowBypass: Boolean,
    var allowIpv6: Boolean,
    var systemProxy: Boolean,
    var tunStackMode: String,
    var accessControlMode: AccessControlMode,
    var accessControlPackages: Set<String>,
    var rootMode: Boolean,
    var rootTethering: Boolean,
    var rootHotspotLog: Boolean,
    var dynamicNotification: Boolean,
) {
    val requiresRoot: Boolean
        get() = rootMode || rootTethering

    fun save(ui: UiStore, service: ServiceStore) {
        ui.enableVpn = enableVpn
        service.bypassPrivateNetwork = bypassPrivateNetwork
        service.dnsHijacking = dnsHijacking
        service.allowBypass = allowBypass
        service.allowIpv6 = allowIpv6
        service.systemProxy = systemProxy
        service.tunStackMode = tunStackMode
        service.accessControlMode = accessControlMode
        service.accessControlPackages = accessControlPackages
        service.rootMode = rootMode
        service.rootTethering = rootTethering
        service.rootHotspotLog = rootHotspotLog
        service.dynamicNotification = dynamicNotification
    }

    companion object {
        fun read(ui: UiStore, service: ServiceStore) = NetworkSettings(
            ui.enableVpn, service.bypassPrivateNetwork, service.dnsHijacking, service.allowBypass,
            service.allowIpv6, service.systemProxy, service.tunStackMode, service.accessControlMode,
            service.accessControlPackages, service.rootMode, service.rootTethering, service.rootHotspotLog, service.dynamicNotification,
        )
    }
}
