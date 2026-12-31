package com.music.spotui.ui.components

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BluetoothAudio
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Earbuds
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material.icons.filled.Usb
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext

/** Where this phone's sound goes: its speaker, earbuds, headphones, USB DAC, or car audio. */
data class AudioRoute(val kind: Kind, val name: String, val iconKind: IconKind = IconKind.SPEAKER) {
    enum class Kind { SPEAKER, BLUETOOTH, WIRED, USB_DAC, CAR }
    enum class IconKind { SPEAKER, EARBUDS, HEADPHONES, CAR, USB_DAC, BT_SPEAKER, BLUETOOTH }

    companion object {
        private val CAR_NAME_REGEX = Regex(
            "(?i)\\b(car|auto|carplay|android auto|carlink|hands[- ]?free|uconnect|sync|mycar|mbux|idrive|mmi|entune|starlink|bluelink|honda|toyota|ford|bmw|audi|mercedes|volkswagen|vw|tesla|mazda|subaru|hyundai|kia|chevrolet|chevy|nissan|jeep|civic|camry|corolla|lexus|acura|volvo|porsche|fiat|skoda|renault|peugeot|gmc|dodge|chrysler|infiniti|genesis|rivian|lucid|jaguar|land rover)\\b"
        )
        private val EARBUDS_NAME_REGEX = Regex(
            "(?i)(airpods(?!\\s*max)|pixel\\s*buds|galaxy\\s*buds|\\bbuds\\b|\\bpods\\b|earbuds|earfun|wf-\\d+|beats\\s*(fit|studio\\s*buds|flex|x)|powerbeats|soundcore\\s*(liberty|life\\s*p|space\\s*a)|jabra\\s*elite|nothing\\s*ear|oneplus\\s*buds|linkbuds|tws)"
        )
        private val HEADPHONES_NAME_REGEX = Regex(
            "(?i)(airpods\\s*max|headphones|headset|wh-\\d+|quietcomfort|\\bqc\\d+|studio\\s*(pro|3)|momentum|px\\d|bathys|hd\\s*\\d+|ath-|sony\\s*ult|bose\\s*700|beats\\s*(solo|studio)|xm[3-6])"
        )
        private val BT_SPEAKER_NAME_REGEX = Regex(
            "(?i)(jbl|sonos|soundlink|boom|charge\\s*\\d|flip\\s*\\d|pulse\\s*\\d|xtreme|megaboom|wonderboom|marshall|homepod|echo|nest\\s*audio|speaker|soundbar)"
        )

        private fun isCarMode(context: Context): Boolean = runCatching {
            val uiMode = context.getSystemService(Context.UI_MODE_SERVICE) as? android.app.UiModeManager
            uiMode?.currentModeType == android.content.res.Configuration.UI_MODE_TYPE_CAR
        }.getOrDefault(false)

        private fun looksLikeCarAudio(name: String): Boolean =
            name.isNotBlank() && CAR_NAME_REGEX.containsMatchIn(name)

        private fun classifyIconKind(kind: Kind, deviceType: Int, name: String): IconKind = when (kind) {
            Kind.SPEAKER -> IconKind.SPEAKER
            Kind.CAR -> IconKind.CAR
            Kind.USB_DAC -> IconKind.USB_DAC
            Kind.WIRED -> if (EARBUDS_NAME_REGEX.containsMatchIn(name)) IconKind.EARBUDS else IconKind.HEADPHONES
            Kind.BLUETOOTH -> when {
                deviceType == AudioDeviceInfo.TYPE_BLE_SPEAKER || BT_SPEAKER_NAME_REGEX.containsMatchIn(name) -> IconKind.BT_SPEAKER
                HEADPHONES_NAME_REGEX.containsMatchIn(name) -> IconKind.HEADPHONES
                deviceType == AudioDeviceInfo.TYPE_BLE_HEADSET || EARBUDS_NAME_REGEX.containsMatchIn(name) -> IconKind.EARBUDS
                else -> IconKind.EARBUDS
            }
        }

        fun current(context: Context): AudioRoute = runCatching {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val outs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            fun nameOf(device: AudioDeviceInfo): String {
                val raw = runCatching { device.productName?.toString().orEmpty().trim() }.getOrDefault("")
                val lower = raw.lowercase()
                return if (raw.isEmpty() || lower == "..." || lower == "unknown" || lower.contains("searching")) "" else raw
            }
            val inCarMode = isCarMode(context)

            outs.firstOrNull { it.type == AudioDeviceInfo.TYPE_USB_DEVICE || it.type == AudioDeviceInfo.TYPE_USB_HEADSET || it.type == AudioDeviceInfo.TYPE_USB_ACCESSORY }
                ?.let { dev ->
                    val label = nameOf(dev)
                    if (inCarMode || looksLikeCarAudio(label)) return@runCatching AudioRoute(Kind.CAR, label, IconKind.CAR)
                    return@runCatching AudioRoute(Kind.USB_DAC, label, IconKind.USB_DAC)
                }
            outs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET || it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER }
                ?.let { dev ->
                    val label = nameOf(dev)
                    if (inCarMode || looksLikeCarAudio(label)) return@runCatching AudioRoute(Kind.CAR, label, IconKind.CAR)
                    return@runCatching AudioRoute(Kind.BLUETOOTH, label, classifyIconKind(Kind.BLUETOOTH, dev.type, label))
                }
            outs.firstOrNull { it.type == AudioDeviceInfo.TYPE_AUX_LINE || it.type == AudioDeviceInfo.TYPE_BUS }
                ?.let { dev ->
                    val label = nameOf(dev)
                    if (inCarMode || dev.type == AudioDeviceInfo.TYPE_BUS || looksLikeCarAudio(label)) {
                        return@runCatching AudioRoute(Kind.CAR, label, IconKind.CAR)
                    }
                }
            outs.firstOrNull { it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET }
                ?.let { dev ->
                    val label = nameOf(dev)
                    if (inCarMode) return@runCatching AudioRoute(Kind.CAR, label, IconKind.CAR)
                    return@runCatching AudioRoute(Kind.WIRED, label, classifyIconKind(Kind.WIRED, dev.type, label))
                }
            if (inCarMode) AudioRoute(Kind.CAR, "", IconKind.CAR) else AudioRoute(Kind.SPEAKER, "", IconKind.SPEAKER)
        }.getOrDefault(AudioRoute(Kind.SPEAKER, "", IconKind.SPEAKER))

        /**
         * The system's own output picker (speaker, headphones, Bluetooth), as the
         * official app opens it; Bluetooth settings where the picker does not exist.
         */
        fun pickOutput(context: Context) {
            val shown = runCatching {
                if (android.os.Build.VERSION.SDK_INT >= 34)
                    android.media.MediaRouter2.getInstance(context).showSystemOutputSwitcher()
                else {
                    context.sendBroadcast(android.content.Intent("com.android.systemui.action.LAUNCH_MEDIA_OUTPUT_DIALOG")
                        .setPackage("com.android.systemui")
                        .putExtra("com.android.systemui.extra.package_name", context.packageName))
                    true
                }
            }.getOrDefault(false)
            if (!shown) openBluetooth(context)
        }

        data class OutputEndpoint(
            val id: Int,
            val kind: Kind,
            val name: String,
            val isActive: Boolean,
            val iconKind: IconKind = IconKind.SPEAKER,
        )

        fun availableOutputs(context: Context): List<OutputEndpoint> = runCatching {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val outs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            val routedId = com.music.spotui.soloist.SoloistAudio.currentRoutedDeviceId()
            val curKind = current(context).kind
            val inCarMode = isCarMode(context)
            fun nameOf(device: AudioDeviceInfo): String {
                val raw = runCatching { device.productName?.toString().orEmpty().trim() }.getOrDefault("")
                val lower = raw.lowercase()
                return if (raw.isEmpty() || lower == "..." || lower == "unknown" || lower.contains("searching")) "" else raw
            }
            val seen = LinkedHashMap<String, OutputEndpoint>()
            for (dev in outs) {
                val label = nameOf(dev)
                val kind = when (dev.type) {
                    AudioDeviceInfo.TYPE_USB_DEVICE,
                    AudioDeviceInfo.TYPE_USB_HEADSET,
                    AudioDeviceInfo.TYPE_USB_ACCESSORY -> if (inCarMode || looksLikeCarAudio(label)) Kind.CAR else Kind.USB_DAC
                    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                    AudioDeviceInfo.TYPE_BLE_HEADSET,
                    AudioDeviceInfo.TYPE_BLE_SPEAKER -> if (inCarMode || looksLikeCarAudio(label)) Kind.CAR else Kind.BLUETOOTH
                    AudioDeviceInfo.TYPE_AUX_LINE,
                    AudioDeviceInfo.TYPE_BUS -> if (inCarMode || dev.type == AudioDeviceInfo.TYPE_BUS || looksLikeCarAudio(label)) Kind.CAR else continue
                    AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                    AudioDeviceInfo.TYPE_WIRED_HEADSET -> if (inCarMode) Kind.CAR else Kind.WIRED
                    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> Kind.SPEAKER
                    else -> continue
                }
                val fallback = when (kind) {
                    Kind.SPEAKER -> "Phone Speaker"
                    Kind.BLUETOOTH -> "Bluetooth Audio"
                    Kind.WIRED -> "Wired Headphones"
                    Kind.USB_DAC -> "USB Audio"
                    Kind.CAR -> "Car Audio"
                }
                val display = label.ifBlank { fallback }
                val active = if (routedId != null) dev.id == routedId else kind == curKind
                val iconKind = classifyIconKind(kind, dev.type, display)
                val key = "${kind.name}:$display"
                val prev = seen[key]
                if (prev == null || (active && !prev.isActive)) {
                    seen[key] = OutputEndpoint(dev.id, kind, display, active, iconKind)
                }
            }
            seen.values.toList()
        }.getOrDefault(emptyList())

        /**
         * Routes Soloist's [android.media.AudioTrack] directly to a connected [AudioDeviceInfo] via
         * [android.media.AudioTrack.setPreferredDevice]. Returns false if Soloist has no active
         * AudioTrack or Android rejects the preferred device.
         */
        fun selectLocalOutput(context: Context, endpointId: Int): Boolean = runCatching {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val dev = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.id == endpointId }
                ?: return@runCatching false
            com.music.spotui.soloist.SoloistAudio.setPreferredOutputDevice(dev)
        }.getOrDefault(false)

        fun selectSpeakerOutput(context: Context): Boolean = runCatching {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val spk = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                ?: return@runCatching false
            com.music.spotui.soloist.SoloistAudio.setPreferredOutputDevice(spk)
        }.getOrDefault(false)

        fun openBluetooth(context: Context) {
            runCatching {
                context.startActivity(android.content.Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }
}

fun AudioRoute.IconKind.toVector(): ImageVector = when (this) {
    AudioRoute.IconKind.SPEAKER -> Icons.Default.Smartphone
    AudioRoute.IconKind.EARBUDS -> Icons.Default.Earbuds
    AudioRoute.IconKind.HEADPHONES -> Icons.Default.Headphones
    AudioRoute.IconKind.CAR -> Icons.Default.DirectionsCar
    AudioRoute.IconKind.USB_DAC -> Icons.Default.Usb
    AudioRoute.IconKind.BT_SPEAKER -> Icons.Default.Speaker
    AudioRoute.IconKind.BLUETOOTH -> Icons.Default.BluetoothAudio
}

/** [AudioRoute.current], kept up to date as headphones come and go. */
@Composable
fun rememberAudioRoute(): AudioRoute {
    val context = LocalContext.current
    var route by remember { mutableStateOf(AudioRoute.current(context)) }
    DisposableEffect(Unit) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val cb = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>?) { route = AudioRoute.current(context) }
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>?) { route = AudioRoute.current(context) }
        }
        am.registerAudioDeviceCallback(cb, null)
        onDispose { am.unregisterAudioDeviceCallback(cb) }
    }
    return route
}
