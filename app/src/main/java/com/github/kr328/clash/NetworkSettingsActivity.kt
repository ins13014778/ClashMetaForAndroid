package com.github.kr328.clash

import com.github.kr328.clash.common.util.intent
import com.github.kr328.clash.design.NetworkSettingsDesign
import com.github.kr328.clash.design.model.NetworkSettings
import com.github.kr328.clash.design.ui.ToastDuration
import com.github.kr328.clash.design.R as DesignR
import com.github.kr328.clash.util.withClash
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import com.github.kr328.clash.service.store.ServiceStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.selects.select

class NetworkSettingsActivity : BaseActivity<NetworkSettingsDesign>() {
    override suspend fun main() {
        val service = ServiceStore(this)
        var baseline = withContext(Dispatchers.IO) { NetworkSettings.read(uiStore, service) }
        val draft = baseline.copy()
        val design = NetworkSettingsDesign(this, draft)
        setContentDesign(design)

        while (isActive) {
            select<Unit> {
                events.onReceive {}
                design.requests.onReceive {
                    when (it) {
                        NetworkSettingsDesign.Request.StartAccessControlList ->
                            startActivity(AccessControlActivity::class.intent)
                        NetworkSettingsDesign.Request.ShowRootDiagnostics -> showRootDiagnostics()
                        NetworkSettingsDesign.Request.ShowHotspotLog -> showHotspotLog()
                        NetworkSettingsDesign.Request.EditRouting -> {
                            try {
                                editCustomRouting()
                            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                                design.showToast(DesignR.string.network_apply_failed, ToastDuration.Long)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                design.showToast(e.localizedMessage ?: getString(DesignR.string.network_apply_failed), ToastDuration.Long)
                            }
                        }
                        NetworkSettingsDesign.Request.ManageAgent -> showAgentSettings()
                        NetworkSettingsDesign.Request.ApplyNetwork -> {
                            val previous = baseline.copy()
                            val requested = draft.copy()
                            try {
                                if (clashRunning && requested.enableVpn && !requested.rootMode) {
                                    val consent = android.net.VpnService.prepare(this@NetworkSettingsActivity)
                                    if (consent != null) {
                                        val response = startActivityForResult(
                                            androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(),
                                            consent,
                                        )
                                        check(response.resultCode == android.app.Activity.RESULT_OK) { "VPN permission is required" }
                                    }
                                }
                                val result = NetworkChanges.change(applicationContext) { current ->
                                    check(current.copy(accessControlPackages = previous.accessControlPackages, dynamicNotification = previous.dynamicNotification) == previous) {
                                        getString(DesignR.string.network_apply_stale)
                                    }
                                    requested.copy(accessControlPackages = current.accessControlPackages, dynamicNotification = current.dynamicNotification)
                                }.await()
                                baseline = withContext(Dispatchers.IO) { NetworkSettings.read(uiStore, service) }
                                design.showToast(
                                    if (result == "restarted") DesignR.string.network_reconnected else DesignR.string.network_saved,
                                    ToastDuration.Short,
                                )
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                design.showToast(e.message ?: getString(DesignR.string.network_apply_failed), ToastDuration.Long)
                            }
                        }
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
