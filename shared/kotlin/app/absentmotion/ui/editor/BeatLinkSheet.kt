package app.absentmotion.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.audio.BeatAnalysis
import app.absentmotion.audio.BeatBand
import app.absentmotion.audio.BeatHit
import app.absentmotion.audio.BeatMode
import app.absentmotion.editor.BeatProperty
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.analyzeLayerBeats
import app.absentmotion.editor.applyBeatLinkHits
import app.absentmotion.editor.beatLinks
import app.absentmotion.editor.unlinkAllBeatLinks
import app.absentmotion.editor.unlinkBeatLink
import app.absentmotion.model.Layer
import app.absentmotion.model.shownName
import app.absentmotion.ui.editor.panels.PanelSwitch
import app.absentmotion.ui.theme.Am
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
internal fun BeatLinkSheet(state: EditorState, source: Layer, onClose: () -> Unit) {
    val context = LocalContext.current
    val candidates = remember(state.scene) {
        state.scene.layers.filter { it.kind != "audio" && it.kind != "camera" && it.kind != "light" }
    }
    val modes = listOf(BeatMode.Beats, BeatMode.Hits)
    val bands = listOf(BeatBand.All, BeatBand.Bass, BeatBand.Mid, BeatBand.High)
    val properties = listOf(BeatProperty.Scale, BeatProperty.Position, BeatProperty.Rotation, BeatProperty.Opacity)
    val links = source.beatLinks
    val firstLink = remember(source.id) { links.firstOrNull() }
    var targetId by remember(source.id) { mutableStateOf(firstLink?.targetId) }
    val target = candidates.firstOrNull { it.id == targetId }
        ?: candidates.firstOrNull { it.id == source.id }
        ?: candidates.lastOrNull()
    var property by remember(source.id) {
        mutableIntStateOf(firstLink?.let { properties.indexOf(it.property) }?.coerceAtLeast(0) ?: 0)
    }
    var mode by remember(source.id) {
        mutableIntStateOf(firstLink?.let { modes.indexOf(it.mode) }?.coerceAtLeast(0) ?: 0)
    }
    var band by remember(source.id) {
        mutableIntStateOf(firstLink?.let { bands.indexOf(it.band) }?.coerceAtLeast(0) ?: 0)
    }
    var sensitivity by remember(source.id) {
        mutableFloatStateOf(firstLink?.sensitivity ?: 0.5f)
    }
    var strength by remember(source.id) {
        mutableFloatStateOf((firstLink?.strength ?: 0.6f).coerceIn(0.1f, 2f))
    }
    var markers by remember(source.id) { mutableStateOf(firstLink?.markers ?: true) }
    var analysis by remember(source.id) { mutableStateOf<BeatAnalysis?>(null) }
    var error by remember(source.id) { mutableStateOf<String?>(null) }
    val noSoundText = stringResource(R.string.menu_beats_not_found)
    val audioKey = remember(source.node) { beatAudioKey(source) }
    LaunchedEffect(audioKey) {
        analysis = null
        error = null
        val result = runCatching { analyzeLayerBeats(context, state.scene, source, bands = true) }
        (result.exceptionOrNull() as? CancellationException)?.let { throw it }
        analysis = result.getOrNull()
        if (result.isFailure) error = noSoundText
    }
    val pickKey = listOf(analysis, mode, band, sensitivity)
    var picked by remember(source.id) { mutableStateOf<Pair<List<Any?>, List<BeatHit>>?>(null) }
    LaunchedEffect(pickKey) {
        val ready = analysis
        if (ready == null) {
            picked = null
            return@LaunchedEffect
        }
        if (picked != null) delay(120)
        val chosen = withContext(Dispatchers.Default) { ready.pick(bands[band], modes[mode], sensitivity) }
        picked = pickKey to chosen
    }
    val hits = picked?.second.orEmpty()
    val propLabels = listOf(
        stringResource(R.string.panel_size),
        stringResource(R.string.beat_prop_shake),
        stringResource(R.string.a11y_tab_rotate),
        stringResource(R.string.beat_prop_flash),
    )
    val status = when {
        error != null -> ""
        analysis == null || picked == null -> stringResource(R.string.beat_reading)
        hits.isEmpty() -> stringResource(R.string.beat_none)
        analysis!!.bpm >= 40.0 -> stringResource(R.string.beat_bpm_count, analysis!!.bpm.roundToInt().toString(), hits.size.toString())
        else -> stringResource(R.string.beat_found, hits.size.toString())
    }
    BeatSheetShell(onClose, content = {
        BeatSheetHeader(
            title = stringResource(R.string.beat_link),
            subtitle = source.shownName(),
            status = status,
            onClose = onClose,
        )
        Spacer(Modifier.height(12.dp))
        BeatWaveformPreview(analysis, hits, error, height = 58.dp)
        if (links.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.beat_linked), color = Am.OnDarkDim, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                if (links.size > 1) {
                    Text(
                        stringResource(R.string.beat_unlink_all),
                        Modifier.clickable { state.unlinkAllBeatLinks(source.id) },
                        color = Am.Accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (record in links) {
                    val name = candidates.firstOrNull { it.id == record.targetId }?.shownName() ?: "#${record.targetId}"
                    val propIdx = properties.indexOf(record.property).coerceAtLeast(0)
                    BeatTagPill("$name · ${propLabels[propIdx]}  ×", selected = true) {
                        state.unlinkBeatLink(source.id, record)
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(stringResource(R.string.beat_target), color = Am.OnDarkDim, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(6.dp))
        val targetRow = rememberLazyListState(candidates.indexOfFirst { it.id == target?.id }.coerceAtLeast(0))
        LazyRow(Modifier.fillMaxWidth(), state = targetRow, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(candidates) { layer ->
                BeatTagPill(layer.shownName(), selected = layer.id == target?.id) { targetId = layer.id }
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(stringResource(R.string.beat_property), color = Am.OnDarkDim, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(6.dp))
        BeatSegmentedRow(propLabels, selected = property, onSelect = { property = it })
        Spacer(Modifier.height(12.dp))
        Text(stringResource(R.string.beat_mode), color = Am.OnDarkDim, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(6.dp))
        BeatSegmentedRow(
            labels = listOf(stringResource(R.string.beat_mode_beats), stringResource(R.string.beat_mode_hits)),
            selected = mode,
            onSelect = { mode = it },
        )
        Spacer(Modifier.height(12.dp))
        Text(stringResource(R.string.beat_band), color = Am.OnDarkDim, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(6.dp))
        BeatSegmentedRow(
            labels = listOf(
                stringResource(R.string.font_source_all),
                stringResource(R.string.beat_bass),
                stringResource(R.string.beat_mid),
                stringResource(R.string.beat_high),
            ),
            selected = band,
            onSelect = { band = it },
        )
        Spacer(Modifier.height(12.dp))
        BeatSliderRow(
            label = stringResource(R.string.beat_sensitivity),
            valueText = "${(sensitivity * 100).roundToInt()}%",
            value = sensitivity,
            onChange = { sensitivity = it },
        )
        Spacer(Modifier.height(8.dp))
        BeatSliderRow(
            label = stringResource(R.string.beat_strength),
            valueText = "${(strength * 100).roundToInt()}%",
            value = ((strength - 0.1f) / 1.9f).coerceIn(0f, 1f),
            onChange = { strength = 0.1f + it * 1.9f },
        )
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(Am.Field)
                .clickable { markers = !markers }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.beat_markers), color = Am.OnDark, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            PanelSwitch(markers) { markers = it }
        }
    }, footer = {
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Action(stringResource(R.string.cancel), Modifier.weight(1f), onClick = onClose)
            Action(
                label = stringResource(R.string.apply),
                modifier = Modifier.weight(1.4f),
                primary = true,
                enabled = target != null && analysis != null && picked?.first == pickKey && hits.isNotEmpty(),
            ) {
                val chosen = target ?: return@Action
                state.applyBeatLinkHits(
                    sourceId = source.id,
                    targetId = chosen.id,
                    hits = hits,
                    band = bands[band],
                    mode = modes[mode],
                    sensitivity = sensitivity,
                    property = properties[property],
                    strength = strength,
                    markers = markers,
                )
                onClose()
            }
        }
    })
}

@Composable
private fun BeatTagPill(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .height(34.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) Am.Accent else Am.Field)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        Alignment.Center,
    ) {
        Text(
            label,
            color = if (selected) Color.White else Am.OnDarkDim,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
