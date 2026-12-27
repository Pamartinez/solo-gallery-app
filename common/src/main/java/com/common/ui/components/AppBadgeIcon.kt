package com.common.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp

/**
 * The Solo app icon drawn in Compose: the launcher's blue gradient behind the app's
 * `ic_launcher_foreground` vector. painterResource can't load the adaptive mipmap itself.
 */
@Composable
fun AppBadgeIcon(
    @DrawableRes foregroundRes: Int,
    size: Dp,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.28f))
            .background(Brush.linearGradient(listOf(Color(0xFF3E91FF), Color(0xFF0262D6))))
    ) {
        Image(
            painter            = painterResource(foregroundRes),
            contentDescription = null,
            modifier           = Modifier.fillMaxSize()
        )
    }
}
