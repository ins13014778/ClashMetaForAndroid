package com.github.kr328.clash.service.root

import android.content.Context
import android.net.LocalServerSocket
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import androidx.annotation.StringRes
import com.github.kr328.clash.common.log.Log
import com.github.kr328.clash.core.Clash
import com.github.kr328.clash.service.R
import com.github.kr328.clash.service.store.ServiceStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.util.UUID

internal class RootTunSession private constructor(
    private val context: Context,
    private val shell: java.lang.Process,
    private val errorLog: File,
    private val hotspotPrefixes: File?,
    private val sharingFiles: SharingFiles?,
) {
    private enum class Stage(@StringRes val title: Int) {
        ROOT_AUTH(R.string.root_stage_auth),
        OPEN_TUN(R.string.root_stage_create_tun),
        CONFIGURE_TUN(R.string.root_stage_configure_tun),
        MIHOMO(R.string.root_stage_mihomo),
        IPV4_ROUTING(R.string.root_stage_ipv4),
        IPV6_ROUTING(R.string.root_stage_ipv6),
        TETHERING(R.string.root_stage_tethering),
        RUNNING(R.string.root_stage_running),
    }

    private var stage = Stage.ROOT_AUTH
    private val outputLine = StringBuilder()
    private val signals = mutableSetOf<String>()

    private data class SharingFiles(val events: File, val peers: File)

    suspend fun awaitStopped(): String {
        val files = sharingFiles
        if (files == null) {
            waitForExit()
            return failure().message.orEmpty()
        }
        val watcher = TetheringWatcher(context)
        try {
            return awaitSharingStopped(files, watcher)
        } finally {
            watcher.close()
        }
    }

    private suspend fun awaitSharingStopped(files: SharingFiles, watcher: TetheringWatcher): String {
        val prefixes = hotspotPrefixes
        var lastModified = -1L
        var lastPeers = ""
        var lastPeerWrite = -1L
        val peerBuffer = CharArray(SharingRuntime.MAX_PEER_BYTES)
        var lastEvents: String? = null
        while (isRunning()) {
            if (prefixes != null) {
                val modified = prefixes.lastModified()
                if (modified != lastModified) {
                    val addresses = runCatching { prefixes.readText() }.getOrDefault("")
                    Clash.setHotspotNetworks(addresses)
                    lastModified = modified
                }
            }
            val peerWrite = files.peers.lastModified()
            if (peerWrite != lastPeerWrite) {
                val encoded = runCatching {
                    files.peers.bufferedReader().use { reader ->
                        val length = reader.read(peerBuffer)
                        if (length in 1 until peerBuffer.size) String(peerBuffer, 0, length) else ""
                    }
                }.getOrDefault("")
                if (encoded == lastPeers) {
                    lastPeerWrite = peerWrite
                } else {
                    SharingPeers.parse(encoded)?.let {
                        SharingRuntime.update(it, files.events.isFile)
                        lastPeers = encoded
                        lastPeerWrite = peerWrite
                    }
                }
            }
            val events = withTimeoutOrNull(750) { watcher.events.receive() }
            if (events != null && lastEvents != events) {
                val pending = File(files.events.parentFile, "tether-events.pending")
                val written = runCatching {
                    pending.writeText(events)
                    Os.rename(pending.absolutePath, files.events.absolutePath)
                }.isSuccess
                if (written) lastEvents = events else files.events.delete()
                lastPeers = ""
                lastPeerWrite = -1L
                runCatching {
                    shell.outputStream.write("TOPOLOGY\n".toByteArray(Charsets.US_ASCII))
                    shell.outputStream.flush()
                }
            }
        }
        return failure().message.orEmpty()
    }

    suspend fun close() {
        withContext(NonCancellable) {
            try {
                // Closing stdin also asks the root shell to roll back if the app is killed.
                runCatching { shell.outputStream.close() }
                if (withTimeoutOrNull(4000) { waitForExit(); true } == null) {
                    shell.destroy()
                    Log.w("Root routing cleanup timed out")
                }
            } finally {
                if (sharingFiles != null) SharingRuntime.close()
                Clash.stopRootTun()
                Clash.clearHotspotLog()
                runCatching { shell.inputStream.close() }
                runCatching { shell.errorStream.close() }
            }
        }
    }

    private suspend fun waitForExit() {
        while (isRunning()) delay(250)
    }

    private fun isRunning(): Boolean = try {
        shell.exitValue()
        false
    } catch (_: IllegalThreadStateException) {
        true
    }

    private fun failure(cause: Exception? = null): IOException {
        val log = runCatching {
            errorLog.bufferedReader().use { reader ->
                val buffer = CharArray(2048)
                val length = reader.read(buffer).coerceAtLeast(0)
                String(buffer, 0, length).trim()
            }
        }.getOrNull()
        val stderr = runCatching {
            val stream = shell.errorStream
            val buffer = ByteArray(stream.available().coerceAtMost(1024))
            if (buffer.isEmpty()) "" else String(buffer, 0, stream.read(buffer).coerceAtLeast(0)).trim()
        }.getOrNull()
        val advice = if (stage == Stage.ROOT_AUTH) context.getString(R.string.root_permission_required) else null
        val details = listOfNotNull(cause?.message, log, stderr, advice)
            .filter { it.isNotBlank() }.distinct().joinToString("\n").take(900)
        val title = context.getString(R.string.root_stage_failure, context.getString(stage.title))
        val message = if (details.isEmpty()) title else "$title\n\n$details"
        Log.w(message)
        return IOException(message, cause)
    }

    private fun consumeOutput() {
        val output = shell.inputStream
        while (output.available() > 0) {
            val char = output.read()
            if (char == -1) break
            if (char == '\n'.code) {
                val line = outputLine.toString().trimEnd('\r')
                outputLine.clear()
                if (line == "TUN" || line == "READY") signals.add(line)
                if (line.startsWith("STAGE ")) {
                    Stage.entries.firstOrNull { it.name == line.substringAfter(' ') }?.let { stage = it }
                }
            } else if (outputLine.length < 200) {
                outputLine.append(char.toChar())
            }
        }
    }

    private suspend fun expect(line: String) {
        val deadline = SystemClock.elapsedRealtime() + 12_000
        while (SystemClock.elapsedRealtime() < deadline) {
            consumeOutput()
            if (signals.remove(line)) return
            if (!isRunning()) throw IOException()
            delay(30)
        }
        throw IOException("Timed out waiting for $line")
    }

    companion object {
        private const val IPV4 = "172.28.227.1/30"
        private const val IPV6 = "fd31:141e:5bb4::1/126"
        private const val DNS4 = "172.28.227.2"
        private const val DNS6 = "fd31:141e:5bb4::2"

        suspend fun open(
            context: Context,
            captureDevice: Boolean,
            shareTethering: Boolean,
            ipv6: Boolean,
        ): RootTunSession {
            val helper = RootAccess.helper(context)
            if (!helper.canExecute()) throw IOException(context.getString(R.string.root_helper_unavailable))

            val dir = File(context.cacheDir, "root-tun").apply { mkdirs() }
            val script = File(dir, "routing.sh")
            context.assets.open("cmfa-root-routing.sh").use { source ->
                script.outputStream().use { source.copyTo(it) }
            }
            val log = File(dir, "routing.log").apply { writeText("") }
            val downstreams = File(dir, "downstreams").apply { writeText("") }
            val eventFile = File(dir, "downstreams.events").apply { delete() }
            val peerFile = File(dir, "downstreams.peers").apply { delete() }
            val sharingFiles = if (shareTethering) {
                SharingFiles(eventFile, peerFile.apply { writeText("") })
            } else null
            val prefixesFile = File(dir, "downstreams.prefixes")
            val hotspotPrefixes = if (shareTethering && ServiceStore(context).rootHotspotLog) {
                prefixesFile.apply { writeText("") }
            } else {
                prefixesFile.delete()
                null
            }
            Clash.clearHotspotLog()
            val uid = Process.myUid()
            val socketName = "cmfa-tun-${UUID.randomUUID()}"
            return LocalServerSocket(socketName).use { server ->
                val args = listOf(
                    script.absolutePath, helper.absolutePath, "cmf$uid", socketName, uid.toString(),
                    if (captureDevice) "1" else "0", if (shareTethering) "1" else "0",
                    if (ipv6) "1" else "0", IPV4, IPV6, DNS4, DNS6, downstreams.absolutePath,
                )
                val command = "exec /system/bin/sh ${args.joinToString(" ", transform = RootAccess::quote)} 2>${RootAccess.quote(log.absolutePath)}"
                val shell = try {
                    ProcessBuilder("su", "-c", command).start()
                } catch (e: IOException) {
                    throw IOException(context.getString(R.string.root_permission_required), e)
                }
                val session = RootTunSession(context, shell, log, hotspotPrefixes, sharingFiles)
                try {
                    session.receiveTun(server).use { tun ->
                        session.expect("TUN")
                        session.stage = Stage.MIHOMO
                        val gateway = if (ipv6) "$IPV4,$IPV6" else IPV4
                        Clash.startRootTun(tun.detachFd(), gateway)?.let { throw IOException(it) }
                    }
                    shell.outputStream.write("START\n".toByteArray(Charsets.US_ASCII))
                    shell.outputStream.flush()
                    session.expect("READY")
                    if (sharingFiles != null) SharingRuntime.start(context)
                    session
                } catch (e: CancellationException) {
                    session.close()
                    throw e
                } catch (e: Exception) {
                    val diagnosticFailure = session.failure(e)
                    session.close()
                    throw diagnosticFailure
                }
            }
        }
    }

    private suspend fun receiveTun(server: LocalServerSocket): ParcelFileDescriptor {
        val pollFd = StructPollfd().apply {
            fd = server.fileDescriptor
            events = OsConstants.POLLIN.toShort()
        }
        val descriptors = arrayOf(pollFd)
        val deadline = SystemClock.elapsedRealtime() + 30_000
        while (Os.poll(descriptors, 125) == 0) {
            consumeOutput()
            if (!isRunning() || SystemClock.elapsedRealtime() >= deadline) throw IOException()
            delay(10)
        }
        consumeOutput()
        return server.accept().use { peer ->
            peer.soTimeout = 2_000
            if (peer.peerCredentials.uid != 0 || peer.inputStream.read() != 'T'.code) {
                throw IOException(context.getString(R.string.root_fd_unavailable))
            }
            val handles = peer.ancillaryFileDescriptors.orEmpty()
            try {
                val fd = handles.singleOrNull() ?: throw IOException(context.getString(R.string.root_fd_unavailable))
                ParcelFileDescriptor.dup(fd)
            } finally {
                handles.forEach { runCatching { Os.close(it) } }
            }
        }
    }
}
