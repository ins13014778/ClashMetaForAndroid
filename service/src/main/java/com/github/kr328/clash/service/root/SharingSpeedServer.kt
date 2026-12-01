package com.github.kr328.clash.service.root

import android.os.SystemClock
import com.github.kr328.clash.service.model.SharingMeasurement
import com.github.kr328.clash.service.model.SharingTest
import com.github.kr328.clash.service.model.SpeedMeasurement
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

internal class SharingSpeedServer(
    val addresses: Pair<InetAddress, InetAddress>,
    page: ByteArray,
    private val internet: Boolean,
) : AutoCloseable {
    private val token = UUID.randomUUID().toString()
    private val clockDeadline = SystemClock.elapsedRealtime() + LIFETIME_MS
    private val pageBytes = page.toString(Charsets.UTF_8)
        .replace("__CMFA_ALLOW_INTERNET__", internet.toString()).toByteArray()
    private val block = ByteArray(64 * 1024).also(SecureRandom()::nextBytes)
    private val listener = ServerSocket().apply {
        try {
            bind(InetSocketAddress(addresses.first, 0), 8)
        } catch (e: IOException) {
            close()
            throw e
        }
    }
    private val authority = "${addresses.first.hostAddress}:${listener.localPort}"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sockets = mutableSetOf<Socket>()
    private val closed = AtomicBoolean()
    private val budget = AtomicLong(256L * 1024 * 1024)
    private val requests = AtomicInteger(128)
    @Volatile private var result: SharingMeasurement? = null

    init {
        scope.launch {
            try {
                while (!closed.get()) {
                    val client = listener.accept()
                    val accepted = synchronized(sockets) {
                        !closed.get() && client.inetAddress == addresses.second && sockets.size < 5 &&
                            requests.getAndDecrement() > 0 && sockets.add(client)
                    }
                    if (accepted) {
                        launch {
                            try {
                                serve(client)
                            } catch (_: IOException) {
                                // A cancelled fetch or expired session closes its socket.
                            } finally {
                                closeSocket(client)
                                synchronized(sockets) { sockets.remove(client) }
                            }
                        }
                    } else {
                        closeSocket(client)
                    }
                }
            } catch (_: IOException) {
                close()
            }
        }
        scope.launch {
            delay(LIFETIME_MS)
            close()
        }
    }

    fun status(): SharingTest {
        val remaining = if (closed.get()) 0 else (clockDeadline - SystemClock.elapsedRealtime()).coerceAtLeast(0)
        return SharingTest("http://$authority/$token/", addresses.second.hostAddress.orEmpty(),
            (remaining + 999) / 1_000, internet, result)
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { listener.close() }
        synchronized(sockets) {
            sockets.forEach(::closeSocket)
            sockets.clear()
        }
        scope.cancel()
    }

    private fun closeSocket(socket: Socket) {
        runCatching { socket.close() }
    }

    private fun serve(client: Socket) {
        client.soTimeout = 8_000
        client.tcpNoDelay = true
        val input = BufferedInputStream(client.getInputStream(), block.size)
        val output = BufferedOutputStream(client.getOutputStream(), block.size)
        val request = input.readLine(512).split(' ')
        if (request.size != 3 || request[2] !in setOf("HTTP/1.0", "HTTP/1.1")) return
        val headers = mutableMapOf<String, String>()
        var headerBytes = 0
        while (true) {
            val line = input.readLine(2_048)
            if (line.isEmpty()) break
            headerBytes += line.length
            if (headerBytes > 8_192) return
            val key = line.substringBefore(':').lowercase()
            val value = line.substringAfter(':', "").trim()
            if (headers.put(key, value) != null && key in framingHeaders) return
        }
        if (headers["host"] != authority || "transfer-encoding" in headers) return
        val path = request[1].substringBefore('?')
        if (!path.startsWith("/$token/")) return
        val command = path.removePrefix("/$token/")
        val requested = request[1].substringAfter("?bytes=", "").substringBefore('&').toIntOrNull() ?: 0
        val length = headers["content-length"]?.toIntOrNull() ?: 0
        when {
            request[0] == "GET" && command.isEmpty() -> {
                output.headers(pageBytes.size, "text/html; charset=utf-8")
                output.write(pageBytes)
            }
            request[0] == "GET" && command == "ping" -> output.headers(0)
            request[0] == "GET" && command == "down" && reserve(requested) -> {
                output.headers(requested)
                var remaining = requested
                while (remaining > 0) {
                    val count = minOf(remaining, block.size)
                    output.write(block, 0, count)
                    remaining -= count
                }
            }
            request[0] == "POST" && command == "up" && reserve(length) -> {
                input.readBody(length, ByteArray(minOf(length, block.size)))
                output.headers(0)
            }
            request[0] == "POST" && command == "report" && length in 1..2_048 -> {
                val payload = ByteArray(length)
                input.readBody(length, payload)
                val measurement = runCatching {
                    Json.decodeFromString<SharingMeasurement>(payload.toString(Charsets.UTF_8))
                }.getOrNull()
                if (measurement == null || !measurement.lan.valid() ||
                    measurement.internet?.let { !internet || !it.valid() } == true) return
                result = measurement
                output.headers(0)
            }
            else -> {
                output.write("HTTP/1.1 400 Bad Request\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
            }
        }
        output.flush()
    }

    private fun reserve(bytes: Int): Boolean {
        if (bytes !in 1..MAX_REQUEST_BYTES) return false
        while (true) {
            val before = budget.get()
            if (before < bytes) return false
            if (budget.compareAndSet(before, before - bytes)) return true
        }
    }

    private fun SpeedMeasurement.valid(): Boolean =
        latencyMs in 0.0..30_000.0 && downloadMbps in 0.0..100_000.0 && uploadMbps in 0.0..100_000.0 &&
            (egressIp == null || egressIp.length <= 45 && SharingPeers.numericAddress(egressIp) != null)

    private fun BufferedInputStream.readLine(limit: Int): String {
        val value = StringBuilder()
        while (value.length < limit) {
            when (val byte = read()) {
                -1 -> throw IOException("Unexpected end of headers")
                '\n'.code -> return value.toString().trimEnd('\r')
                else -> value.append(byte.toChar())
            }
        }
        throw IOException("Header too long")
    }

    private fun BufferedInputStream.readBody(length: Int, buffer: ByteArray) {
        var remaining = length
        while (remaining > 0) {
            val count = read(buffer, 0, minOf(remaining, buffer.size))
            if (count < 0) throw IOException("Unexpected end of body")
            remaining -= count
        }
    }

    private fun BufferedOutputStream.headers(length: Int, type: String = "application/octet-stream") {
        val response = "HTTP/1.1 200 OK\r\nContent-Length: $length\r\nContent-Type: $type\r\n" +
            "Cache-Control: no-store\r\nConnection: close\r\nX-Content-Type-Options: nosniff\r\n" +
            "Referrer-Policy: no-referrer\r\nContent-Security-Policy: default-src 'none'; " +
            "script-src 'unsafe-inline'; style-src 'unsafe-inline'; connect-src 'self' https://speed.cloudflare.com\r\n\r\n"
        write(response.toByteArray(Charsets.US_ASCII))
    }

    companion object {
        private const val LIFETIME_MS = 180_000L
        private const val MAX_REQUEST_BYTES = 24 * 1024 * 1024
        private val framingHeaders = setOf("host", "content-length", "transfer-encoding")
    }
}
