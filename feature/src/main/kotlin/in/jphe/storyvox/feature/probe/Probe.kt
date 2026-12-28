package `in`.jphe.storyvox.feature.probe

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Slider
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.rememberRangeSliderState
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SignatureProbe() {
    val a1 = rememberBottomSheetState(initialValue = SheetValue.Hidden, skipPartiallyExpanded = true)
    val a2 = rememberBottomSheetState(initialValue = SheetValue.Hidden, confirmValueChange = { true })
    val a3 = rememberBottomSheetState(initialValue = SheetValue.Hidden, skipHiddenState = false)
    val a4 = rememberBottomSheetState(initialValue = SheetValue.Hidden, detents = 1)
    val b1 = rememberSliderState(value = 0f, valueRange = 0f..1f, steps = 0, onValueChangeFinished = null)
    val b2 = rememberSliderState(value = 0f, bogus = 1)
    val c1 = rememberRangeSliderState(activeRangeStart = 0f, activeRangeEnd = 1f, valueRange = 0f..1f, steps = 0)
    Slider(state = b1)
    Slider(state = b1, modifier = androidx.compose.ui.Modifier, enabled = true, bogus = 1)
    RangeSlider(state = c1)
    RangeSlider(state = c1, bogus = 1)
}
