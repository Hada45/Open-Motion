package app.absentmotion.ui.editor.effects

import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.effects.EffectCatalog
import app.absentmotion.effects.EffectDefinition
import app.absentmotion.effects.EffectPreset
import app.absentmotion.platform.BitmapFactory
import app.absentmotion.platform.EffectMovie
import app.absentmotion.platform.EffectPicture
import app.absentmotion.ui.editor.FavouriteStar
import app.absentmotion.ui.editor.deskVerticalScroll
import app.absentmotion.ui.export.ExportIcons
import app.absentmotion.ui.home.BigButton
import app.absentmotion.ui.theme.Am
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val SimilarEffects = 12

internal fun EffectDefinition.settingNames(): List<String> = params.filter { it.showWhen == null }.map { it.label }.filter { it.isNotBlank() }.distinct()

internal fun EffectCatalog.similar(effect: EffectDefinition): List<EffectDefinition> {
    val all = effect.category?.let(::listed).orEmpty().filter { it.available }
    val at = all.indexOfFirst { it.id == effect.id && it.shortcut == effect.shortcut }
    return (all.drop(at + 1) + all.take(maxOf(at, 0))).take(SimilarEffects)
}

@Composable
internal fun EffectPage(
    catalog: EffectCatalog, effect: EffectDefinition, usable: Boolean, adds: Boolean, starred: Boolean, onStar: () -> Unit,
    presetStarred: (EffectPreset) -> Boolean, onPresetStar: (EffectPreset) -> Unit, onHelp: () -> Unit, onAdd: (EffectPreset?) -> Unit, onOpen: (EffectDefinition) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize().background(Am.Field).pointerInput(Unit) {}) {
        val wide = maxWidth - 32.dp
        val presets = adds && effect.presets.isNotEmpty()
        val tall = minOf(wide, maxHeight * if (presets) 0.4f else 0.5f)
        val scroll = rememberScrollState()
        Column(Modifier.fillMaxSize()) {
            Column(Modifier.weight(1f).deskVerticalScroll(scroll)) {
                Box(Modifier.sinkUnder(scroll, Am.Field).padding(start = 16.dp, end = 16.dp, top = 4.dp).fillMaxWidth().height(tall).clip(RoundedCornerShape(18.dp)).background(Am.PanelInset), Alignment.Center) {
                    EffectShow(catalog, effect, Modifier.requiredSize(wide))
                }
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(effect.name, Modifier.weight(1f), color = Am.OnDark, fontSize = 26.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (adds) FavouriteStar(starred, onStar, stringResource(R.string.effectbrowser_favorite), Modifier.size(48.dp), starSize = 26.dp)
                }
                if (effect.description.isNotBlank()) Text(effect.description, Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp), color = Am.OnDark.copy(alpha = 0.82f), fontSize = 15.sp, lineHeight = 21.sp)
                if (!presets) SettingNames(effect)
                if (!effect.isAdded) Row(
                    Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp).fillMaxWidth().height(48.dp).clip(RoundedCornerShape(12.dp)).background(Am.PanelInset).clickable(onClick = onHelp).padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(ExportIcons.Help, null, Modifier.size(22.dp), tint = Am.OnDark)
                    Text(stringResource(R.string.effect_help), Modifier.weight(1f).padding(horizontal = 12.dp), color = Am.OnDark, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Icon(ExportIcons.ChevronRight, null, Modifier.size(18.dp), tint = Am.OnDarkDim)
                }
                if (presets) {
                    PageTitle(stringResource(R.string.presets))
                    Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Am.PanelInset)) {
                        effect.presets.forEach { preset ->
                            Row(Modifier.fillMaxWidth().height(72.dp), verticalAlignment = Alignment.CenterVertically) {
                                Row(Modifier.weight(1f).fillMaxHeight().alpha(if (usable) 1f else 0.35f).clickable(enabled = usable) { onAdd(preset) }.padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Thumbnail(catalog, effect.thumbnail(preset), Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)))
                                    Text(preset.name, Modifier.weight(1f).padding(start = 12.dp), color = Am.OnDark, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                FavouriteStar(presetStarred(preset), { onPresetStar(preset) }, stringResource(R.string.effectbrowser_favorite_preset), Modifier.size(48.dp))
                            }
                        }
                    }
                }
                if (presets) SettingNames(effect)
                val similar = remember(catalog, effect) { if (adds) catalog.similar(effect) else emptyList() }
                if (similar.isNotEmpty()) {
                    PageTitle(catalog.categories.firstOrNull { it.first == effect.category }?.second.orEmpty())
                    LazyRow(contentPadding = PaddingValues(horizontal = 11.dp)) {
                        items(similar) { EffectTile(catalog, it, 104f, { onOpen(it) }, { onOpen(it) }, false, recommended = true) }
                    }
                }
                Box(Modifier.height(16.dp))
            }
            if (adds) BigButton(stringResource(R.string.standard_settings), Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), enabled = usable) { onAdd(null) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingNames(effect: EffectDefinition) {
    val names = remember(effect) { effect.settingNames() }
    if (names.isNotEmpty()) FlowRow(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp), Arrangement.spacedBy(6.dp), Arrangement.spacedBy(6.dp), maxLines = 2) {
        names.forEach { Text(it, Modifier.clip(RoundedCornerShape(8.dp)).background(Am.PanelInset).padding(horizontal = 10.dp, vertical = 5.dp), color = Am.OnDarkDim, fontSize = 12.sp, lineHeight = 14.sp, maxLines = 1) }
    }
}

private fun Modifier.sinkUnder(scroll: ScrollState, ground: Color) = graphicsLayer { translationY = scroll.value * 0.5f }.drawWithContent {
    drawContent()
    val up = scroll.value.toFloat()
    if (up > 0f) drawRect(Brush.verticalGradient(listOf(ground.copy(alpha = 0f), ground), size.height - up * 1.2f, size.height - up * 0.2f))
}

@Composable
private fun PageTitle(text: String) = Text(text, Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 8.dp), color = Am.OnDark, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)

@Composable
private fun EffectShow(catalog: EffectCatalog, effect: EffectDefinition, modifier: Modifier) {
    val still by produceState<ImageBitmap?>(null, catalog, effect.hero) {
        value = withContext(Dispatchers.IO) { catalog.bytes(effect.hero)?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }.getOrNull() } }
    }
    var moving by remember(effect.loop) { mutableStateOf(false) }
    Box(modifier) {
        if (!moving) still?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } ?: EffectPicture(catalog, effect.thumbnail, ContentScale.Crop)
        effect.loop?.let { EffectMovie(catalog, it, Modifier.fillMaxSize()) { moving = true } }
    }
}
