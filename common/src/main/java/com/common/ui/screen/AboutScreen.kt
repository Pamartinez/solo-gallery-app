package com.common.ui.screen

import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.PrivacyTip
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.common.AppVersion
import com.common.data.util.FileManagerHelper
import com.common.ui.components.AppBadgeIcon
import com.common.ui.theme.LocalLibraryColors
import java.io.File

private const val SITE_URL      = "https://pamartinez.github.io/solo-gallery/"
private const val SUPPORT_EMAIL = "sologallery.apps@outlook.com"
private val PRIVACY_CHIPS       = listOf("No ads", "No accounts", "No data collected", "Works offline")

/**
 * Store-facing details for a published Solo app. Apps that aren't on Google Play pass null
 * and get the plain name + version screen.
 *
 * @param iconRes     The app's `ic_launcher_foreground` vector.
 * @param tagline     e.g. "Your photos never leave your phone".
 * @param privacyPath Privacy page relative to the site root, e.g. "photos/privacy.html".
 */
data class AboutStoreInfo(
    @param:DrawableRes val iconRes: Int,
    val tagline: String,
    val privacyPath: String
)

/**
 * Shared About screen used by all apps.
 *
 * @param appName      Display name shown in the body ("Solo Photos" / "Solo Videos").
 * @param logDirectory Directory opened by "Open Logs Folder" (shown in debug builds only).
 */
@Composable
fun AboutScreen(
    appName: String,
    screenTitle: String = "About",
    logDirectory: File,
    storeInfo: AboutStoreInfo? = null,
    onLogEvent: (tag: String, message: String) -> Unit = { _, _ -> },
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val ctx        = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val colors     = LocalLibraryColors.current
    val isDebuggable = (ctx.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    fun openUrl(url: String) {
        try { uriHandler.openUri(url) } catch (_: Exception) { }
    }

    Column(modifier = modifier.fillMaxSize().background(colors.screenBackground)) {
        // ── Header ──────────────────────────────────────────────────────
        Surface(modifier = Modifier.fillMaxWidth(), color = colors.actionBarBg) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .heightIn(min = 56.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick  = onBack,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(colors.circleButtonBg)
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint               = colors.iconColor,
                        modifier           = Modifier.size(22.dp)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text       = screenTitle,
                    fontSize   = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                    color      = colors.listFirstText
                )
            }
        }

        // ── Content ──────────────────────────────────────────────────────
        Column(
            modifier            = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            if (storeInfo != null) {
                AppBadgeIcon(foregroundRes = storeInfo.iconRes, size = 88.dp)
                Spacer(modifier = Modifier.height(16.dp))
            }
            Text(text = appName, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, color = colors.listFirstText)
            Spacer(modifier = Modifier.height(4.dp))
            Text(text = "Version ${AppVersion.displayName}", fontSize = 14.sp, color = colors.listSecondText)

            if (storeInfo != null) {
                Spacer(modifier = Modifier.height(20.dp))
                Text(
                    text      = storeInfo.tagline,
                    fontSize  = 15.sp,
                    color     = colors.listFirstText,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(12.dp))
                PrivacyChips()

                Spacer(modifier = Modifier.height(28.dp))
                Surface(
                    shape    = RoundedCornerShape(16.dp),
                    color    = colors.cardBackground,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column {
                        AboutLinkRow(Icons.Outlined.PrivacyTip, "Privacy policy") {
                            openUrl(SITE_URL + storeInfo.privacyPath)
                        }
                        HorizontalDivider(color = colors.dividerColor)
                        AboutLinkRow(Icons.AutoMirrored.Outlined.HelpOutline, "Help and support") {
                            openUrl(SITE_URL + "support.html")
                        }
                        HorizontalDivider(color = colors.dividerColor)
                        AboutLinkRow(Icons.Outlined.Email, "Contact", SUPPORT_EMAIL) {
                            val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:$SUPPORT_EMAIL"))
                                .putExtra(Intent.EXTRA_SUBJECT, "$appName ${AppVersion.displayName}")
                            try { ctx.startActivity(intent) } catch (_: ActivityNotFoundException) { }
                        }
                    }
                }
            }

            if (isDebuggable) {
                Spacer(modifier = Modifier.height(28.dp))
                OutlinedButton(
                    onClick = {
                        if (!logDirectory.exists()) logDirectory.mkdirs()
                        onLogEvent("AboutScreen", "Opened log folder from About screen")
                        FileManagerHelper.openFolder(ctx, logDirectory.absolutePath)
                    },
                    shape  = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.primary)
                ) {
                    Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Open Logs Folder", fontSize = 14.sp)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PrivacyChips() {
    val colors = LocalLibraryColors.current
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalArrangement   = Arrangement.spacedBy(8.dp)
    ) {
        PRIVACY_CHIPS.forEach { label ->
            Text(
                text       = label,
                fontSize   = 13.sp,
                fontWeight = FontWeight.Medium,
                color      = colors.primary,
                modifier   = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(colors.primary.copy(alpha = 0.12f))
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            )
        }
    }
}

@Composable
private fun AboutLinkRow(
    icon: ImageVector,
    label: String,
    detail: String? = null,
    onClick: () -> Unit
) {
    val colors = LocalLibraryColors.current
    Row(
        modifier          = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = colors.primary, modifier = Modifier.size(22.dp))
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(label, fontSize = 15.sp, color = colors.listFirstText)
            if (detail != null) Text(detail, fontSize = 13.sp, color = colors.listSecondText)
        }
        Icon(
            Icons.AutoMirrored.Outlined.OpenInNew,
            contentDescription = null,
            tint               = colors.listSecondText,
            modifier           = Modifier.size(18.dp)
        )
    }
}
