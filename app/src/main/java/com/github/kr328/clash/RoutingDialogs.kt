package com.github.kr328.clash

import android.widget.EditText
import android.widget.Toast
import com.github.kr328.clash.core.Clash
import com.github.kr328.clash.core.model.CustomRouting
import com.github.kr328.clash.design.R as DesignR
import com.github.kr328.clash.remote.StatusClient
import com.github.kr328.clash.service.store.ServiceStore
import com.github.kr328.clash.util.withClash
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

internal suspend fun NetworkSettingsActivity.editCustomRouting() {
    val current = withTimeout(5000) {
        withClash { queryOverride(Clash.OverrideSlot.Persist).customRouting.orEmpty() }
    }
    val draft = current.toMutableList()
    val context = this

    fun showRules() {
        if (isFinishing || isDestroyed) return
        val menu = MaterialAlertDialogBuilder(context)
            .setTitle(DesignR.string.custom_routing)
            .setNeutralButton(DesignR.string.custom_routing_add) { _, _ ->
                launch {
                    try {
                        addCustomRoute(draft, ::showRules)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Toast.makeText(context, e.localizedMessage, Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(DesignR.string.network_apply) { _, _ ->
                launch {
                    try {
                        if (current != draft) {
                            ProxyConfiguration.change(applicationContext) { override ->
                                check(override.customRouting.orEmpty() == current) { getString(DesignR.string.network_apply_stale) }
                                override.copy(customRouting = draft.toList())
                            }.await()
                        }
                        Toast.makeText(context, DesignR.string.network_saved, Toast.LENGTH_SHORT).show()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Toast.makeText(context, e.localizedMessage, Toast.LENGTH_LONG).show()
                    }
                }
            }
        if (draft.isEmpty()) {
            menu.setMessage(DesignR.string.custom_routing_description)
        } else {
            menu.setItems(draft.map { "${it.value} → ${it.target}" }.toTypedArray()) { _, position ->
                MaterialAlertDialogBuilder(context)
                    .setTitle(draft[position].value)
                    .setItems(arrayOf(getString(DesignR.string.custom_routing_move_up), getString(DesignR.string.custom_routing_delete))) { _, action ->
                        if (action == 0 && position > 0) {
                            val rule = draft.removeAt(position)
                            draft.add(position - 1, rule)
                        } else if (action == 1) {
                            draft.removeAt(position)
                        }
                        showRules()
                    }
                    .setNegativeButton(android.R.string.cancel) { _, _ -> showRules() }
                    .show()
            }
        }
        menu.show()
    }

    showRules()
}

private suspend fun NetworkSettingsActivity.addCustomRoute(draft: MutableList<CustomRouting>, done: () -> Unit) {
    val ready = withContext(Dispatchers.IO) { StatusClient(this@addCustomRoute).runtimeState().ready }
    if (!ready) {
        Toast.makeText(this, DesignR.string.custom_routing_start_first, Toast.LENGTH_LONG).show()
        done()
        return
    }
    val targets = withTimeout(5000) { ProxyConfiguration.targets() }.toTypedArray()
    fun pickTarget(type: CustomRouting.Type, value: String) {
        MaterialAlertDialogBuilder(this)
            .setTitle(DesignR.string.custom_routing_target)
            .setItems(targets) { _, target ->
                try {
                    require(draft.size < 128) { "At most 128 custom rules are supported" }
                    draft += ProxyConfiguration.normalize(this, CustomRouting(type, value, targets[target]))
                } catch (e: Exception) {
                    Toast.makeText(this, e.localizedMessage, Toast.LENGTH_LONG).show()
                }
                done()
            }
            .setNegativeButton(android.R.string.cancel) { _, _ -> done() }
            .show()
    }
    val labels = arrayOf(DesignR.string.custom_route_app, DesignR.string.custom_route_domain, DesignR.string.custom_route_suffix)
    MaterialAlertDialogBuilder(this)
        .setTitle(DesignR.string.custom_routing_add)
        .setItems(labels.map(::getString).toTypedArray()) { _, selected ->
            val type = CustomRouting.Type.values()[selected]
            if (type == CustomRouting.Type.App) {
                if (android.os.Build.VERSION.SDK_INT < 29 || ServiceStore(this).rootMode) {
                    Toast.makeText(this, DesignR.string.custom_routing_app_vpn, Toast.LENGTH_LONG).show()
                    done()
                } else {
                    launch {
                        val apps = withContext(Dispatchers.IO) { ProxyConfiguration.applications(this@addCustomRoute) }
                        MaterialAlertDialogBuilder(this@addCustomRoute)
                            .setTitle(DesignR.string.custom_route_app)
                            .setItems(apps.map { "${it.second}\n${it.first}" }.toTypedArray()) { _, app ->
                                pickTarget(type, apps[app].first)
                            }
                            .setNegativeButton(android.R.string.cancel) { _, _ -> done() }
                            .show()
                    }
                }
            } else {
                val field = EditText(this).apply {
                    hint = "example.com"
                    inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
                    isSingleLine = true
                }
                MaterialAlertDialogBuilder(this)
                    .setTitle(labels[selected])
                    .setView(field)
                    .setPositiveButton(android.R.string.ok) { _, _ -> pickTarget(type, field.text.toString()) }
                    .setNegativeButton(android.R.string.cancel) { _, _ -> done() }
                    .show()
            }
        }
        .setNegativeButton(android.R.string.cancel) { _, _ -> done() }
        .show()
}
