package com.music.spotui.connect

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.engine.R
import app.myspoti.host.android.MyspotiRuntime
import com.music.spotui.ui.immersive.sheets.LocalImmersiveSheetLight
import com.music.spotui.ui.navigation.isImmersive
import com.music.spotui.ui.theme.AppMuted
import com.music.spotui.ui.theme.AppText

/**
 * The Spotify Connect devices of the network that are not among the account's yet, in the device
 * picker: a tap logs the device in ([LanLogin]) and moves the song to it. Devices that do not
 * announce the ids the login needs are counted in one line, so the picker says why they are not listed.
 */
@Composable
fun LanDeviceRows() {
    val context = LocalContext.current
    DisposableEffect(Unit) {
        LanDiscovery.start(context)
        onDispose { LanDiscovery.stop() }
    }
    // Spotify's consent page, when a Sonos needs it (asked by the login, over the picker).
    DesktopConsentHost()
    val listed = MyspotiRuntime.spotify.devices.devices.collectAsState().value
    val ids = listed.map { it.id }.toSet()
    val names = listed.map { it.name }.toSet()
    val unlisted = LanDiscovery.devices.filter {
        !Zeroconf.inConnectList(it.info, ids, names) &&
            !com.music.spotui.soloist.SoloistEngine.isOwnDevice(it.info.deviceId, it.info.name)
    }
    val busy = LanLogin.busy.value
    val immersive = isImmersive()
    val sheetLight = immersive && LocalImmersiveSheetLight.current
    val ink = if (sheetLight) Color(0xFF111114) else Color.White
    unlisted.filter { it.info.loginable }.forEach { d ->
        if (immersive) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 5.dp)
                    .alpha(if (busy == null) 1f else 0.45f)
                    .clip(RoundedCornerShape(22.dp))
                    .background(ink.copy(alpha = 0.08f))
                    .clickable(enabled = busy == null) { LanLogin.start(d) }
                    .padding(horizontal = 14.dp, vertical = 13.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(ink.copy(alpha = 0.10f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Default.Speaker, contentDescription = null, tint = ink, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    val brandModel = listOf(d.info.brand, d.info.model).filter { it.isNotBlank() }.joinToString(" ")
                    val rawLabel = d.info.name.ifBlank { brandModel.ifBlank { d.service } }
                    val label = ConnectDeviceCache.observeAndResolve(
                        context = context,
                        id = d.info.deviceId,
                        rawName = rawLabel,
                        type = "SPEAKER",
                        isActive = false,
                        isSelf = false,
                        brandModel = brandModel.ifBlank { null },
                    )
                    Text(label, color = ink, fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                    Text(stringResource(if (busy?.service == d.service) R.string.lan_logging_in else R.string.lan_device_detail), color = ink.copy(alpha = 0.58f), fontSize = 13.sp, maxLines = 1)
                }
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = ink.copy(alpha = 0.45f),
                    modifier = Modifier.size(20.dp),
                )
            }
        } else {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().clickable(enabled = busy == null) { LanLogin.start(d) }
                    .alpha(if (busy == null) 1f else 0.5f).padding(horizontal = 20.dp, vertical = 14.dp),
            ) {
                Icon(Icons.Default.Speaker, contentDescription = null, tint = AppText, modifier = Modifier.size(28.dp))
                Spacer(Modifier.width(16.dp))
                Column {
                    val brandModel = listOf(d.info.brand, d.info.model).filter { it.isNotBlank() }.joinToString(" ")
                    val rawLabel = d.info.name.ifBlank { brandModel.ifBlank { d.service } }
                    val label = ConnectDeviceCache.observeAndResolve(
                        context = context,
                        id = d.info.deviceId,
                        rawName = rawLabel,
                        type = "SPEAKER",
                        isActive = false,
                        isSelf = false,
                        brandModel = brandModel.ifBlank { null },
                    )
                    Text(label, color = AppText, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                    Text(stringResource(if (busy?.service == d.service) R.string.lan_logging_in else R.string.lan_device_detail), color = AppMuted, fontSize = 13.sp)
                }
            }
        }
    }
    val others = unlisted.count { !it.info.loginable }
    if (others > 0) Text(
        stringResource(R.string.lan_others, others),
        color = if (immersive) ink.copy(alpha = 0.55f) else AppMuted,
        fontSize = 13.sp,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
    )
}
