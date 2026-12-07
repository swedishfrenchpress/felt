package com.swedishfrenchpress.felt.ui.screenshots

import android.content.res.Configuration
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.swedishfrenchpress.felt.R

// The launcher icon's adaptive layers as a launcher masks them: a circle and a
// rounded square, the light and dark grounds, and the themed (monochrome)
// layer tinted as Android tints it. The visible 72 dp of the 108 dp layers is
// drawn at twice its size.

@PreviewTest
@Preview(name = "app-icon", widthDp = 420, heightDp = 200, showBackground = true, backgroundColor = 0xFFE0E0E0)
@Preview(name = "app-icon-dark", widthDp = 420, heightDp = 201, showBackground = true, backgroundColor = 0xFF303030, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun appIconScreenshot() {
    Row(
        modifier = Modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MaskedIcon(CircleShape, colorResource(R.color.felt_icon_background), R.drawable.ic_launcher_foreground)
        MaskedIcon(RoundedCornerShape(28.dp), colorResource(R.color.felt_icon_background), R.drawable.ic_launcher_foreground)
        // Themed icons: Android draws the monochrome layer in a tone of the
        // wallpaper's colour over a lighter or darker tone of it.
        MaskedIcon(CircleShape, Color(0xFF1F2A33), R.drawable.ic_launcher_monochrome, tint = Color(0xFFCFE4F5))
    }
}

@Composable
private fun MaskedIcon(shape: Shape, ground: Color, layer: Int, tint: Color? = null, visible: Dp = 144.dp) {
    Box(
        modifier = Modifier
            .size(visible)
            .clip(shape)
            .background(ground),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(layer),
            contentDescription = null,
            colorFilter = tint?.let { ColorFilter.tint(it) },
            modifier = Modifier.requiredSize(visible * 108f / 72f),
        )
    }
}
