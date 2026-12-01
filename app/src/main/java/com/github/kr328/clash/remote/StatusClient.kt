package com.github.kr328.clash.remote

import android.content.Context
import android.net.Uri
import com.github.kr328.clash.common.constants.Authorities
import com.github.kr328.clash.common.log.Log
import com.github.kr328.clash.service.StatusProvider

class StatusClient(private val context: Context) {
    private val uri: Uri
        get() {
            return Uri.Builder()
                .scheme("content")
                .authority(Authorities.STATUS_PROVIDER)
                .build()
        }

    data class RuntimeState(
        val running: Boolean,
        val ready: Boolean,
        val sharing: Boolean,
        val rootRouting: Boolean,
        val rootFailure: String?,
        val configRevision: Long,
        val configSucceeded: Boolean,
    )

    fun runtimeState(): RuntimeState {
        val state = checkNotNull(context.contentResolver.call(uri, StatusProvider.METHOD_RUNTIME_STATE, null, null))
        return RuntimeState(
            state.getBoolean("running"), state.getBoolean("ready"), state.getBoolean("sharing"),
            state.getBoolean("rootRouting"), state.getString("rootFailure"),
            state.getLong("configRevision"), state.getBoolean("configSucceeded"),
        )
    }

    fun currentProfile(): String? {
        return try {
            val result = context.contentResolver.call(
                uri,
                StatusProvider.METHOD_CURRENT_PROFILE,
                null,
                null
            )

            result?.getString("name")
        } catch (e: Exception) {
            Log.w("Query current profile: $e", e)

            null
        }
    }
}
