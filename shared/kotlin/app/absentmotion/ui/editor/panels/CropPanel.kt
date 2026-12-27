package app.absentmotion.ui.editor.panels

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.editor.EditorPanel
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.KeyTarget
import app.absentmotion.editor.KeypadField
import app.absentmotion.editor.KeypadRequest
import app.absentmotion.editor.applyRealCrop
import app.absentmotion.editor.canRealCrop
import app.absentmotion.editor.deleteCropKeyframes
import app.absentmotion.editor.hasCropKeyframes
import app.absentmotion.editor.closeRealCrop
import app.absentmotion.editor.discardUntouchedAddedCrop
import app.absentmotion.editor.resetRealCrop
import app.absentmotion.editor.setCrop
import app.absentmotion.editor.stepBack
import app.absentmotion.editor.toggleCropKeyframes
import app.absentmotion.editor.uncropped
import app.absentmotion.model.CROP_ID
import app.absentmotion.model.CropBox
import app.absentmotion.model.CropSides
import app.absentmotion.model.PropRef
import app.absentmotion.model.cropBox
import app.absentmotion.model.cropIndex
import app.absentmotion.model.cropRatio
import app.absentmotion.model.mediaCrop
import app.absentmotion.model.onCropKeyframe
import app.absentmotion.ui.HoldName
import app.absentmotion.ui.editor.DimAlpha
import app.absentmotion.ui.editor.PanelHeight
import app.absentmotion.ui.editor.PanelIcons
import app.absentmotion.ui.editor.RecordingKeyframeButton
import app.absentmotion.ui.editor.deskSp
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.animatedColor
import kotlinx.coroutines.launch

internal val CropAspects = listOf(null to "", 1f to "1:1", 4f / 5f to "4:5", 3f / 4f to "3:4", 16f / 9f to "16:9", 9f / 16f to "9:16")

private const val CropPageSnapMs = 120
private val CropPageEdge = 28.dp
private val CropPageShade = Color.Black.copy(alpha = 0.15f)

@Composable
internal fun CropPanel(state: EditorState, modifier: Modifier) {
    val layer = state.selected ?: return
    val index = layer.cropIndex
    val pager = rememberPagerState(state.cropPage.coerceIn(0, 1)) { 2 }
    LaunchedEffect(pager) {
        snapshotFlow { pager.currentPage }.collect { page ->
            if (state.cropPage != page) {
                state.cropPage = page
                state.cropAspect = null
            }
        }
    }
    LaunchedEffect(state.cropPage) {
        val target = state.cropPage.coerceIn(0, 1)
        if (pager.currentPage != target) pager.animateScrollToPage(target)
    }
    LaunchedEffect(index, state.cropPage) { if (state.cropPage == 0 && index < 0) state.panel = EditorPanel.Tools }
    if (state.cropPage == 0 && index < 0) return
    val catalog by state.engine.effects.collectAsState()
    val labels = catalog.find(CROP_ID)?.params?.associate { it.id to it.label }.orEmpty()
    val scope = rememberCoroutineScope()
    val fitJob = remember { arrayOfNulls<kotlinx.coroutines.Job>(1) }
    val playing = state.playing
    val page = pager.currentPage
    val change = remember(layer.id, index) { if (index >= 0) uncropped(layer.id, index) else null }
    SideEffect {
        state.keyTarget = if (page == 0 && index >= 0) KeyTarget(PropRef.effect(index, "left"), "0.000000") else null
        state.previewChange = if (playing || page != 0 || index < 0) null else change
    }
    DisposableEffect(Unit) {
        onDispose {
            fitJob[0]?.cancel()
            fitJob[0] = null
            state.previewChange = null
            state.keyTarget = null
            if (state.panel != EditorPanel.Crop && state.cropPage == 1) state.discardUntouchedAddedCrop()
        }
    }
    fun fitAspect(ratio: Float?, onBox: (CropBox) -> Unit) {
        fitJob[0]?.cancel()
        fitJob[0] = null
        state.cropAspect = ratio
        if (ratio == null) return
        val id = layer.id
        val p = page
        fitJob[0] = scope.launch {
            val q = state.engine.layerQuad(id, state.timeMs) ?: return@launch
            if (state.selectedId != id || state.cropAspect != ratio || state.cropPage != p) return@launch
            val w = kotlin.math.hypot(q[2] - q[0], q[3] - q[1])
            val h = kotlin.math.hypot(q[6] - q[0], q[7] - q[1])
            onBox(CropBox.fit(cropRatio(ratio, w, h)))
        }
    }
    fun openKeypad(box: CropBox, active: Int, onBox: (CropBox) -> Unit) {
        val shown = List(4) { kotlin.math.round(box.side(it) * 1000f) / 10f }
        state.keypad = KeypadRequest(CropSides.mapIndexed { i, side -> KeypadField(labels[side] ?: side, shown[i], "%", 0f, 100f) }, active) { next ->
            onBox(box.typed(next.withIndex().filter { (i, v) -> v != shown[i] }.associate { (i, v) -> i to v / 100f }))
        }
    }
    val pageNames = listOf(stringResource(R.string.a11y_crop_page_effect), stringResource(R.string.a11y_crop_page_real))
    Row(modifier.background(Am.Panel)) {
        Column(Modifier.width(168.px).heightIn(max = PanelHeight).fillMaxHeight()) {
            SideButton(PanelIcons.Back, stringResource(R.string.topbar_back), Modifier.weight(1f)) { state.stepBack() }
            if (page == 0 && index >= 0) {
                val keyed = layer.onCropKeyframe(index)
                RecordingKeyframeButton(state, Modifier.weight(1f).fillMaxWidth(), canDeleteAll = state.hasCropKeyframes, onDeleteAll = { state.deleteCropKeyframes() }, onClick = { state.toggleCropKeyframes() }) {
                    val description = stringResource(if (keyed) R.string.a11y_remove_keyframe else R.string.a11y_add_keyframe)
                    PanelIcon(if (keyed) PanelIcons.KeyframeRemove else PanelIcons.Keyframe, Am.OnDark, description = description)
                    HoldName(description)
                }
            } else {
                Spacer(Modifier.weight(1f))
            }
            Spacer(Modifier.weight(2f))
        }
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Column(Modifier.weight(1f).fillMaxHeight().background(Am.PanelInset)) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    HorizontalPager(
                        pager,
                        Modifier.fillMaxSize(),
                        flingBehavior = PagerDefaults.flingBehavior(pager, snapAnimationSpec = tween(CropPageSnapMs, easing = FastOutSlowInEasing)),
                    ) { p ->
                        if (p == 0) {
                            val box = layer.cropBox(index)
                            CropPageContent(
                                aspect = state.cropAspect,
                                box = box,
                                labels = labels,
                                onAspect = { r -> fitAspect(r) { state.setCrop(it) } },
                                onKeypad = { i -> openKeypad(box, i) { state.setCrop(it) } },
                                resetEnabled = true,
                                onReset = { state.cropAspect = null; state.setCrop(CropBox()) },
                                actionLabel = stringResource(R.string.done),
                                onAction = { state.panel = EditorPanel.Tools },
                            )
                        } else if (!layer.canRealCrop) {
                            Box(Modifier.fillMaxSize().padding(horizontal = 16.dp), Alignment.Center) {
                                Text(
                                    stringResource(R.string.crop_real_unavailable),
                                    color = PanelCaption,
                                    fontSize = 13.sp,
                                    lineHeight = 17.sp,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        } else {
                            val box = state.realCropBox
                            val hasPending = box.left > 0f || box.top > 0f || box.right > 0f || box.bottom > 0f
                            CropPageContent(
                                aspect = state.cropAspect,
                                box = box,
                                labels = labels,
                                onAspect = { r -> fitAspect(r) { state.realCropBox = it } },
                                onKeypad = { i -> openKeypad(box, i) { state.realCropBox = it } },
                                resetEnabled = layer.mediaCrop != null || hasPending,
                                onReset = { state.resetRealCrop() },
                                actionLabel = stringResource(if (hasPending) R.string.apply else R.string.done),
                                onAction = {
                                    if (hasPending) {
                                        state.applyRealCrop(box)
                                        state.panel = EditorPanel.Tools
                                    } else {
                                        state.closeRealCrop()
                                    }
                                },
                            )
                        }
                    }
                    val at = { pager.currentPage + pager.currentPageOffsetFraction }
                    Box(
                        Modifier.align(Alignment.TopStart).width(CropPageEdge).fillMaxHeight()
                            .graphicsLayer { alpha = at().coerceIn(0f, 1f) }
                            .background(Brush.horizontalGradient(listOf(CropPageShade, Color.Transparent))),
                    )
                    Box(
                        Modifier.align(Alignment.TopEnd).width(CropPageEdge).fillMaxHeight()
                            .graphicsLayer { alpha = (1f - at()).coerceIn(0f, 1f) }
                            .background(Brush.horizontalGradient(listOf(Color.Transparent, CropPageShade))),
                    )
                }
                Row(Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 6.dp), Arrangement.Center) {
                    repeat(2) { i ->
                        Box(
                            Modifier.padding(horizontal = 4.dp)
                                .semantics { contentDescription = pageNames[i]; selected = pager.currentPage == i }
                                .clickable(role = Role.Tab) { scope.launch { pager.animateScrollToPage(i) } }
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                        ) {
                            Box(
                                Modifier.size(6.dp).clip(CircleShape)
                                    .background(animatedColor(if (pager.currentPage == i) Am.OnDark else Am.OnDarkDim.copy(alpha = 0.4f))),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CropPageContent(
    aspect: Float?,
    box: CropBox,
    labels: Map<String, String>,
    onAspect: (Float?) -> Unit,
    onKeypad: (Int) -> Unit,
    resetEnabled: Boolean,
    onReset: () -> Unit,
    actionLabel: String,
    onAction: () -> Unit,
) {
    Column(
        Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 4.dp),
        Arrangement.SpaceBetween,
    ) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) {
            val free = stringResource(R.string.crop_free)
            for ((ratio, name) in CropAspects) {
                val label = name.ifEmpty { free }
                val chosen = aspect == ratio
                val description = if (ratio == null) free else stringResource(R.string.a11y_crop_ratio, name)
                Box(
                    Modifier.height(44.dp).widthIn(min = 52.dp).clip(PanelShape).background(if (chosen) PanelDark else Am.Field)
                        .semantics { contentDescription = description; selected = chosen }
                        .clickable(role = Role.RadioButton) { onAspect(ratio) }.padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(label, color = if (chosen) Am.Accent else Am.OnDark, fontSize = 14.sp, maxLines = 1) }
            }
        }
        Row(Modifier.fillMaxWidth().height(48.dp), Arrangement.spacedBy(6.dp)) {
            CropSides.forEachIndexed { i, side ->
                val label = labels[side] ?: side
                val value = formatFixed(box.side(i) * 100f, 1) + "%"
                Column(
                    Modifier.weight(1f).fillMaxHeight().clip(PanelShape).background(Am.Field)
                        .semantics(mergeDescendants = true) { contentDescription = "$label $value" }.typeOnDoubleTap { onKeypad(i) },
                    Arrangement.Center, Alignment.CenterHorizontally,
                ) {
                    Text(label, color = PanelCaption, fontSize = deskSp(11f), maxLines = 1)
                    Text(value, color = Am.OnDark, fontSize = 15.sp, maxLines = 1)
                }
            }
        }
        Row(Modifier.fillMaxWidth().height(44.dp), Arrangement.spacedBy(6.dp)) {
            CropButton(stringResource(R.string.crop_reset), Modifier.weight(1f), enabled = resetEnabled, onClick = onReset)
            CropButton(actionLabel, Modifier.weight(1f), onClick = onAction)
        }
    }
}

@Composable
private fun SideButton(icon: androidx.compose.ui.graphics.vector.ImageVector, description: String, modifier: Modifier, onClick: () -> Unit) {
    Box(modifier.fillMaxWidth().clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        PanelIcon(icon, Am.OnDark, description = description)
        HoldName(description)
    }
}

@Composable
private fun CropButton(text: String, modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        modifier.fillMaxHeight().alpha(if (enabled) 1f else DimAlpha).clip(PanelShape).background(Am.Button)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = Am.OnDark, fontSize = 14.sp, maxLines = 1)
    }
}
