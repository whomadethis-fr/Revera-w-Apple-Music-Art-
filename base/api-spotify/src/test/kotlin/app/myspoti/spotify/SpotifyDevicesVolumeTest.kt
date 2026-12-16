/* SPDX-License-Identifier: GPL-3.0-only */
package app.myspoti.spotify

import app.myspoti.spotify.bridge.Bridge
import app.myspoti.spotify.bridge.BridgeHost
import app.myspoti.spotify.gql.SpotifyHttp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.CopyOnWriteArrayList

class SpotifyDevicesVolumeTest {

    private class FakeDeviceAndTokenHost : BridgeHost {
        override val messages = MutableSharedFlow<String>(extraBufferCapacity = 64)
        @Volatile var getDevicesCalls = 0
        @Volatile var devicesJson =
            """[{"id":"speaker-1","name":"Living Room","type":"SPEAKER","isActive":true,"volume":0.25,"isLocal":false},{"id":"phone-1","name":"Phone","type":"SMARTPHONE","isActive":false,"volume":1.0,"isLocal":true}]"""

        override suspend fun evaluate(script: String) {
            val m = Regex("""Myspoti\.call\((\d+), "([^"]+)", (.*)\)\.catch""", RegexOption.DOT_MATCHES_ALL)
                .find(script) ?: return
            val id = m.groupValues[1]
            val method = m.groupValues[2]
            val args = m.groupValues[3]
            val value = when {
                method == "token.get" ->
                    """{"accessToken":"web","expiresAtMs":${System.currentTimeMillis() + 3_600_000},"clientId":"c1","appVersion":"1.0","isAnonymous":false}"""
                method == "service.call" && args.contains("getDevices") -> {
                    getDevicesCalls++
                    devicesJson
                }
                else -> "null"
            }
            messages.emit("""{"type":"result","id":$id,"ok":true,"value":$value}""")
        }
    }

    @Test
    fun `setVolume uses ownDeviceId without extra getDevices round-trips and updates local device state optimistically`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            withTimeout(5_000L) {
                val requests = CopyOnWriteArrayList<Pair<String, String>>()
                val okHttp = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
                    val r = chain.request()
                    val body = when (r.url.host) {
                        "clienttoken.spotify.com" ->
                            """{"granted_token":{"token":"ct-1","expires_after_seconds":1209600}}"""
                        else -> {
                            val buf = okio.Buffer()
                            r.body?.writeTo(buf)
                            requests += r.url.encodedPath to buf.readUtf8()
                            "{}"
                        }
                    }
                    Response.Builder()
                        .request(r)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(body.toResponseBody())
                        .build()
                }).build()

                val host = FakeDeviceAndTokenHost()
                val bridge = Bridge(host, scope)
                val http = SpotifyHttp(okHttp, bridge, deviceId = "dev-vol-1")
                val devices = SpotifyDevices(bridge, http)
                devices.ownDeviceId = { "soloist-own-id" }

                devices.refresh()
                assertEquals(1, host.getDevicesCalls)

                assertTrue(devices.setVolume("speaker-1", 0.60))
                assertTrue(devices.setVolume("speaker-1", 1.50))

                // Fast slider updates reuse ownDeviceId/cached IDs instead of polling ConnectDevicesAPI every tick.
                assertEquals(1, host.getDevicesCalls)
                assertEquals(2, requests.size)
                assertEquals("/connect-state/v1/connect/volume/from/soloist-own-id/to/speaker-1", requests[0].first)
                assertEquals("""{"volume":39321}""", requests[0].second)
                assertEquals("""{"volume":65535}""", requests[1].second)

                // Cached device list reflects optimistic clamped volume immediately.
                val updated = devices.devices.value.first { it.id == "speaker-1" }
                assertEquals(1.0, updated.volume!!, 0.0001)
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `setVolume falls back to lastKnownFromId when ownDeviceId becomes temporarily null`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            withTimeout(5_000L) {
                val paths = CopyOnWriteArrayList<String>()
                val okHttp = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
                    val r = chain.request()
                    val body = if (r.url.host == "clienttoken.spotify.com") {
                        """{"granted_token":{"token":"ct-1","expires_after_seconds":1209600}}"""
                    } else {
                        paths += r.url.encodedPath
                        "{}"
                    }
                    Response.Builder()
                        .request(r)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(body.toResponseBody())
                        .build()
                }).build()

                val host = FakeDeviceAndTokenHost()
                val bridge = Bridge(host, scope)
                val http = SpotifyHttp(okHttp, bridge, deviceId = "dev-vol-2")
                val devices = SpotifyDevices(bridge, http)

                var own: String? = "own-initial"
                devices.ownDeviceId = { own }
                assertTrue(devices.setVolume("speaker-1", 0.40))
                assertEquals(0, host.getDevicesCalls)

                own = null
                assertTrue(devices.setVolume("speaker-1", 0.50))
                assertEquals(0, host.getDevicesCalls)
                assertEquals(
                    listOf(
                        "/connect-state/v1/connect/volume/from/own-initial/to/speaker-1",
                        "/connect-state/v1/connect/volume/from/own-initial/to/speaker-1",
                    ),
                    paths,
                )
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `applyDevicesJson resolves displayName, brand+model, type fallback and normalizes 65535 volume`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val host = FakeDeviceAndTokenHost()
            val bridge = Bridge(host, scope)
            val devices = SpotifyDevices(bridge, null)

            val payload = kotlinx.serialization.json.Json.parseToJsonElement(
                """[
                    {"id":"d1","name":"","displayName":"Office MacBook Pro","type":"COMPUTER","isActive":true,"volume":32768},
                    {"id":"d2","name":"","brand":"Sonos","model":"Era 300","type":"SPEAKER","isActive":false,"volume":0.5},
                    {"id":"d3","type":"AVR","isActive":false,"volume":-1}
                ]""",
            ) as kotlinx.serialization.json.JsonArray

            devices.applyDevicesJson(payload)
            val list = devices.devices.value
            assertEquals(3, list.size)
            assertEquals("Office MacBook Pro", list[0].name)
            assertEquals(32768.0 / 65535.0, list[0].volume!!, 0.0001)
            assertEquals("Sonos Era 300", list[1].name)
            assertEquals(0.5, list[1].volume!!, 0.0001)
            assertEquals("AV Receiver", list[2].name)
            assertTrue(list[2].volume!! < 0.0)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `nameResolver preserves saved room name when subsequent push reports generic Echo Dot`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val host = FakeDeviceAndTokenHost()
            val bridge = Bridge(host, scope)
            val devices = SpotifyDevices(bridge, null)
            val savedNames = mutableMapOf<String, String>()
            devices.nameResolver = { id, rawName, _, active, _, brandModel ->
                val generic = rawName.equals("Echo Dot", ignoreCase = true) ||
                    (brandModel != null && rawName.equals(brandModel, ignoreCase = true))
                if (!generic) {
                    savedNames[id] = rawName
                }
                if (active && !generic) savedNames[id] = rawName
                savedNames[id] ?: rawName
            }

            val connectedPayload = kotlinx.serialization.json.Json.parseToJsonElement(
                """[{"id":"echo-1","name":"Kaden's Room","brand":"Amazon","model":"Echo Dot","type":"SPEAKER","isActive":true,"volume":0.6}]""",
            ) as kotlinx.serialization.json.JsonArray
            devices.applyDevicesJson(connectedPayload)
            assertEquals("Kaden's Room", devices.devices.value.single().name)

            val genericPollPayload = kotlinx.serialization.json.Json.parseToJsonElement(
                """[{"id":"echo-1","name":"Echo Dot","brand":"Amazon","model":"Echo Dot","type":"SPEAKER","isActive":false,"volume":0.6}]""",
            ) as kotlinx.serialization.json.JsonArray
            devices.applyDevicesJson(genericPollPayload)
            assertEquals("Kaden's Room", devices.devices.value.single().name)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `setVolume retries once with alternate from device on 404`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            withTimeout(5_000L) {
                val paths = CopyOnWriteArrayList<String>()
                val okHttp = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
                    val r = chain.request()
                    val code: Int
                    val body: String
                    if (r.url.host == "clienttoken.spotify.com") {
                        code = 200
                        body = """{"granted_token":{"token":"ct-1","expires_after_seconds":1209600}}"""
                    } else {
                        paths += r.url.encodedPath
                        if (r.url.encodedPath.contains("/from/stale-id/")) {
                            code = 404
                            body = """{"error":"not_found"}"""
                        } else {
                            code = 200
                            body = "{}"
                        }
                    }
                    Response.Builder()
                        .request(r)
                        .protocol(Protocol.HTTP_1_1)
                        .code(code)
                        .message(if (code == 200) "OK" else "Not Found")
                        .body(body.toResponseBody())
                        .build()
                }).build()

                val host = FakeDeviceAndTokenHost()
                val bridge = Bridge(host, scope)
                val http = SpotifyHttp(okHttp, bridge, deviceId = "dev-vol-retry")
                val devices = SpotifyDevices(bridge, http)
                devices.refresh()
                devices.ownDeviceId = { "stale-id" }

                assertTrue(devices.setVolume("speaker-1", 0.70))
                assertEquals(
                    listOf(
                        "/connect-state/v1/connect/volume/from/stale-id/to/speaker-1",
                        "/connect-state/v1/connect/volume/from/phone-1/to/speaker-1",
                    ),
                    paths,
                )
            }
        } finally {
            scope.cancel()
        }
    }
}
