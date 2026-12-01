package com.github.kr328.clash.service.root

import android.content.Context
import androidx.annotation.StringRes
import com.github.kr328.clash.service.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException

class RootAccessException(message: String) : IOException(message)

object RootAccess {
    enum class Result(@StringRes val message: Int) {
        Granted(R.string.root_access_granted),
        MissingSu(R.string.root_su_missing),
        Denied(R.string.root_permission_required),
        MissingHelper(R.string.root_helper_unavailable),
        TunUnavailable(R.string.root_access_tun_unavailable),
        TimedOut(R.string.root_access_timeout),
    }

    private val mutex = Mutex()
    private const val READY = "CMFA_ROOT_TUN_READY"

    internal fun helper(context: Context) = File(context.applicationInfo.nativeLibraryDir, "libcmfa_root_tun.so")

    internal fun quote(value: String) = "'${value.replace("'", "'\\''")}'"

    suspend fun requireAvailable(context: Context) {
        val result = check(context)
        if (result != Result.Granted) throw RootAccessException(context.getString(result.message))
    }

    suspend fun check(context: Context): Result = mutex.withLock {
        withContext(Dispatchers.IO) {
            val helper = helper(context)
            if (!helper.canExecute()) return@withContext Result.MissingHelper
            val process = try {
                ProcessBuilder("su", "-c", "exec ${quote(helper.absolutePath)} --probe")
                    .redirectErrorStream(true)
                    .start()
            } catch (_: IOException) {
                return@withContext Result.MissingSu
            } catch (_: SecurityException) {
                return@withContext Result.Denied
            }

            try {
                process.outputStream.close()
                val output = StringBuilder()
                val chunk = ByteArray(512)
                fun consumeOutput() {
                    val input = process.inputStream
                    val count = input.read(chunk, 0, minOf(input.available(), chunk.size))
                    if (count > 0) {
                        output.append(String(chunk, 0, count, Charsets.UTF_8))
                        if (output.length > 4096) output.delete(0, output.length - 4096)
                    }
                }

                val status = withTimeoutOrNull(20_000) {
                    var exitCode = exitCode(process)
                    while (exitCode == null) {
                        consumeOutput()
                        delay(50)
                        exitCode = exitCode(process)
                    }
                    while (process.inputStream.available() > 0) consumeOutput()
                    exitCode
                }
                when (status) {
                    null -> Result.TimedOut
                    0 -> if (output.lineSequence().any { it.trimEnd('\r') == READY }) Result.Granted else Result.Denied
                    65 -> Result.TunUnavailable
                    126, 127 -> Result.MissingHelper
                    else -> Result.Denied
                }
            } catch (_: IOException) {
                Result.Denied
            } finally {
                process.destroy()
                runCatching { process.inputStream.close() }
                runCatching { process.errorStream.close() }
            }
        }
    }

    private fun exitCode(process: Process): Int? = try {
        process.exitValue()
    } catch (_: IllegalThreadStateException) {
        null
    }
}
