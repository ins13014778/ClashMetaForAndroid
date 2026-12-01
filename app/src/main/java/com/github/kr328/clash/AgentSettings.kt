package com.github.kr328.clash

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.core.content.getSystemService
import com.github.kr328.clash.design.R as DesignR
import com.google.android.material.dialog.MaterialAlertDialogBuilder

internal fun NetworkSettingsActivity.showAgentSettings() {
    val secret = AgentControl.token
    val dialog = MaterialAlertDialogBuilder(this)
        .setTitle(DesignR.string.agent_control)
        .setNegativeButton(android.R.string.cancel, null)

    if (secret == null) {
        dialog.setMessage(DesignR.string.agent_control_stopped)
            .setPositiveButton(DesignR.string.agent_control_enable) { _, _ ->
                try {
                    AgentControl.start(this)
                    showAgentSettings()
                } catch (e: Exception) {
                    Toast.makeText(this, e.localizedMessage, Toast.LENGTH_LONG).show()
                }
            }
    } else {
        dialog.setMessage("127.0.0.1:${AgentControl.PORT}\n\n$secret")
            .setNeutralButton(DesignR.string.agent_control_disable) { _, _ -> AgentControl.stop() }
            .setPositiveButton(DesignR.string.agent_token_copy) { _, _ ->
                getSystemService<ClipboardManager>()?.setPrimaryClip(ClipData.newPlainText("MCP token", secret).apply {
                    if (android.os.Build.VERSION.SDK_INT >= 24) {
                        description.extras = android.os.PersistableBundle().apply {
                            putBoolean("android.content.extra.IS_SENSITIVE", true)
                        }
                    }
                })
            }
    }

    dialog.show().window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
}
