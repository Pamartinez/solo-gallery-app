package com.imagelibrary.ui.screen

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.imagelibrary.R
import com.imagelibrary.data.util.FileLogger
import com.common.ui.screen.AboutStoreInfo
import com.common.ui.screen.AboutScreen as CommonAboutScreen

@Composable
fun AboutScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    CommonAboutScreen(
        appName      = "Solo Photos",
        logDirectory = FileLogger.logDirectory,
        storeInfo    = AboutStoreInfo(
            iconRes     = R.drawable.ic_launcher_foreground,
            tagline     = "Your photos never leave your phone",
            privacyPath = "photos/privacy.html"
        ),
        onLogEvent   = { tag, msg -> FileLogger.i(tag, msg) },
        onBack       = onBack,
        modifier     = modifier
    )
}
