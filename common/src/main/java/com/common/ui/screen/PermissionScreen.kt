package com.common.ui.screen

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.common.ui.components.AppBadgeIcon
import com.common.ui.theme.LocalLibraryColors

/**
 * Shared "Allow permissions" screen for image-library and video-library.
 *
 * @param iconRes    The app's `ic_launcher_foreground` vector.
 * @param mediaLabel Plural media noun used in the description ("images" / "videos").
 */
@Composable
fun PermissionScreen(
    @DrawableRes iconRes: Int,
    mediaLabel: String,
    onRequestPermission: () -> Unit
) {
    val colors = LocalLibraryColors.current
    Surface(modifier = Modifier.fillMaxSize(), color = colors.screenBackground) {
        Column(
            modifier            = Modifier
                .fillMaxSize()
                .padding(32.dp)
                .statusBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.size(140.dp)) {
                Box(
                    modifier = Modifier
                        .size(140.dp)
                        .background(
                            brush = Brush.radialGradient(
                                listOf(
                                    colors.primary.copy(alpha = 0.10f),
                                    colors.primary.copy(alpha = 0.03f),
                                    Color.Transparent
                                )
                            ),
                            shape = CircleShape
                        )
                )
                AppBadgeIcon(foregroundRes = iconRes, size = 100.dp)
            }
            Spacer(modifier = Modifier.height(32.dp))
            Text(
                text       = "Allow permissions",
                fontSize   = 20.sp,
                fontWeight = FontWeight.Bold,
                color      = colors.listFirstText
            )
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text       = "To access and manage the $mediaLabel on your device, allow the required permissions.",
                fontSize   = 14.sp,
                color      = colors.listSecondText,
                textAlign  = TextAlign.Center,
                lineHeight = 20.sp,
                modifier   = Modifier.widthIn(max = 280.dp)
            )
            Spacer(modifier = Modifier.height(32.dp))
            Button(
                onClick        = onRequestPermission,
                shape          = RoundedCornerShape(28.dp),
                colors         = ButtonDefaults.buttonColors(
                    containerColor = colors.primary,
                    contentColor   = Color.White
                ),
                contentPadding = PaddingValues(horizontal = 40.dp, vertical = 14.dp)
            ) {
                Text("Allow", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
