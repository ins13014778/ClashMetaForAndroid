package com.github.kr328.clash.service.root

import android.content.Context
import android.net.TetheringInterface
import android.net.TetheringManager
import android.os.Build
import androidx.annotation.RequiresApi
import com.github.kr328.clash.common.log.Log
import kotlinx.coroutines.channels.Channel

internal class TetheringWatcher(context: Context) : AutoCloseable {
    val events = Channel<String>(Channel.CONFLATED)
    private val registration = if (Build.VERSION.SDK_INT >= 36) {
        runCatching { Api36.register(context, events) }.onFailure {
            Log.w("Tethering callbacks unavailable, using routing discovery", it)
        }.getOrNull()
    } else null

    override fun close() {
        registration?.let { runCatching { it.close() } }
        events.close()
    }

    @RequiresApi(36)
    private object Api36 {
        private val interfaceName = Regex("[a-zA-Z0-9_.:-]{1,15}")

        fun register(context: Context, events: Channel<String>): AutoCloseable {
            val manager = requireNotNull(context.getSystemService(TetheringManager::class.java))
            val callback = object : TetheringManager.TetheringEventCallback {
                override fun onTetheredInterfacesChanged(interfaces: MutableSet<TetheringInterface>) {
                    val names = interfaces.asSequence().map { it.`interface` }
                        .filter { interfaceName.matches(it) && it != "lo" }.distinct().sorted()
                    events.trySend(names.joinToString("\n"))
                }
            }
            manager.registerTetheringEventCallback(context.mainExecutor, callback)
            return AutoCloseable { manager.unregisterTetheringEventCallback(callback) }
        }
    }
}
