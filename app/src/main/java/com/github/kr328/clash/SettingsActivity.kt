package com.github.kr328.clash

import android.content.Intent
import android.os.Build
import com.github.kr328.clash.common.util.intent
import com.github.kr328.clash.design.SettingsDesign
import com.github.kr328.clash.design.R as DesignR
import com.github.kr328.clash.design.ui.ToastDuration
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.isActive
import kotlinx.coroutines.selects.select

class SettingsActivity : BaseActivity<SettingsDesign>() {
    override suspend fun main() {
        val design = SettingsDesign(this)

        setContentDesign(design)

        while (isActive) {
            select<Unit> {
                events.onReceive {

                }
                design.requests.onReceive {
                    when (it) {
                        SettingsDesign.Request.StartApp ->
                            startActivity(AppSettingsActivity::class.intent)
                        SettingsDesign.Request.StartNetwork ->
                            startActivity(NetworkSettingsActivity::class.intent)
                        SettingsDesign.Request.StartOverride ->
                            startActivity(OverrideSettingsActivity::class.intent)
                        SettingsDesign.Request.StartMetaFeature ->
                            startActivity(MetaFeatureSettingsActivity::class.intent)
                        SettingsDesign.Request.CheckGitHubUpdate -> design.checkGitHubUpdate()
                    }
                }
            }
        }
    }
    private suspend fun SettingsDesign.checkGitHubUpdate() {
        val update = try {
            GitHubUpdates.check(BuildConfig.VERSION_NAME, Build.SUPPORTED_ABIS, packageName)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            showToast(DesignR.string.github_update_failed, ToastDuration.Long)
            return
        }
        if (update == null) {
            showToast(DesignR.string.github_update_current, ToastDuration.Short)
            return
        }
        val download = update.download
        if (download == null) {
            showToast(DesignR.string.github_update_no_asset, ToastDuration.Long)
            return
        }
        if (isFinishing) return
        MaterialAlertDialogBuilder(this@SettingsActivity)
            .setTitle(DesignR.string.github_update)
            .setMessage(getString(DesignR.string.github_update_available, update.version))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(DesignR.string.github_update_download) { _, _ ->
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, download)) }.onFailure {
                    android.widget.Toast.makeText(this@SettingsActivity, DesignR.string.github_update_failed,
                        android.widget.Toast.LENGTH_LONG).show()
                }
            }
            .show()
    }
}
