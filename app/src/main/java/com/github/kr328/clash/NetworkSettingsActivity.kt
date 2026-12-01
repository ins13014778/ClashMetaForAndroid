package com.github.kr328.clash

import com.github.kr328.clash.common.util.intent
import com.github.kr328.clash.design.NetworkSettingsDesign
import com.github.kr328.clash.design.R as DesignR
import com.github.kr328.clash.util.withClash
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import com.github.kr328.clash.service.store.ServiceStore
import kotlinx.coroutines.isActive
import kotlinx.coroutines.selects.select

class NetworkSettingsActivity : BaseActivity<NetworkSettingsDesign>() {
    override suspend fun main() {
        val design = NetworkSettingsDesign(
            this,
            uiStore,
            ServiceStore(this),
            clashRunning,
        )

        setContentDesign(design)

        while (isActive) {
            select<Unit> {
                events.onReceive {
                    when (it) {
                        Event.ClashStart, Event.ClashStop, Event.ServiceRecreated ->
                            recreate()
                        else -> Unit
                    }
                }
                design.requests.onReceive {
                    when (it) {
                        NetworkSettingsDesign.Request.StartAccessControlList ->
                            startActivity(AccessControlActivity::class.intent)
                        NetworkSettingsDesign.Request.ShowRootDiagnostics -> showRootDiagnostics()
                        NetworkSettingsDesign.Request.ShowHotspotLog -> showHotspotLog()
                    }
                }
            }
        }
    }

    private suspend fun showRootDiagnostics() {
        val message = try {
            val mode = withClash { queryTunnelState().mode.name }
            getString(DesignR.string.root_diagnostics_mode, mode) + "\n" + readRootRoutingDiagnostics()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            getString(DesignR.string.root_diagnostics_unavailable)
        }
        if (isFinishing) return
        MaterialAlertDialogBuilder(this)
            .setTitle(DesignR.string.root_diagnostics)
            .setMessage(message)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private suspend fun showHotspotLog() {
        val entries = withClash { queryHotspotLog() }
        if (isFinishing) return
        MaterialAlertDialogBuilder(this)
            .setTitle(DesignR.string.hotspot_log_view)
            .setMessage(entries.ifBlank { getString(DesignR.string.hotspot_log_empty) })
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }
}
