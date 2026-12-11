package com.music.spotui.connect

import org.json.JSONObject
import java.net.InetAddress

/**
 * The name a speaker is known by in the Spotify app ("Living Room"), for the network devices whose
 * ZeroConf `getInfo` has no `remoteName` and whose mDNS service is only called "SpotifyConnect",
 * "SpotifyConnect #2" and so on. Asked of the device itself, on the ports its family answers on:
 *  - Sonos: the room name in `/xml/device_description.xml` on port 1400;
 *  - Google Cast speakers and displays: `/setup/eureka_info` on port 8008.
 * Nothing leaves the local network. Null when the device does not say.
 */
object DeviceNames {
    private const val TIMEOUT_MS = 3_000

    suspend fun lookup(host: InetAddress, sonosFirst: Boolean): String? {
        val order = if (sonosFirst) listOf(::sonos, ::cast) else listOf(::cast, ::sonos)
        for (ask in order) ask(host)?.let { return it }
        return null
    }

    private fun get(host: InetAddress, port: Int, path: String): String? {
        val request = "GET $path HTTP/1.1\r\nHost: ${host.hostAddress}:$port\r\nAccept: */*\r\nConnection: close\r\n\r\n"
        return LanDiscovery.call(host, port, request.toByteArray(Charsets.UTF_8), TIMEOUT_MS)
            ?.takeIf { it.first == 200 }?.second
    }

    private fun sonos(host: InetAddress): String? {
        val xml = get(host, SonosLocal.PORT, "/xml/device_description.xml") ?: return null
        return parseRoomName(xml)
    }

    private fun cast(host: InetAddress): String? {
        val json = get(host, 8008, "/setup/eureka_info?params=name") ?: return null
        return parseEurekaName(json)
    }

    /** The `<roomName>` of a Sonos description (its `friendlyName` is an address and a model, not a name). */
    fun parseRoomName(xml: String): String? =
        Regex("<roomName>([^<]*)</roomName>").find(xml)?.groupValues?.get(1)?.let(::unescape)?.trim()?.takeIf { it.isNotEmpty() }

    fun parseEurekaName(json: String): String? =
        runCatching { JSONObject(json).optString("name") }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }

    private fun unescape(s: String): String =
        s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")
}
