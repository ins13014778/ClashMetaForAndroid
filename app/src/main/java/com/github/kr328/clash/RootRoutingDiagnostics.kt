package com.github.kr328.clash

import android.content.Context
import android.os.Process
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

internal suspend fun Context.readRootRoutingDiagnostics(): String = withContext(Dispatchers.IO) {
    val dir = File(cacheDir, "root-tun").apply { mkdirs() }
    val downstreams = runCatching { File(dir, "downstreams").readText().trim().replace(Regex("\\s+"), ", ") }
        .getOrNull().orEmpty()
    val script = File(dir, "diagnose.sh")
    assets.open("cmfa-root-diagnose.sh").use { input ->
        script.outputStream().use { input.copyTo(it) }
    }
    val path = "'${script.absolutePath.replace("'", "'\\''")}'"
    val shell = ProcessBuilder("su", "-c", "exec timeout 7 /system/bin/sh $path ${Process.myUid()}").start()
    val report = try {
        val deadline = SystemClock.elapsedRealtime() + 9_000
        while (shell.isRunning()) {
            if (SystemClock.elapsedRealtime() >= deadline) throw IOException()
            delay(50)
        }
        if (shell.exitValue() != 0) throw IOException()
        shell.inputStream.bufferedReader().useLines { lines ->
            lines.mapNotNull { line ->
                val separator = line.indexOf('=')
                if (separator <= 0) null else line.substring(0, separator) to line.substring(separator + 1)
            }.toMap()
        }
    } finally {
        shell.destroy()
        shell.inputStream.close()
        shell.outputStream.close()
        shell.errorStream.close()
    }

    fun value(key: String) = report[key]?.takeIf { it.isNotBlank() } ?: "—"
    getString(com.github.kr328.clash.design.R.string.root_diagnostics_values,
        value("tun"), value("route"), value("local"), downstreams.ifEmpty { "—" },
        value("share"), value("tx_packets"), value("rx_packets"))
}

private fun java.lang.Process.isRunning(): Boolean = try {
    exitValue()
    false
} catch (_: IllegalThreadStateException) {
    true
}
