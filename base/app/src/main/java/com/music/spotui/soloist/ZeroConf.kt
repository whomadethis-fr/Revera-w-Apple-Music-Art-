// Adapted from Square (https://github.com/Lelonio/Square), GPL-3.0.
// Myspoti / Revera (https://github.com/kota-zo/myspoti), GPL-3.0.
package com.music.spotui.soloist

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.util.Log

/**
 * Announces Soloist's local Spotify Connect ZeroConf HTTP endpoint via Android's NsdManager so the
 * Spotify app on the phone or LAN discovers "<Phone> (Revera)" (e.g. "Pixel 10 Pro (Revera)") and
 * pairs Soloist automatically.
 *
 * Holds a Wi-Fi MulticastLock while announcing so Android's Wi-Fi firmware does not drop mDNS
 * discovery packets, and keeps the DNS-SD instance label within the 63-byte RFC 6763 limit.
 */
internal object ZeroConf {
    private const val TAG = "SoloistZeroConf"
    private const val TYPE = "_spotify-connect._tcp"
    private const val MAX_LABEL_BYTES = 63
    private var listener: NsdManager.RegistrationListener? = null
    private var multicastLock: WifiManager.MulticastLock? = null

    private fun clampServiceName(name: String): String {
        val bytes = name.toByteArray(Charsets.UTF_8)
        if (bytes.size <= MAX_LABEL_BYTES) return name
        val out = StringBuilder()
        var used = 0
        for (ch in name) {
            val len = ch.toString().toByteArray(Charsets.UTF_8).size
            if (used + len > MAX_LABEL_BYTES) break
            out.append(ch)
            used += len
        }
        return out.toString().trim().ifEmpty { "Revera" }
    }

    @Synchronized
    fun announce(context: Context, port: Int, path: String, onLog: ((String) -> Unit)? = null) {
        val appCtx = context.applicationContext
        val nsd = appCtx.getSystemService(NsdManager::class.java) ?: run {
            onLog?.invoke("ZeroConf: NsdManager unavailable")
            return
        }
        withdraw(appCtx)

        runCatching {
            val wifi = appCtx.getSystemService(WifiManager::class.java)
            val lock = wifi?.createMulticastLock("ReveraSoloistZeroConf")?.apply {
                setReferenceCounted(false)
                acquire()
            }
            multicastLock = lock
        }.onFailure { Log.w(TAG, "multicast lock failed: ${it.message}") }

        val cleanPath = if (path.startsWith("/")) path else "/$path"
        val announcedName = clampServiceName(SoloistNames.connectName(appCtx))
        val info = NsdServiceInfo().apply {
            serviceName = announcedName
            serviceType = TYPE
            setPort(port)
            setAttribute("CPath", cleanPath)
            setAttribute("VERSION", "1.0")
            setAttribute("Stack", "SP")
        }
        val registration = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {
                val msg = "ZeroConf announced \"${info.serviceName}\" on port $port ($cleanPath)"
                Log.i(TAG, msg)
                onLog?.invoke(msg)
            }

            override fun onRegistrationFailed(info: NsdServiceInfo, code: Int) {
                val msg = "ZeroConf registration failed (code=$code)"
                Log.w(TAG, msg)
                onLog?.invoke(msg)
            }

            override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(info: NsdServiceInfo, code: Int) = Unit
        }
        runCatching { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, registration) }
            .onSuccess { listener = registration }
            .onFailure {
                val msg = "ZeroConf registerService failed: ${it.message}"
                Log.w(TAG, msg)
                onLog?.invoke(msg)
            }
    }

    @Synchronized
    fun withdraw(context: Context) {
        val registration = listener
        listener = null
        if (registration != null) {
            val nsd = context.applicationContext.getSystemService(NsdManager::class.java)
            runCatching { nsd?.unregisterService(registration) }
        }
        val lock = multicastLock
        multicastLock = null
        if (lock != null) {
            runCatching { if (lock.isHeld) lock.release() }
        }
    }
}
