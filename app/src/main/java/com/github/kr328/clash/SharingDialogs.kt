package com.github.kr328.clash

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import com.github.kr328.clash.service.model.SharedDevice
import com.github.kr328.clash.service.model.SharingStatus
import com.github.kr328.clash.service.model.SharingTest
import com.github.kr328.clash.service.model.SpeedMeasurement
import com.github.kr328.clash.util.withClash
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import com.github.kr328.clash.design.R as DesignR

internal class SharingDialogs(private val activity: NetworkSettingsActivity) {
    fun show(): Unit = action {
        val status = withClash { Json.decodeFromString<SharingStatus>(querySharingStatus()) }
        val activeTest = withClash { Json.decodeFromString<SharingTest?>(querySharedDeviceTest()) }
        val items = mutableListOf<String>()
        val selected = mutableListOf<() -> Unit>()
        fun row(label: String, click: () -> Unit) {
            items.add(label)
            selected.add(click)
        }

        val discovery = when {
            !status.active -> activity.getString(DesignR.string.sharing_inactive)
            status.interfaces.isEmpty() -> activity.getString(DesignR.string.sharing_waiting)
            else -> activity.getString(DesignR.string.sharing_interfaces, status.interfaces.joinToString(), activity.getString(
                if (status.frameworkEvents) DesignR.string.sharing_framework else DesignR.string.sharing_polling,
            ))
        }
        val summary = if (status.active && status.mode != "Rule") {
            "$discovery\n${activity.getString(DesignR.string.sharing_rule_mode)}"
        } else discovery
        row(summary) { show() }
        if (activeTest != null) row(activity.getString(DesignR.string.sharing_test_view)) { testDialog(activeTest) }
        for (device in status.devices) {
            val ip = device.addresses.joinToString().ifEmpty { activity.getString(DesignR.string.sharing_device_offline) }
            val policy = device.policy ?: activity.getString(DesignR.string.sharing_follow_profile)
            row("${device.mac} · $policy\n$ip") { deviceDialog(device, status.targets) }
        }
        if (status.active && status.interfaces.isNotEmpty() && status.devices.isEmpty()) {
            row(activity.getString(DesignR.string.sharing_waiting_device)) { show() }
        }
        MaterialAlertDialogBuilder(activity)
            .setTitle(DesignR.string.sharing_devices)
            .setItems(items.toTypedArray()) { _, which -> selected[which]() }
            .setNeutralButton(DesignR.string.sharing_refresh) { _, _ -> show() }
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun deviceDialog(device: SharedDevice, targets: List<String>) {
        val policy = device.policy ?: activity.getString(DesignR.string.sharing_follow_profile)
        val address = device.addresses.joinToString().ifEmpty { activity.getString(DesignR.string.sharing_device_offline) }
        val message = listOf(address, device.interfaces.joinToString(), policy, activity.getString(DesignR.string.sharing_policy_summary))
            .filter(String::isNotBlank).joinToString("\n")
        val dialog = MaterialAlertDialogBuilder(activity).setTitle(device.mac).setMessage(message)
            .setNegativeButton(DesignR.string.sharing_back) { _, _ -> show() }
        if (device.addresses.isNotEmpty() || device.policy != null) {
            dialog.setPositiveButton(DesignR.string.sharing_policy) { _, _ -> policyDialog(device, targets) }
        }
        if (device.canTest) dialog.setNeutralButton(DesignR.string.sharing_test) { _, _ -> chooseTest(device) }
        dialog.show()
    }

    private fun policyDialog(device: SharedDevice, targets: List<String>) {
        val choices = listOf<String?>(null) + targets.takeIf { device.addresses.isNotEmpty() }.orEmpty()
        val labels = choices.map { it ?: activity.getString(DesignR.string.sharing_follow_profile) }
        MaterialAlertDialogBuilder(activity)
            .setTitle(DesignR.string.sharing_policy)
            .setSingleChoiceItems(labels.toTypedArray(), choices.indexOf(device.policy)) { dialog, index ->
                dialog.dismiss()
                action {
                    withClash { setSharedDevicePolicy(device.mac, choices[index]) }
                    show()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun chooseTest(device: SharedDevice) {
        MaterialAlertDialogBuilder(activity)
            .setTitle(DesignR.string.sharing_test)
            .setMessage(DesignR.string.sharing_test_options)
            .setPositiveButton(DesignR.string.sharing_test_lan) { _, _ -> startTest(device, false) }
            .setNeutralButton(DesignR.string.sharing_test_wan) { _, _ -> startTest(device, true) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun startTest(device: SharedDevice, internet: Boolean) = action {
        val test = withClash { Json.decodeFromString<SharingTest>(startSharedDeviceTest(device.mac, internet)) }
        testDialog(test)
    }

    private fun testDialog(test: SharingTest) {
        val message = buildString {
            if (test.remainingSeconds > 0) {
                appendLine(activity.getString(DesignR.string.sharing_test_instruction, test.client, test.remainingSeconds))
                appendLine(test.url)
            } else appendLine(activity.getString(DesignR.string.sharing_test_expired))
            test.result?.let { result ->
                appendLine()
                appendLine(format(activity.getString(DesignR.string.sharing_test_lan), result.lan))
                result.internet?.let { appendLine(format("Cloudflare", it)) }
            }
        }
        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle(DesignR.string.sharing_test)
            .setMessage(message)
            .setNeutralButton(DesignR.string.sharing_refresh) { _, _ ->
                action {
                    val latest = withClash { Json.decodeFromString<SharingTest?>(querySharedDeviceTest()) }
                    if (latest == null) show() else testDialog(latest)
                }
            }
            .setNegativeButton(DesignR.string.sharing_close_test) { _, _ ->
                action {
                    withClash { stopSharedDeviceTest() }
                    show()
                }
            }
        if (test.remainingSeconds > 0) {
            dialog.setPositiveButton(DesignR.string.sharing_copy_test_link) { _, _ ->
                val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText(activity.getString(DesignR.string.sharing_test), test.url))
                show()
            }
        }
        dialog.show()
    }

    private fun format(label: String, sample: SpeedMeasurement): String {
        val summary = activity.getString(DesignR.string.sharing_measurement, label,
            sample.latencyMs, sample.downloadMbps, sample.uploadMbps)
        return sample.egressIp?.let { "$summary\n${activity.getString(DesignR.string.sharing_egress_ip, it)}" } ?: summary
    }

    private fun action(block: suspend () -> Unit) {
        activity.launch {
            try {
                withTimeout(8_000) { if (!activity.isFinishing) block() }
            } catch (_: TimeoutCancellationException) {
                Toast.makeText(activity, DesignR.string.sharing_error, Toast.LENGTH_LONG).show()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(activity, e.localizedMessage ?: activity.getString(DesignR.string.sharing_error), Toast.LENGTH_LONG).show()
            }
        }
    }
}
