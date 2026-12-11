package com.novel.book.app.engine.extensions

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.ByteString
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Base64

class NovelBookWebSocketSessionTest {
    private lateinit var server: MockWebServer
    private val client = OkHttpClient()

    @Before fun setUp() { server = MockWebServer().also { it.start() } }
    @After fun tearDown() { server.shutdown() }

    private fun request() = Request.Builder().url(server.url("/ws")).build()

    @Test fun echoesTextAndBinaryFramesSynchronously() {
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) { webSocket.send("echo:$text") }
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) { webSocket.send(bytes) }
        }))
        val ws = NovelBookWebSocketSession(client, request())
        assertEquals(NovelBookWebSocketSession.CONNECTING, ws.readyState)
        ws.connect()
        assertEquals(NovelBookWebSocketSession.OPEN, ws.readyState)

        assertTrue(ws.sendText("hi"))
        val text = ws.receive(5_000)
        assertEquals("text", text.type)
        assertEquals("echo:hi", text.data)

        val payload = Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3))
        assertTrue(ws.sendBuffer(payload))
        val bin = ws.receive(5_000)
        assertEquals("binary", bin.type)
        assertEquals(payload, bin.data)
        ws.close()
        assertEquals(NovelBookWebSocketSession.CLOSED, ws.readyState)
    }

    @Test fun idleSocketReturnsTimeoutFrameNotNull() {
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {}))
        val ws = NovelBookWebSocketSession(client, request())
        ws.connect()
        assertEquals("timeout", ws.receive(200).type)
        ws.close()
    }

    @Test fun serverCloseYieldsCloseFrameAndClosedState() {
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) { webSocket.close(1000, "bye") }
        }))
        val ws = NovelBookWebSocketSession(client, request())
        ws.connect()
        assertTrue(ws.sendText("close"))
        val f = ws.receive(5_000)
        assertEquals("close", f.type)
        assertEquals(NovelBookWebSocketSession.CLOSED, ws.readyState)
        assertEquals("close", ws.receive(50).type)
    }

    @Test fun failedHandshakeThrowsAndSendIsRejected() {
        server.enqueue(MockResponse().setResponseCode(403))
        val ws = NovelBookWebSocketSession(client, request())
        val err = runCatching { ws.connect() }.exceptionOrNull()
        assertTrue(err != null)
        assertFalse(runCatching { ws.sendText("x") }.isSuccess)
    }
}
