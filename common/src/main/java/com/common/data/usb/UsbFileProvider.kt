package com.common.data.usb

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

/**
 * Serves USB files as content:// URIs so Coil, MediaMetadataRetriever, the player and share/open
 * intents can all use them exactly like MediaStore URIs (file:// URIs crash share intents).
 */
class UsbFileProvider : FileProvider() {
    companion object {
        fun authority(context: Context) = "${context.packageName}.usbfiles"

        fun uriFor(context: Context, file: File): Uri? =
            runCatching { getUriForFile(context, authority(context), file) }.getOrNull()

        fun isUsbUri(context: Context, uri: Uri?): Boolean = uri?.authority == authority(context)
    }
}
