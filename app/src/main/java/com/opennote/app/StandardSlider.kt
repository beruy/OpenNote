package com.opennote.app

import androidx.compose.material3.Slider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import kotlin.math.roundToInt

/** UI-only conversion. Opening a control never rewrites its stored physical value. */
internal fun sliderPercent(value: Float, range: ClosedFloatingPointRange<Float> = 0f..1f): Float {
    val span = range.endInclusive - range.start
    if (!value.isFinite() || !span.isFinite() || span <= 0f) return 0f
    return ((value - range.start) / span * 100f).coerceIn(0f, 100f)
}

internal fun sliderValue(percent: Float, range: ClosedFloatingPointRange<Float> = 0f..1f): Float {
    if (!percent.isFinite() || percent <= 0f || range.endInclusive <= range.start) return range.start
    if (percent >= 100f) return range.endInclusive
    return (range.start + (range.endInclusive - range.start) * percent / 100f).coerceIn(range.start, range.endInclusive)
}

/** Thickness controls move in whole percents: 101 positions, whatever the native range. */
internal const val WHOLE_PERCENT_STEPS = 99

/** The native value of [range] at the whole percent nearest to [value]. */
internal fun wholePercentValue(value: Float, range: ClosedFloatingPointRange<Float>): Float =
    sliderValue(sliderPercent(value, range).roundToInt().toFloat(), range)

/** Moves [value] by [percent] whole percents of [range], clamped to the range. */
internal fun stepWholePercent(value: Float, range: ClosedFloatingPointRange<Float>, percent: Int): Float =
    sliderValue((sliderPercent(value, range).roundToInt() + percent).coerceIn(0, 100).toFloat(), range)

internal fun sliderPercentText(value: Float, range: ClosedFloatingPointRange<Float> = 0f..1f): String =
    "${sliderPercent(value, range).roundToInt()}%"

/** All controls expose 0–100, including accessibility and seeking, while callbacks keep their native units. */
@Composable
internal fun StandardSlider(value: Float, onValueChange: (Float) -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true, valueRange: ClosedFloatingPointRange<Float> = 0f..1f, steps: Int = 0,
    onValueChangeFinished: (() -> Unit)? = null) {
    Slider(value = sliderPercent(value, valueRange), onValueChange = { onValueChange(sliderValue(it, valueRange)) },
        modifier = modifier.semantics { stateDescription = sliderPercentText(value, valueRange) },
        enabled = enabled && valueRange.endInclusive > valueRange.start, valueRange = 0f..100f,
        steps = steps, onValueChangeFinished = onValueChangeFinished)
}
