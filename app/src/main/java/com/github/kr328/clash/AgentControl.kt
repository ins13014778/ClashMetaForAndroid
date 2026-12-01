package com.github.kr328.clash

import android.content.Context
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.BufferedInputStream
import java.io.EOFException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import kotlin.concurrent.thread

internal object AgentControl {
    const val PORT = 18790
    private const val MAX_BODY = 65_536
    private const val MAX_HEADERS = 8192
    private val host = Regex("""127\.0\.0\.1(?::[0-9]{1,5})?""")
    private val localAddress = InetAddress.getByName("127.0.0.1")
    private var server: ServerSocket? = null
    private var client: Socket? = null
    var token: String? = null
        private set

    @Synchronized
    fun start(context: Context) {
        if (server != null) return
        val app = context.applicationContext
        val socket = ServerSocket(PORT, 4, localAddress)
        val secret = android.util.Base64.encodeToString(
            ByteArray(32).also(SecureRandom()::nextBytes),
            android.util.Base64.NO_WRAP or android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING,
        )
        server = socket
        token = secret
        thread(isDaemon = true, name = "cmfa-agent-loopback") {
            val commands = AgentCommands(app)
            try {
                while (!socket.isClosed) {
                    val next = socket.accept()
                    synchronized(this) {
                        if (server !== socket) {
                            next.close()
                            return@thread
                        }
                        client = next
                    }
                    next.use {
                        it.soTimeout = 3000
                        runCatching { handle(it, secret, commands) }
                    }
                }
            } catch (_: java.io.IOException) {
            } finally {
                synchronized(this) { if (server === socket) stop() }
            }
        }
    }

    @Synchronized
    fun stop() {
        val listening = server
        server = null
        token = null
        runCatching { listening?.close() }
        runCatching { client?.close() }
        client = null
    }

    private fun handle(socket: Socket, secret: String, commands: AgentCommands) {
        val input = BufferedInputStream(socket.getInputStream())
        var headerBytes = 0
        val deadline = android.os.SystemClock.elapsedRealtime() + 4000
        fun readByte(): Int {
            if (android.os.SystemClock.elapsedRealtime() >= deadline) throw EOFException()
            return input.read().also { if (it < 0) throw EOFException() }
        }
        fun line(): String {
            val buffer = StringBuilder()
            while (true) {
                val value = readByte()
                require(++headerBytes <= MAX_HEADERS)
                if (value == 13) {
                    require(readByte() == 10)
                    return buffer.toString()
                }
                require(value in 32..126 || value == 9)
                buffer.append(value.toChar())
            }
        }

        val request = line()
        val headers = mutableMapOf<String, String>()
        while (true) {
            val header = line()
            if (header.isEmpty()) break
            val index = header.indexOf(':')
            require(index > 0)
            val key = header.substring(0, index).lowercase()
            require(headers.put(key, header.substring(index + 1).trim()) == null)
        }

        val authenticated = MessageDigest.isEqual(
            headers["authorization"].orEmpty().toByteArray(),
            "Bearer $secret".toByteArray(),
        )
        if (!authenticated || !host.matches(headers["host"].orEmpty()) || "origin" in headers) {
            return respond(socket, "403 Forbidden", """{"error":"Access denied"}""")
        }
        if (request != "POST /control HTTP/1.1") {
            return respond(socket, "404 Not Found", """{"error":"Use POST /control"}""")
        }
        val size = headers["content-length"]?.toIntOrNull()
        if (size == null || size !in 1..MAX_BODY || "transfer-encoding" in headers ||
            headers["content-type"]?.substringBefore(';') != "application/json"
        ) return respond(socket, "400 Bad Request", """{"error":"Invalid request body"}""")

        val body = ByteArray(size) { readByte().toByte() }
        val response = try {
            val data = Json.parseToJsonElement(body.decodeToString(throwOnInvalidSequence = true)).jsonObject
            require(data.keys.all { it == "operation" || it == "args" }) { "Unexpected request fields" }
            val operation = data.getValue("operation").jsonPrimitive.content
            val args = data["args"]?.jsonObject ?: kotlinx.serialization.json.JsonObject(emptyMap())
            runBlocking { withTimeout(58_000) { commands.run(operation, args).toString() } }
        } catch (e: Exception) {
            val message = when (e) {
                is IllegalArgumentException, is IllegalStateException,
                is com.github.kr328.clash.service.root.RootAccessException -> e.message
                else -> null
            }
            return respond(socket, "422 Unprocessable Entity",
                org.json.JSONObject().put("error", message?.take(512) ?: "Operation failed or timed out").toString())
        }
        respond(socket, "200 OK", response)
    }

    private fun respond(socket: Socket, status: String, body: String) {
        val payload = body.toByteArray()
        socket.getOutputStream().apply {
            write(("HTTP/1.1 $status\r\nContent-Type: application/json\r\nCache-Control: no-store\r\n" +
                "Connection: close\r\nContent-Length: ${payload.size}\r\n\r\n").toByteArray())
            write(payload)
            flush()
        }
    }
}
