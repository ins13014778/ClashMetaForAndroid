package com.github.kr328.clash.design

import android.content.Context
import android.os.Build
import android.view.View
import com.github.kr328.clash.design.databinding.DesignSettingsCommonBinding
import com.github.kr328.clash.design.preference.*
import com.github.kr328.clash.design.model.NetworkSettings
import com.github.kr328.clash.design.util.applyFrom
import com.github.kr328.clash.design.util.bindAppBarElevation
import com.github.kr328.clash.design.util.layoutInflater
import com.github.kr328.clash.design.util.root
import com.github.kr328.clash.service.model.AccessControlMode

class NetworkSettingsDesign(
    context: Context,
    private val settings: NetworkSettings,
    private val confirmRoot: suspend () -> Boolean,
) : Design<NetworkSettingsDesign.Request>(context) {
    enum class Request {
        StartAccessControlList, CheckRootAccess, ShowRootDiagnostics, ShowHotspotLog, ManageSharing, ApplyNetwork, EditRouting, ManageAgent
    }

    private lateinit var rootAccess: ClickablePreference
    private lateinit var rootMode: SwitchPreference
    private lateinit var rootTethering: SwitchPreference
    private lateinit var hotspotLog: SwitchPreference

    private val binding = DesignSettingsCommonBinding
        .inflate(context.layoutInflater, context.root, false)

    override val root: View
        get() = binding.root

    fun updateRootAccess(summary: String) {
        rootAccess.summary = summary
    }

    fun clearRootOptions() {
        settings.rootMode = false
        settings.rootTethering = false
        settings.rootHotspotLog = false
        rootMode.checked = false
        rootTethering.checked = false
        hotspotLog.checked = false
        rootTethering.listener?.onChanged()
    }

    init {
        binding.surface = surface

        binding.activityBarLayout.applyFrom(context)

        binding.scrollRoot.bindAppBarElevation(binding.activityBarLayout)

        val screen = preferenceScreen(context) {
            val vpn = switch(
                value = settings::enableVpn,
                icon = R.drawable.ic_baseline_vpn_lock,
                title = R.string.route_system_traffic,
                summary = R.string.routing_via_vpn_service,
            )

            category(R.string.vpn_service_options)

            switch(
                value = settings::bypassPrivateNetwork,
                title = R.string.bypass_private_network,
                summary = R.string.bypass_private_network_summary,
            )

            switch(
                value = settings::dnsHijacking,
                title = R.string.dns_hijacking,
                summary = R.string.dns_hijacking_summary,
            )

            switch(
                value = settings::allowBypass,
                title = R.string.allow_bypass,
                summary = R.string.allow_bypass_summary,
            )

            switch(
                value = settings::allowIpv6,
                title = R.string.allow_ipv6,
                summary = R.string.allow_ipv6_summary,
            )

            if (Build.VERSION.SDK_INT >= 29) {
                switch(
                    value = settings::systemProxy,
                    title = R.string.system_proxy,
                    summary = R.string.system_proxy_summary,
                )
            }

            selectableList(
                value = settings::tunStackMode,
                values = arrayOf(
                    "system",
                    "gvisor",
                    "mixed",
                    "mips"
                ),
                valuesText = arrayOf(
                    R.string.tun_stack_system,
                    R.string.tun_stack_gvisor,
                    R.string.tun_stack_mixed,
                    R.string.tun_stack_mips
                ),
                title = R.string.tun_stack_mode,
            )

            selectableList(
                value = settings::accessControlMode,
                values = AccessControlMode.values(),
                valuesText = arrayOf(
                    R.string.allow_all_apps,
                    R.string.allow_selected_apps,
                    R.string.deny_selected_apps
                ),
                title = R.string.access_control_mode,
            )

            clickable(
                title = R.string.access_control_packages,
                summary = R.string.access_control_packages_summary,
            ) {
                clicked {
                    requests.trySend(Request.StartAccessControlList)
                }
            }

            category(R.string.root_options)

            rootAccess = clickable(title = R.string.root_check_access, summary = R.string.root_check_explanation) {
                clicked { requests.trySend(Request.CheckRootAccess) }
            }

            rootMode = switch(
                value = settings::rootMode,
                title = R.string.root_mode,
                summary = R.string.root_mode_summary,
                confirmChange = { enabled -> !enabled || confirmRoot() },
            )
            rootTethering = switch(
                value = settings::rootTethering,
                title = R.string.root_tethering,
                summary = R.string.root_tethering_summary,
                confirmChange = { enabled -> !enabled || confirmRoot() },
            )

            hotspotLog = switch(
                value = settings::rootHotspotLog,
                title = R.string.hotspot_log_record,
                summary = R.string.hotspot_log_summary,
                confirmChange = { enabled -> !enabled || (settings.rootTethering && confirmRoot()) },
            )
            clickable(title = R.string.sharing_devices, summary = R.string.sharing_devices_summary) {
                clicked { requests.trySend(Request.ManageSharing) }
            }
            clickable(title = R.string.hotspot_log_view) {
                clicked { requests.trySend(Request.ShowHotspotLog) }
            }
            clickable(title = R.string.root_diagnostics) {
                clicked { requests.trySend(Request.ShowRootDiagnostics) }
            }

            clickable(title = R.string.network_apply, summary = R.string.network_apply_summary) {
                clicked { requests.trySend(Request.ApplyNetwork) }
            }
            clickable(title = R.string.custom_routing) {
                clicked { requests.trySend(Request.EditRouting) }
            }
            clickable(title = R.string.agent_control) {
                clicked { requests.trySend(Request.ManageAgent) }
            }

            val updateAvailability = OnChangedListener {
                val rootEnabled = settings.rootMode
                val vpnEnabled = settings.enableVpn && !rootEnabled
                rootTethering.enabled = settings.rootTethering || rootEnabled || vpnEnabled
                hotspotLog.enabled = settings.rootTethering
                if (!settings.rootTethering) {
                    settings.rootHotspotLog = false
                    hotspotLog.checked = false
                }
            }
            vpn.listener = updateAvailability
            rootMode.listener = updateAvailability
            rootTethering.listener = updateAvailability
            updateAvailability.onChanged()
        }

        binding.content.addView(screen.root)
    }
}
