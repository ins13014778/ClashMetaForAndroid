package com.github.kr328.clash

import com.github.kr328.clash.common.util.intent
import com.github.kr328.clash.design.NetworkSettingsDesign
import com.github.kr328.clash.design.model.NetworkSettings
import com.github.kr328.clash.design.ui.ToastDuration
import com.github.kr328.clash.design.R as DesignR
import com.github.kr328.clash.remote.StatusClient
import com.github.kr328.clash.service.root.RootAccess
import com.github.kr328.clash.service.root.RootAccessException
import com.github.kr328.clash.util.withClash
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import com.github.kr328.clash.service.store.ServiceStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.selects.select

class NetworkSettingsActivity : BaseActivity<NetworkSettingsDesign>() {
    private var checkingRoot = false
    private var checkedRoot: RootAccess.Result? = null

    override suspend fun main() {
        val service = ServiceStore(this)
        var baseline = withContext(Dispatchers.IO) { NetworkSettings.read(uiStore, service) }
        val draft = baseline.copy()
        val sharing = SharingDialogs(this)
        val design = NetworkSettingsDesign(this, draft, ::confirmRoot)
        setContentDesign(design)
        if (draft.requiresRoot) confirmRoot()
        refreshRootStatus()

        while (isActive) {
            select<Unit> {
                events.onReceive {
                    when (it) {
                        Event.ActivityStart, Event.ClashStart, Event.ClashStop, Event.ProfileLoaded -> refreshRootStatus()
                        else -> Unit
                    }
                }
                design.requests.onReceive {
                    when (it) {
                        NetworkSettingsDesign.Request.StartAccessControlList ->
                            startActivity(AccessControlActivity::class.intent)
                        NetworkSettingsDesign.Request.CheckRootAccess -> confirmRoot()
                        NetworkSettingsDesign.Request.ShowRootDiagnostics -> showRootDiagnostics()
                        NetworkSettingsDesign.Request.ManageSharing -> sharing.show()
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
                                if (requested.requiresRoot) checkedRoot = RootAccess.Result.Granted
                                refreshRootStatus()
                                design.showToast(
                                    if (result == "restarted") DesignR.string.network_reconnected else DesignR.string.network_saved,
                                    ToastDuration.Short,
                                )
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: RootAccessException) {
                                checkedRoot = null
                                design.clearRootOptions()
                                design.updateRootAccess(e.message.orEmpty())
                                design.showToast(e.message.orEmpty(), ToastDuration.Long)
                            } catch (e: Exception) {
                                refreshRootStatus()
                                design.showToast(e.message ?: getString(DesignR.string.network_apply_failed), ToastDuration.Long)
                            }
                        }
                    }
                }
            }
        }
    }

    private suspend fun confirmRoot(): Boolean {
        val current = design ?: return false
        if (checkingRoot) return false
        checkingRoot = true
        current.updateRootAccess(getString(DesignR.string.root_check_in_progress))
        try {
            val result = RootAccess.check(this)
            checkedRoot = result
            if (result != RootAccess.Result.Granted) current.clearRootOptions()
            refreshRootStatus()
            if (result != RootAccess.Result.Granted) current.showToast(getString(result.message), ToastDuration.Long)
            return result == RootAccess.Result.Granted
        } finally {
            checkingRoot = false
        }
    }

    private suspend fun refreshRootStatus() {
        val current = design ?: return
        val runtime = withContext(Dispatchers.IO) { StatusClient(this@NetworkSettingsActivity).runtimeState() }
        val permission = checkedRoot?.let { getString(it.message) } ?: getString(DesignR.string.root_check_explanation)
        val status = when {
            runtime.rootRouting && runtime.sharing -> DesignR.string.root_runtime_both
            runtime.rootRouting -> DesignR.string.root_runtime_local
            runtime.sharing -> DesignR.string.root_runtime_sharing
            else -> DesignR.string.root_runtime_idle
        }
        current.updateRootAccess(listOfNotNull(permission, getString(status), runtime.rootFailure?.lineSequence()?.firstOrNull()).joinToString("\n"))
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
        val recording = withContext(Dispatchers.IO) {
            StatusClient(this@NetworkSettingsActivity).runtimeState().sharing && ServiceStore(this@NetworkSettingsActivity).rootHotspotLog
        }
        val entries = if (recording) withClash { queryHotspotLog() }
            else getString(DesignR.string.hotspot_log_not_running)
        if (isFinishing) return
        MaterialAlertDialogBuilder(this)
            .setTitle(DesignR.string.hotspot_log_view)
            .setMessage(entries.ifBlank { getString(DesignR.string.hotspot_log_empty) })
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }
}
