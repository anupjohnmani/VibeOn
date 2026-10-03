package com.vibeon.player.ui.components

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.vibeon.player.player.EqualizerPreset
import kotlin.math.roundToInt

/**
 * The equalizer editor shared by Settings (inline, below the preset picker) and the player's 3-dot
 * menu (inside a bottom sheet).
 *
 * Shows an optional row of preset chips followed by one slider per band (31 Hz … 16 kHz, ±12 dB in
 * 1 dB steps). The sliders always display the curve that is actually playing — a preset's fixed
 * curve or the user's custom bands — and dragging any of them hands back a full custom curve via
 * [onCustomGains], which the caller persists as the [EqualizerPreset.CUSTOM] preset. Changes reach
 * the audio chain live, so the user hears each step as they drag.
 */
@Composable
fun EqualizerPanel(
    preset: EqualizerPreset,
    gains: List<Double>,
    onPresetSelected: (EqualizerPreset) -> Unit,
    onCustomGains: (List<Double>) -> Unit,
    showPresets: Boolean = true,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        if (showPresets) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                EqualizerPreset.entries.forEach { p ->
                    FilterChip(
                        selected = p == preset,
                        onClick = { onPresetSelected(p) },
                        label = { Text(p.label) },
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (preset == EqualizerPreset.CUSTOM) {
                    "Custom curve"
                } else {
                    "Drag a band to start a custom curve from this preset"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            if (preset == EqualizerPreset.CUSTOM) {
                TextButton(onClick = { onCustomGains(EqualizerPreset.FLAT_GAINS) }) { Text("Reset") }
            }
        }

        for (band in 0 until EqualizerPreset.BAND_COUNT) {
            BandSlider(
                band = band,
                gainDb = gains.getOrElse(band) { 0.0 },
                onGainChanged = { db ->
                    val next = MutableList(EqualizerPreset.BAND_COUNT) { gains.getOrElse(it) { 0.0 } }
                    next[band] = db
                    onCustomGains(next)
                },
            )
        }
    }
}

/**
 * One band: frequency label, a stepped slider, and the current gain. The slider tracks the finger
 * locally so it stays smooth, and reports only when the snapped whole-dB value actually changes, so
 * a drag produces at most one settings write per step rather than one per frame.
 */
@Composable
private fun BandSlider(
    band: Int,
    gainDb: Double,
    onGainChanged: (Double) -> Unit,
) {
    var dragValue by remember(gainDb) { mutableFloatStateOf(gainDb.toFloat()) }
    val max = EqualizerPreset.MAX_GAIN_DB.toFloat()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = EqualizerPreset.bandLabel(band),
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.width(32.dp),
        )
        Slider(
            value = dragValue,
            onValueChange = { v ->
                dragValue = v
                val snapped = v.roundToInt().toDouble()
                if (snapped != gainDb) onGainChanged(snapped)
            },
            valueRange = -max..max,
            steps = (2 * max).toInt() - 1,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = formatDb(gainDb),
            style = MaterialTheme.typography.labelMedium,
            textAlign = TextAlign.End,
            modifier = Modifier.width(48.dp),
        )
    }
}

private fun formatDb(db: Double): String {
    val whole = db.roundToInt()
    return when {
        whole > 0 -> "+$whole dB"
        whole < 0 -> "$whole dB"
        else -> "0 dB"
    }
}
