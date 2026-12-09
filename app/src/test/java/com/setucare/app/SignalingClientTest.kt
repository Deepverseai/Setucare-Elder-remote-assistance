package com.setucare.app

import com.setucare.app.signaling.SignalingClient
import com.setucare.app.signaling.SignalingMessage
import com.setucare.app.signaling.SignalingState
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SignalingClientTest {

    private lateinit var server: LocalTestWebSocketServer
    private lateinit var httpClient: OkHttpClient

    @Before
    fun setUp() {
        server = LocalTestWebSocketServer()
        server.start()
        httpClient = OkHttpClient()
    }

    @After
    fun tearDown() {
        server.stop()
        httpClient.dispatcher.executorService.shutdown()
        httpClient.connectionPool.evictAll()
    }

    @Test
    fun `createRoom sends clientId and disconnect sends LEAVE_ROOM`() = runBlocking {
        val client = SignalingClient(
            signalingUrl = server.wsUrl,
            clientFactory = { httpClient },
            reconnectDelaysMs = listOf(50L, 50L)
        )

        client.connect()
        client.createRoom()

        val createMsg = JSONObject(server.awaitMessage())
        assertEquals("CREATE_ROOM", createMsg.getString("type"))
        val clientId = createMsg.getString("clientId")
        assertTrue(clientId.isNotBlank())

        server.sendText("""{"type":"ROOM_CREATED","roomCode":"123456"}""")
        withTimeout(3000) {
            client.state.first { it == SignalingState.WaitingForPeer("123456") }
        }

        client.disconnect()
        val leaveMsg = JSONObject(server.awaitMessage())
        assertEquals("LEAVE_ROOM", leaveMsg.getString("type"))
    }

    @Test
    fun `unexpected socket drop triggers backoff reconnect and sends REJOIN_ROOM`() = runBlocking {
        val client = SignalingClient(
            signalingUrl = server.wsUrl,
            clientFactory = { httpClient },
            reconnectDelaysMs = listOf(150L, 150L)
        )

        client.connect()
        client.createRoom()

        val createMsg = JSONObject(server.awaitMessage())
        val clientId = createMsg.getString("clientId")
        server.sendText("""{"type":"ROOM_CREATED","roomCode":"654321"}""")
        withTimeout(3000) {
            client.state.first { it == SignalingState.WaitingForPeer("654321") }
        }

        val reconnectingDeferred = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(3000) {
                client.state.first { it is SignalingState.Reconnecting }
            }
        }
        server.dropCurrentConnection()
        val reconnectingState = reconnectingDeferred.await() as SignalingState.Reconnecting
        assertEquals("654321", reconnectingState.roomCode)
        assertEquals(1, reconnectingState.attempt)

        val rejoinMsg = JSONObject(server.awaitMessage())
        assertEquals("REJOIN_ROOM", rejoinMsg.getString("type"))
        assertEquals("654321", rejoinMsg.getString("roomCode"))
        assertEquals("helper", rejoinMsg.getString("role"))
        assertEquals(clientId, rejoinMsg.getString("clientId"))

        val rejoinedDeferred = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(3000) {
                client.messages.first { it is SignalingMessage.RoomRejoined }
            }
        }
        server.sendText("""{"type":"ROOM_REJOINED","roomCode":"654321","peerConnected":true}""")
        val rejoinedEvent = rejoinedDeferred.await() as SignalingMessage.RoomRejoined
        assertEquals("654321", rejoinedEvent.roomCode)
        assertTrue(rejoinedEvent.peerConnected)

        withTimeout(3000) {
            client.state.first { it == SignalingState.Connected("654321") }
        }
        client.disconnect()
    }

    @Test
    fun `terminal server ERROR does not retry reconnect`() = runBlocking {
        val client = SignalingClient(
            signalingUrl = server.wsUrl,
            clientFactory = { httpClient },
            reconnectDelaysMs = listOf(30L, 30L)
        )

        client.connect()
        client.joinRoom("999999")
        server.awaitMessage()

        server.sendText("""{"type":"ERROR","message":"Room not found."}""")
        withTimeout(3000) {
            client.state.first { it == SignalingState.Error("Room not found.") }
        }
        server.dropCurrentConnection()
        Thread.sleep(180L)
        assertEquals(1, server.connectionCount)
        assertEquals(SignalingState.Error("Room not found."), client.state.value)
        client.disconnect()
    }

    @Test
    fun `sendIceRestartRequest and incoming ICE_RESTART_REQUEST round-trip cleanly`() = runBlocking {
        val client = SignalingClient(
            signalingUrl = server.wsUrl,
            clientFactory = { httpClient },
            reconnectDelaysMs = listOf(40L)
        )

        client.connect()
        client.joinRoom("112233")
        server.awaitMessage()
        server.sendText("""{"type":"ROOM_JOINED","roomCode":"112233"}""")
        withTimeout(3000) {
            client.state.first { it == SignalingState.Connected("112233") }
        }

        client.sendIceRestartRequest()
        val sent = JSONObject(server.awaitMessage())
        assertEquals("ICE_RESTART_REQUEST", sent.getString("type"))

        val incomingDeferred = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(3000) {
                client.messages.first { it == SignalingMessage.IceRestartRequested }
            }
        }
        server.sendText("""{"type":"ICE_RESTART_REQUEST"}""")
        assertEquals(SignalingMessage.IceRestartRequested, incomingDeferred.await())
        client.disconnect()
    }
}

/**
 * Lightweight RFC 6455 WebSocket server for local signaling tests.
 */
private class LocalTestWebSocketServer {
    private val serverSocket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
    private val running = AtomicBoolean(false)
    private val connections = AtomicInteger(0)
    private val incoming = LinkedBlockingQueue<String>()
    private val lock = Any()

    @Volatile
    private var activeSocket: Socket? = null

    @Volatile
    private var activeOutput: OutputStream? = null

    @Volatile
    private var acceptThread: Thread? = null

    val wsUrl: String
        get() = "ws://127.0.0.1:${serverSocket.localPort}"

    val connectionCount: Int
        get() = connections.get()

    fun start() {
        running.set(true)
        acceptThread = Thread {
            while (running.get()) {
                val socket = try {
                    serverSocket.accept()
                } catch (_: Exception) {
                    break
                }
                Thread { handleClient(socket) }.apply { isDaemon = true }.start()
            }
        }.apply {
            isDaemon = true
            start()
        }
    }

    fun awaitMessage(timeoutMs: Long = 3000L): String {
        return incoming.poll(timeoutMs, TimeUnit.MILLISECONDS)
            ?: error("Timed out waiting for WebSocket client message")
    }

    fun sendText(text: String) {
        val bytes = text.toByteArray(StandardCharsets.UTF_8)
        val frame = ByteArrayOutputStream()
        frame.write(0x81)
        when {
            bytes.size <= 125 -> frame.write(bytes.size)
            bytes.size <= 65535 -> {
                frame.write(126)
                frame.write((bytes.size ushr 8) and 0xFF)
                frame.write(bytes.size and 0xFF)
            }
            else -> error("Test payload too large")
        }
        frame.write(bytes)
        synchronized(lock) {
            val out = activeOutput ?: error("No active WebSocket connection")
            out.write(frame.toByteArray())
            out.flush()
        }
    }

    fun dropCurrentConnection() {
        synchronized(lock) {
            try {
                activeSocket?.close()
            } catch (_: Exception) {
            }
            activeSocket = null
            activeOutput = null
        }
    }

    fun stop() {
        running.set(false)
        dropCurrentConnection()
        try {
            serverSocket.close()
        } catch (_: Exception) {
        }
    }

    private fun handleClient(socket: Socket) {
        try {
            val input = BufferedInputStream(socket.getInputStream())
            val output = socket.getOutputStream()
            val key = readHandshakeKey(input) ?: return
            val accept = computeAcceptKey(key)
            val response = buildString {
                append("HTTP/1.1 101 Switching Protocols\r\n")
                append("Upgrade: websocket\r\n")
                append("Connection: Upgrade\r\n")
                append("Sec-WebSocket-Accept: $accept\r\n\r\n")
            }
            output.write(response.toByteArray(StandardCharsets.US_ASCII))
            output.flush()

            connections.incrementAndGet()
            synchronized(lock) {
                activeSocket = socket
                activeOutput = output
            }

            while (running.get() && !socket.isClosed) {
                val frame = readFrame(input) ?: break
                when (frame.opcode) {
                    0x1 -> incoming.offer(String(frame.payload, StandardCharsets.UTF_8))
                    0x8 -> {
                        synchronized(lock) {
                            output.write(byteArrayOf(0x88.toByte(), 0x00))
                            output.flush()
                        }
                        break
                    }
                    0x9 -> {
                        synchronized(lock) {
                            output.write(byteArrayOf(0x8A.toByte(), frame.payload.size.toByte()))
                            output.write(frame.payload)
                            output.flush()
                        }
                    }
                }
            }
        } catch (_: Exception) {
        } finally {
            try {
                socket.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun readHandshakeKey(input: InputStream): String? {
        val headerBuf = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b == -1) return null
            headerBuf.write(b)
            val str = headerBuf.toString(StandardCharsets.US_ASCII.name())
            if (str.endsWith("\r\n\r\n")) {
                return str.lines()
                    .firstOrNull { it.startsWith("Sec-WebSocket-Key:", ignoreCase = true) }
                    ?.substringAfter(":")
                    ?.trim()
            }
        }
    }

    private fun computeAcceptKey(key: String): String {
        val sha1 = MessageDigest.getInstance("SHA-1")
        val digest = sha1.digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray(StandardCharsets.UTF_8))
        return Base64.getEncoder().encodeToString(digest)
    }

    private class WsFrame(val opcode: Int, val payload: ByteArray)

    private fun readFrame(input: InputStream): WsFrame? {
        val b0 = input.read()
        if (b0 == -1) return null
        val b1 = input.read()
        if (b1 == -1) return null
        val opcode = b0 and 0x0F
        val masked = (b1 and 0x80) != 0
        var length = (b1 and 0x7F).toLong()
        if (length == 126L) {
            length = (((input.read() and 0xFF) shl 8) or (input.read() and 0xFF)).toLong()
        } else if (length == 127L) {
            var v = 0L
            repeat(8) { v = (v shl 8) or (input.read() and 0xFF).toLong() }
            length = v
        }
        val mask = if (masked) readExact(input, 4) else null
        val payload = readExact(input, length.toInt())
        if (mask != null) {
            for (i in payload.indices) {
                payload[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
            }
        }
        return WsFrame(opcode, payload)
    }

    private fun readExact(input: InputStream, count: Int): ByteArray {
        val buf = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val read = input.read(buf, offset, count - offset)
            if (read == -1) throw EOFException()
            offset += read
        }
        return buf
    }
}
