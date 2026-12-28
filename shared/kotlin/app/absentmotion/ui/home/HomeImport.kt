package app.absentmotion.ui.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import app.absentmotion.ui.theme.Motion
import app.absentmotion.ui.theme.keepsWords
import app.absentmotion.ui.theme.windowFadeIn
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.i18n.UiText
import app.absentmotion.i18n.text
import app.absentmotion.platform.Uri
import app.absentmotion.ui.theme.Am
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal val HomeProjectFileTypes = arrayOf("text/xml", "application/xml", "application/zip", "application/octet-stream", "image/vnd.adobe.photoshop", "image/x-photoshop", "application/json")

@Composable
internal fun HomeImportRow(assets: Boolean, onClick: (() -> Unit)?, modifier: Modifier = Modifier, onLink: (() -> Unit)? = null, vibrate: Boolean = true) {
    val link = onLink?.takeIf { !assets }
    val fileLabel = stringResource(if (assets) R.string.home_import_asset_row else R.string.home_import_project_row).replace("(XML, .absproj)", if (importLines() > 2) "(XML,".keptLeftToRight() + "\n" + ".absproj)".keptLeftToRight() else "(XML, .absproj)".keptLeftToRight())
    val linkLabel = stringResource(R.string.home_import_link_row)
    androidx.compose.foundation.layout.BoxWithConstraints(modifier.fillMaxWidth()) {
        val labels = listOfNotNull(fileLabel.takeIf { onClick != null }, linkLabel.takeIf { link != null })
        val size = importTextSize(labels, (if (labels.size == 2) (maxWidth - 8.dp) / 2 else maxWidth) - 88.dp)
        Row(Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (onClick != null) HomeImportButton(HomeIcons.ImportFile, fileLabel, size, Modifier.weight(1f), onClick = onClick)
            if (link != null) LinkImportButton(size, Modifier.weight(1f), vibrate, link)
        }
    }
}

@Composable
private fun importStyle() = androidx.compose.material3.LocalTextStyle.current.merge(androidx.compose.ui.text.TextStyle(fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium))

@Composable
private fun importLines() = if (androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.3f) 4 else 2

@Composable
internal fun importTextSize(labels: List<String>, width: androidx.compose.ui.unit.Dp, style: androidx.compose.ui.text.TextStyle = importStyle(), most: Float = 14f, least: Float = 9f * (1.5f / androidx.compose.ui.platform.LocalDensity.current.fontScale).coerceAtMost(1f)): androidx.compose.ui.unit.TextUnit {
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val density = androidx.compose.ui.platform.LocalDensity.current
    val lines = importLines()
    return remember(labels, width, style, density, most, least) {
        val room = androidx.compose.ui.unit.Constraints(maxWidth = with(density) { width.roundToPx() }.coerceAtLeast(0))
        generateSequence(most) { it - 0.5f }.first { size ->
            size <= least || labels.all { label -> measurer.measure(label, style.copy(fontSize = size.sp), maxLines = lines, constraints = room).let { !it.hasVisualOverflow && it.keepsWords() } }
        }.sp
    }
}

class NativeMenuItem(val title: String, val symbol: String, val pick: () -> Unit, val children: List<NativeMenuItem> = emptyList())

object NativeMenu {
    var overlay: (@Composable (Modifier, String, List<NativeMenuItem>) -> Unit)? = null
}

internal object ProjectLinkStart {
    var pictures: List<Uri> = emptyList()
    var text: String? = null
    var resolverMode: app.absentmotion.library.AlightResolverMode = app.absentmotion.library.AlightResolverMode.Auto

    fun takePictures(): List<Uri> = pictures.also { pictures = emptyList() }
    fun takeText(): String? = text.also { text = null }
    fun takeResolverMode(): app.absentmotion.library.AlightResolverMode =
        resolverMode.also { resolverMode = app.absentmotion.library.AlightResolverMode.Auto }
}

private enum class LinkMenu { None, Main, ScanFrom }

@Suppress("DEPRECATION")
@Composable
private fun LinkImportButton(size: androidx.compose.ui.unit.TextUnit, modifier: Modifier, vibrate: Boolean, onLink: () -> Unit) {
    val context = app.absentmotion.platform.LocalContext.current
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    var menu by remember { mutableStateOf(LinkMenu.None) }
    val pick = remember { HoldPick() }
    var camera by remember { mutableStateOf(false) }
    val desktop = app.absentmotion.platform.PlatformFeatures.desktop
    val pickers = rememberQrPicturePickers { uris ->
        ProjectLinkStart.pictures = uris
        onLink()
    }
    val paste = {
        val picture = app.absentmotion.platform.clipboardPicture(context)
        if (picture != null) ProjectLinkStart.pictures = listOf(picture) else ProjectLinkStart.text = app.absentmotion.library.alightLinkIn(clipboard.getText()?.text.orEmpty())
        onLink()
    }
    val cloudflareImport = {
        ProjectLinkStart.resolverMode = app.absentmotion.library.AlightResolverMode.Official
        ProjectLinkStart.text = app.absentmotion.library.alightLinkIn(clipboard.getText()?.text.orEmpty())
        onLink()
    }
    val scanFrom = { menu = LinkMenu.ScanFrom }
    val scanImage = { pickers.files() }
    val scanCamera = {
        val photo = app.absentmotion.platform.takeQrPhoto { uri -> ProjectLinkStart.pictures = listOf(uri); onLink() }
        if (!photo) camera = true
    }
    val fromDevice = {
        if (desktop) DeviceSend.showCode(context, null) else DeviceSend.scan(context, null)
    }
    val withCamera = app.absentmotion.platform.PlatformFeatures.camera && !desktop
    val withDeviceSend = app.absentmotion.platform.PlatformFeatures.deviceSend
    val items = if (desktop) {
        listOfNotNull(
            NativeMenuItem(stringResource(R.string.project_link_paste), "doc.on.clipboard", paste),
            NativeMenuItem("Impor via Cloudflare", "link", cloudflareImport),
            NativeMenuItem(stringResource(R.string.project_link_scan_image), "photo", scanImage),
            NativeMenuItem(stringResource(R.string.project_link_import_from_phone), "iphone", fromDevice).takeIf { withDeviceSend },
        )
    } else {
        listOfNotNull(
            NativeMenuItem(stringResource(R.string.project_link_paste), "doc.on.clipboard", paste),
            NativeMenuItem("Impor via Cloudflare", "link", cloudflareImport),
            NativeMenuItem(stringResource(R.string.project_link_scan_from), "photo", scanFrom, listOf(
                NativeMenuItem(stringResource(R.string.project_link_qr_gallery), "photo.on.rectangle", { pickers.gallery() }),
                NativeMenuItem(stringResource(R.string.project_link_qr_files), "folder", { pickers.files() }),
            )),
            NativeMenuItem(stringResource(R.string.project_link_scan_camera), "qrcode.viewfinder", scanCamera).takeIf { withCamera },
            NativeMenuItem(stringResource(R.string.project_link_import_from_pc), "desktopcomputer", fromDevice).takeIf { withDeviceSend },
            NativeMenuItem(stringResource(R.string.live_edit_computer), "desktopcomputer", { app.absentmotion.ui.editor.LiveLinkPhone.open() }).takeIf { withDeviceSend },
        )
    }
    Box(modifier.fillMaxHeight()) {
        HomeImportButton(HomeIcons.Link, stringResource(R.string.home_import_link_row), size, Modifier.fillMaxSize(), Modifier.holdToPick(pick, vibrate) { menu = LinkMenu.Main }) { menu = LinkMenu.Main }
        NativeMenu.overlay?.invoke(Modifier.matchParentSize(), stringResource(R.string.home_import_link_row), items)
        Box(Modifier.align(Alignment.BottomEnd)) {
            RefMenu(menu != LinkMenu.None, { menu = LinkMenu.None }, Am.Card, RoundedCornerShape(18.dp), Modifier.width(260.dp).padding(vertical = 6.dp)) {
                AnimatedContent(menu, transitionSpec = { fadeIn(Motion.fast()) togetherWith fadeOut(Motion.fast()) }, label = "linkMenu") { active ->
                    when (active) {
                        LinkMenu.ScanFrom -> Column {
                            LinkMenuRow(stringResource(R.string.project_link_qr_gallery), HomeIcons.Picture, pick) { menu = LinkMenu.None; pickers.gallery() }
                            LinkMenuRow(stringResource(R.string.project_link_qr_files), HomeIcons.Folder, pick) { menu = LinkMenu.None; pickers.files() }
                        }
                        else -> Column {
                            LinkMenuRow(stringResource(R.string.project_link_paste), app.absentmotion.ui.editor.ChromeIcons.Paste, pick) { menu = LinkMenu.None; paste() }
                            LinkMenuRow("Impor via Cloudflare", HomeIcons.Link, pick) { menu = LinkMenu.None; cloudflareImport() }
                            if (desktop) {
                                LinkMenuRow(stringResource(R.string.project_link_scan_image), HomeIcons.Picture, pick) { menu = LinkMenu.None; scanImage() }
                                if (withDeviceSend) LinkMenuRow(stringResource(R.string.project_link_import_from_phone), HomeIcons.Devices, pick) { menu = LinkMenu.None; fromDevice() }
                            } else {
                                LinkMenuRow(stringResource(R.string.project_link_scan_from), HomeIcons.Picture, pick) { scanFrom() }
                                if (withCamera) LinkMenuRow(stringResource(R.string.project_link_scan_camera), HomeIcons.QrScan, pick) { menu = LinkMenu.None; scanCamera() }
                                if (withDeviceSend) LinkMenuRow(stringResource(R.string.project_link_import_from_pc), HomeIcons.Devices, pick) { menu = LinkMenu.None; fromDevice() }
                                if (withDeviceSend) LinkMenuRow(stringResource(R.string.live_edit_computer), HomeIcons.Devices, pick) { menu = LinkMenu.None; app.absentmotion.ui.editor.LiveLinkPhone.open() }
                            }
                        }
                    }
                }
            }
        }
    }
    if (camera) LinkCameraScan({ camera = false }) { text ->
        if (app.absentmotion.library.projectFileLink(text) == null) return@LinkCameraScan false
        camera = false
        ProjectLinkStart.text = text
        onLink()
        true
    }
}

@Composable
private fun LinkCameraScan(onClose: () -> Unit, onText: (String) -> Boolean) {
    androidx.compose.ui.window.Dialog(onClose, app.absentmotion.platform.sheetDialogProperties()) {
        app.absentmotion.platform.DialogStatusBarIcons(darkIcons = false)
        Column(Modifier.fillMaxSize().background(Am.PreviewBg).systemBarsPadding().windowFadeIn()) {
            Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(48.dp).clip(androidx.compose.foundation.shape.CircleShape).clickable(role = Role.Button, onClick = onClose), Alignment.Center) {
                    Icon(app.absentmotion.ui.export.ExportIcons.Back, stringResource(R.string.home_back), Modifier.size(24.dp), tint = Am.OnDark)
                }
                Text(stringResource(R.string.project_link_scan_camera), color = Am.OnDark, fontSize = 18.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box(Modifier.weight(1f).fillMaxWidth().padding(16.dp).clip(RoundedCornerShape(12.dp)).background(androidx.compose.ui.graphics.Color.Black)) {
                SendScanner(Modifier.fillMaxSize(), onClose) { text -> onText(text) }
            }
        }
    }
}

@Composable
private fun LinkMenuRow(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, pick: HoldPick, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).then(pick.row(label, onClick)).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 18.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(22.dp), tint = Am.HomeInk)
        Text(label, Modifier.weight(1f), color = Am.HomeInk, fontSize = 16.sp, lineHeight = 21.sp)
    }
}

@Composable
private fun HomeImportButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, size: androidx.compose.ui.unit.TextUnit, modifier: Modifier, hold: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier.fillMaxHeight().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).background(Am.Card)
            .clickable(role = Role.Button, onClick = onClick).then(hold).padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(22.dp), tint = Am.Navy)
        Text(label, Modifier.weight(1f), color = Am.Navy, fontSize = size, maxLines = importLines(), style = importStyle())
        Icon(HomeIcons.ChevronRight, null, Modifier.size(18.dp), tint = Am.HomeMid)
    }
}

@Composable
internal fun homeFileDropArea(enabled: Boolean, onFiles: suspend (List<Uri>) -> Unit): Modifier {
    var hovering by remember { mutableStateOf(false) }
    val target = homeFileDropTarget(enabled, { hovering = it }, onFiles)
    val accent = Am.HomeAccent
    return target.drawWithContent {
        drawContent()
        if (enabled && hovering) {
            val inset = 3.dp.toPx()
            val bounds = Size((size.width - inset * 2).coerceAtLeast(0f), (size.height - inset * 2).coerceAtLeast(0f))
            val corner = CornerRadius(12.dp.toPx())
            val start = Offset(inset, inset)
            drawRoundRect(accent.copy(alpha = 0.10f), start, bounds, corner)
            drawRoundRect(accent, start, bounds, corner, style = Stroke(2.dp.toPx()))
        }
    }
}

internal class HomeImportPill(val message: UiText)

internal class HomeImportPills {
    private val lock = Mutex()
    private val waiting = ArrayDeque<HomeImportPill>()
    var visible by mutableStateOf<List<HomeImportPill>>(emptyList())
        private set

    suspend fun receive(uris: List<Uri>, assets: Boolean, importFiles: suspend (List<Uri>, Boolean) -> List<UiText>) {
        lock.withLock {
            val messages = importFiles(uris, assets).map(::HomeImportPill)
            visible = (visible + messages.take(Limit)).takeLast(Limit)
            waiting.addAll(messages.drop(Limit))
        }
    }

    fun dismiss(pill: HomeImportPill) {
        if (pill in visible) visible = visible - pill + listOfNotNull(waiting.removeFirstOrNull())
    }

    private companion object {
        const val Limit = 3
    }
}

@Composable
internal fun HomeImportPillHost(pills: HomeImportPills, modifier: Modifier) {
    Column(
        modifier.padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (pill in pills.visible) key(pill) {
            LaunchedEffect(pill) {
                delay(4000)
                pills.dismiss(pill)
            }
            ToastPill(pill.message.text(), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, maxLines = 2)
        }
    }
}

@Composable
internal fun ToastPill(text: String, modifier: Modifier, maxLines: Int = Int.MAX_VALUE) {
    Text(
        text, modifier.widthIn(max = 520.dp).clip(RoundedCornerShape(20.dp)).background(Am.Field)
            .padding(horizontal = 18.dp, vertical = 10.dp),
        color = Am.OnDark, fontSize = 14.sp, maxLines = maxLines, overflow = TextOverflow.Ellipsis,
    )
}
