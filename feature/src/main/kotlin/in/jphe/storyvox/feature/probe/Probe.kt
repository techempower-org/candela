package `in`.jphe.storyvox.feature.probe

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.rememberRangeSliderState
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SignatureProbe() {
    val a = rememberBottomSheetState(bogus1 = 1)
    val b = rememberSliderState(bogus2 = 1)
    val c = rememberRangeSliderState(bogus3 = 1)
    Slider(bogus4 = 1)
    RangeSlider(bogus5 = 1)
}
