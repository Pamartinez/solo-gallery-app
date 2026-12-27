package com.videolibrary.ui.screen

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.videolibrary.R
import com.videolibrary.data.util.FileLogger
import com.common.ui.screen.AboutStoreInfo
import com.common.ui.screen.AboutScreen as CommonAboutScreen

@Composable
fun AboutScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    CommonAboutScreen(
        appName      = "Solo Videos",
        logDirectory = FileLogger.logDirectory,
        storeInfo    = AboutStoreInfo(
            iconRes     = R.drawable.ic_launcher_foreground,
            tagline     = "Your videos never leave your phone",
            privacyPath = "videos/privacy.html"
        ),
        onLogEvent   = { tag, msg -> FileLogger.i(tag, msg) },
        onBack       = onBack,
        modifier     = modifier
    )
}
