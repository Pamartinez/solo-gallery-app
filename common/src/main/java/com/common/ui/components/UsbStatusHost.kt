package com.common.ui.components

import android.app.Activity
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.common.data.usb.UsbMediaIndex
import com.common.data.usb.UsbNotices
import com.common.data.usb.UsbVolume
import com.common.data.usb.UsbVolumeMonitor

/** Drives the system access screen was already opened for in this process, so it opens once per plug-in. */
private object UsbGrantPrompts {
    val autoOpened = HashSet<String>()
}

/**
 * App-wide USB feedback. Place once at the root of the activity content:
 *  - opens Android's "allow access" screen the first time a drive the app can't read is plugged in
 *    (most USB drives are private to the system and only reachable through a user grant),
 *    and keeps an "Allow access" card up if the user backs out;
 *  - a "Reading USB…" pill while a drive is being scanned;
 *  - toasts for [UsbNotices] ("USB removed", interrupted copies).
 */
@Composable
fun UsbStatusHost() {
    val context = LocalContext.current
    val scanning by UsbMediaIndex.scanning.collectAsState()
    val volumes by UsbVolumeMonitor.volumes.collectAsState()
    val needsGrant = volumes.filter { it.access == UsbVolume.Access.NEEDS_GRANT }
    val dismissed = remember { mutableStateListOf<String>() }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val uri = result.data?.data
        if (result.resultCode == Activity.RESULT_OK && uri != null) {
            if (!UsbVolumeMonitor.acceptGrant(context, uri)) {
                Toast.makeText(context, "Please choose the USB drive itself", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun requestAccess(volume: UsbVolume) {
        val intent = UsbVolumeMonitor.storageVolume(context, volume.uuid)?.createOpenDocumentTreeIntent() ?: return
        runCatching { launcher.launch(intent) }
    }

    LaunchedEffect(needsGrant.map { it.uuid }) {
        UsbGrantPrompts.autoOpened.retainAll(volumes.map { it.uuid }.toSet())
        needsGrant.firstOrNull { it.uuid !in UsbGrantPrompts.autoOpened }?.let { volume ->
            UsbGrantPrompts.autoOpened.add(volume.uuid)
            requestAccess(volume)
        }
    }

    LaunchedEffect(Unit) {
        UsbNotices.messages.collect { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
    }

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        Column(
            modifier = Modifier.navigationBarsPadding().padding(bottom = 88.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            needsGrant.filter { it.uuid !in dismissed }.forEach { volume ->
                UsbAccessCard(
                    label = volume.label,
                    onAllow = { requestAccess(volume) },
                    onDismiss = { dismissed.add(volume.uuid) }
                )
            }
            AnimatedVisibility(visible = scanning, enter = fadeIn(), exit = fadeOut()) {
                Row(
                    modifier = Modifier
                        .background(Color(0xFF2C2C2C), RoundedCornerShape(20.dp))
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(Icons.Filled.Usb, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                    Text("Reading USB…", color = Color.White, fontSize = 14.sp)
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color(0xFF2979FF))
                }
            }
        }
    }
}

@Composable
private fun UsbAccessCard(label: String, onAllow: () -> Unit, onDismiss: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth(0.92f)
            .background(Color(0xFF2C2C2C), RoundedCornerShape(16.dp))
            .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Filled.Usb, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
        Column(modifier = Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(label, color = Color.White, fontSize = 15.sp)
            Text("Allow access to show its photos and videos", color = Color(0xFFBBBBBB), fontSize = 13.sp)
        }
        TextButton(onClick = onDismiss) { Text("Not now", color = Color(0xFFBBBBBB)) }
        TextButton(onClick = onAllow) { Text("Allow", color = Color(0xFF2979FF)) }
    }
}

/** Small USB marker for folder tiles that live on a removable drive. */
@Composable
fun UsbBadge(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .background(Color(0xCC000000), RoundedCornerShape(6.dp))
            .padding(3.dp)
    ) {
        Icon(Icons.Filled.Usb, contentDescription = "USB", tint = Color.White, modifier = Modifier.size(14.dp))
    }
}
