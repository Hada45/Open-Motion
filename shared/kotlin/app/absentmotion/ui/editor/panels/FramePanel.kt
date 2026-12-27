package app.absentmotion.ui.editor.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.withPickedFrame
import app.absentmotion.editor.withPickedLabel
import app.absentmotion.model.FrameRef
import app.absentmotion.model.LabelPlay
import app.absentmotion.model.Layer
import app.absentmotion.model.frameCount
import app.absentmotion.model.frameLabels
import app.absentmotion.model.pickedLabel
import app.absentmotion.model.shownFrame
import app.absentmotion.ui.editor.DrawingIcons
import app.absentmotion.ui.editor.FrameThumbnail
import app.absentmotion.ui.theme.Am
import kotlin.math.roundToInt
import app.absentmotion.ui.HoldName

@Composable
internal fun FramePanel(state: EditorState, layer: Layer, modifier: Modifier = Modifier) {
    val scene = layer.nested ?: return
    val count = scene.frameCount
    val picking = layer.element(FrameRef) != null
    val now = state.sampleMs.toDouble()
    val shown = layer.shownFrame(now, state.scene.fps)
    val playing = layer.pickedLabel(now)
    val labels = remember(scene.node) { scene.frameLabels }
    val label = stringResource(R.string.layer_tool_frame)
    fun pick(frame: Int) = state.editSelected { it.withPickedFrame(Math.floorMod(frame, count)) }
    BoxWithConstraints(modifier) {
        val strip = minOf(150.px, maxHeight - 113.px - 80.px)
        val room = maxHeight >= 113.px + 80.px + 100.px
        val rows = maxHeight >= 113.px + 100.px + strip + 130.px
        Column(Modifier.fillMaxSize(), Arrangement.spacedBy(28.px, Alignment.CenterVertically), Alignment.CenterHorizontally) {
            Row(Modifier.padding(horizontal = 40.px), Arrangement.spacedBy(17.px, Alignment.CenterHorizontally), Alignment.CenterVertically) {
                Step(DrawingIcons.Prev, stringResource(R.string.draw_previous_frame)) { pick(shown - 1) }
                Box(
                    Modifier.width(300.px).height(113.px).clip(PanelShape).background(Am.Well)
                        .typeOnDoubleTap { state.askNumber(label, (shown + 1).toFloat(), "", 1f, count.toFloat()) { pick(it.roundToInt() - 1) } },
                    Alignment.Center,
                ) { Text("${shown + 1} / $count", color = if (picking) Am.OnDark else Am.OnDarkDim, fontSize = 15.5.sp, maxLines = 1, softWrap = false) }
                Step(DrawingIcons.Next, stringResource(R.string.draw_next_frame)) { pick(shown + 1) }
                if (picking) Box(
                    Modifier.height(113.px).clip(PanelShape).background(Am.Button).clickable { state.editSelected { it.copy(node = it.node.withChild("frame", null)) } }
                        .padding(horizontal = 34.px),
                    Alignment.Center,
                ) { Text(stringResource(R.string.group_retime_off), color = Am.OnDark, maxLines = 1, softWrap = false, autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(9.sp, 14.sp, 0.5.sp)) }
            }
            if (room) FrameStrip(state, layer, count, shown, strip, ::pick)
            if (rows) {
                if (labels.isEmpty()) Text(stringResource(R.string.frame_labels_hint), Modifier.padding(horizontal = 40.px), color = Am.OnDarkDim, fontSize = 12.sp, maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                else Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 40.px), Arrangement.spacedBy(14.px, Alignment.CenterHorizontally), Alignment.CenterVertically) {
                    val play = playing?.play ?: LabelPlay.Loop
                    labels.forEach { part -> Part(part.name, playing?.from == part.from) { state.editSelected { it.withPickedLabel(part.from, play) } } }
                    if (playing != null) listOf(LabelPlay.Loop to R.string.frame_label_loop, LabelPlay.Once to R.string.frame_label_once).forEach { (way, name) ->
                        Part(stringResource(name), play == way) { state.editSelected { it.withPickedLabel(playing.from, way) } }
                    }
                }
            }
        }
    }
}

@Composable
private fun FrameStrip(state: EditorState, layer: Layer, count: Int, shown: Int, size: Dp, pick: (Int) -> Unit) {
    val list = rememberLazyListState((shown - 2).coerceAtLeast(0))
    LaunchedEffect(shown) { if (list.layoutInfo.visibleItemsInfo.none { it.index == shown }) list.scrollToItem((shown - 2).coerceAtLeast(0)) }
    LazyRow(Modifier.fillMaxWidth().height(size), list, contentPadding = PaddingValues(horizontal = 40.px), horizontalArrangement = Arrangement.spacedBy(10.px)) {
        items(count, key = { it }) { frame ->
            Box(
                Modifier.size(size).clip(PanelShape).background(Am.Well).then(if (frame == shown) Modifier.border(2.dp, Am.Accent, PanelShape) else Modifier).clickable { pick(frame) },
            ) {
                FrameThumbnail(layer, frame, state.engine, Modifier.fillMaxSize().padding(8.px))
                Text("${frame + 1}", Modifier.align(Alignment.BottomEnd).padding(horizontal = 8.px, vertical = 2.px), color = Am.OnDark, fontSize = 9.sp, style = TextStyle(shadow = Shadow(androidx.compose.ui.graphics.Color.Black, blurRadius = 6f)))
            }
        }
    }
}

@Composable
private fun Part(name: String, chosen: Boolean, onClick: () -> Unit) {
    Box(Modifier.height(90.px).clip(PanelShape).background(if (chosen) Am.Accent else Am.Button).clickable(onClick = onClick).padding(horizontal = 30.px), Alignment.Center) {
        Text(name, color = if (chosen) Am.OnAccent else Am.OnDark, fontSize = 13.sp, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun Step(icon: ImageVector, description: String, onClick: () -> Unit) {
    Box(Modifier.width(113.px).height(113.px).clip(PanelShape).background(Am.Button).clickable(onClick = onClick), Alignment.Center) {
        PanelIcon(icon, Am.OnDark, description = description)
        HoldName(description)
    }
}
