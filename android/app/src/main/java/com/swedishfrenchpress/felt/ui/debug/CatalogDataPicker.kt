package com.swedishfrenchpress.felt.ui.debug

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.swedishfrenchpress.felt.Core.SampleActivity

/**
 * Which made-up data the debug catalog and a sample-activity launch show,
 * flipped while looking by [CatalogDataPicker] (iOS `CatalogDataStore`). Debug
 * builds only; nothing here is reachable in a release build.
 */
object CatalogDataStore {
    /** True once a launch asked for made-up data or a catalog page. */
    var active by mutableStateOf(false)
    var data by mutableStateOf(SampleActivity.Demo)
}

/** The label each data set has in the picker, as on iOS. */
val SampleActivity.pickerLabel: String
    get() = when (this) {
        SampleActivity.Demo -> "Demo"
        SampleActivity.Worst -> "Worst case"
        SampleActivity.Empty -> "Empty"
        SampleActivity.One -> "One"
        SampleActivity.Huge -> "Many"
    }

/**
 * The debug picker pinned at the bottom of the screen: Demo, Worst case,
 * Empty, One, Many (iOS `CatalogDataPicker`). Small and plain, it is chrome
 * and not part of what is being looked at, and never grows with the text size.
 */
@Composable
fun CatalogDataPicker(onPick: (SampleActivity) -> Unit, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1f)) {
        // Over the gesture handle, below the tab bar, as iOS's sits over the home indicator.
        Box(modifier.fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
            // A grey track with a white pill on the chosen set: plain chrome.
            Row(
                modifier = Modifier
                    .padding(horizontal = 4.dp, vertical = 2.dp)
                    .widthIn(max = 400.dp)
                    .fillMaxWidth()
                    .height(28.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFFE5E5EA))
                    .padding(2.dp)
                    .testTag("catalog-data-picker"),
            ) {
                SampleActivity.entries.forEach { data ->
                    val chosen = CatalogDataStore.data == data
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (chosen) Color.White else Color.Transparent)
                            .clickable {
                                CatalogDataStore.data = data
                                onPick(data)
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            data.pickerLabel,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal,
                            color = Color.Black,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}
