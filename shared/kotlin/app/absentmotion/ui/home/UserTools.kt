package app.absentmotion.ui.home

import androidx.compose.foundation.background
import app.absentmotion.ui.AppDialog
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.fillMaxSize
import app.absentmotion.ui.theme.windowFadeIn
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.export.formatBytes
import app.absentmotion.platform.LocalContext
import app.absentmotion.platform.Toast
import app.absentmotion.platform.rememberDocumentPicker
import app.absentmotion.platform.rememberMediaPicker
import app.absentmotion.platform.rememberVideosPicker
import app.absentmotion.tools.PickedMedia
import app.absentmotion.tools.readPicked
import app.absentmotion.tools.saveToGallery
import app.absentmotion.tools.shareCompressed
import app.absentmotion.tools.custom.FileTypes
import app.absentmotion.tools.custom.InstalledTool
import app.absentmotion.tools.custom.Perm
import app.absentmotion.tools.custom.Review
import app.absentmotion.tools.custom.ToolEffects
import app.absentmotion.tools.custom.ToolEnd
import app.absentmotion.tools.custom.ToolInput
import app.absentmotion.tools.custom.ToolLogo
import app.absentmotion.tools.custom.ToolManifest
import app.absentmotion.tools.custom.ToolModel
import app.absentmotion.tools.custom.installTool
import app.absentmotion.tools.custom.toolModelDelete
import app.absentmotion.tools.custom.toolModelDownload
import app.absentmotion.tools.custom.toolAiUnavailable
import app.absentmotion.tools.custom.toolModelReady
import app.absentmotion.tools.custom.toolModelsAgree
import app.absentmotion.tools.custom.toolModelsToAsk
import app.absentmotion.tools.custom.ToolOutput
import app.absentmotion.tools.custom.ToolProblem
import app.absentmotion.tools.custom.ToolProject
import app.absentmotion.tools.custom.ToolResult
import app.absentmotion.tools.custom.ToolSettings
import app.absentmotion.tools.custom.ToolStore
import app.absentmotion.tools.custom.ToolVerification
import app.absentmotion.tools.custom.ToolsChanged
import app.absentmotion.tools.custom.removeTool
import app.absentmotion.tools.custom.runTool
import app.absentmotion.ui.export.ExportIcons
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.withUiFont
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

private val CheckMark: ImageVector = ImageVector.Builder("Check", 24.dp, 24.dp, 24f, 24f).apply {
    addPath(addPathNodes("M5 12.5L10 17.5L19.5 7"), pathFillType = PathFillType.NonZero, stroke = SolidColor(Color.Black), strokeLineWidth = 2.6f,
        strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
}.build()

private val Danger = Color(0xFFD63A3A)

@Composable
internal fun rememberUserTools(): List<InstalledTool> {
    val context = LocalContext.current
    val revision = ToolsChanged.revision
    return produceState(emptyList(), revision) { value = withContext(Dispatchers.IO) { runCatching { ToolStore(context).list() }.getOrDefault(emptyList()) } }.value
}

internal fun InstalledTool.logo(): ImageVector? = file("logo.svg")?.decodeToString()?.let(ToolLogo::parse)

internal fun toolLogo(tool: InstalledTool): ImageVector? = tool.logo()

internal const val UserToolPrefix = "user:"

@Composable
internal fun ToolLogoIcon(logo: ImageVector?, size: Dp, tint: Color = Am.OnNavy, modifier: Modifier = Modifier) {
    Box(modifier.size(size).background(Am.Navy, CircleShape), contentAlignment = Alignment.Center) {
        Icon(logo ?: HomeIcons.ToolsTab, null, Modifier.size(size / 2), tint = tint)
    }
}

@Composable
private fun ToolHeader(manifest: ToolManifest, logo: ImageVector?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        ToolLogoIcon(logo, 48.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(manifest.name, color = Am.Navy, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(stringResource(R.string.ctool_by, manifest.creator), color = Am.HomeDim, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(stringResource(R.string.ctool_version, manifest.versionName), color = Am.HomeDim, fontSize = 13.sp, maxLines = 1)
        }
    }
}

@Composable
private fun TrustLine(signed: Boolean) {
    Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (signed) {
            Icon(CheckMark, null, Modifier.size(18.dp).background(Am.Navy, CircleShape).padding(2.dp), tint = Am.OnNavy)
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.ctool_signed), color = Am.Navy, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        } else Text(stringResource(R.string.ctool_unchecked), color = Danger, fontSize = 14.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun Line(text: String, color: Color = Am.Navy, new: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
        Text("•", Modifier.width(14.dp), color = color, fontSize = 14.sp, lineHeight = 19.sp)
        Text(text, Modifier.weight(1f), color = color, fontSize = 14.sp, lineHeight = 19.sp)
        if (new) Text(stringResource(R.string.ctool_new), Modifier.padding(start = 6.dp).clip(RoundedCornerShape(6.dp)).background(Am.Accent).padding(horizontal = 6.dp, vertical = 1.dp),
            color = Am.OnAccent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun Heading(text: String) = Text(text, Modifier.padding(top = 14.dp, bottom = 4.dp), color = Am.HomeMid, fontSize = 13.sp, fontWeight = FontWeight.Bold)

@Composable
internal fun ToolPermissions(manifest: ToolManifest, added: Set<Perm> = emptySet(), addedHosts: List<String> = emptyList(), newParts: Set<String> = emptySet()) {
    Heading(stringResource(R.string.ctool_can_do))
    val extras = listOfNotNull(
        manifest.buttons.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.ctool_adds_buttons, it.joinToString { b -> b.label }) to ("buttons" in newParts) },
        if (manifest.badge || manifest.ticks) stringResource(R.string.ctool_runs_while_editing) to ("running" in newParts) else null,
    )
    if (manifest.perms.isEmpty() && extras.isEmpty()) Line(stringResource(R.string.ctool_perm_none))
    extras.forEach { (text, new) -> Line(text, new = new) }
    for (perm in Perm.entries.filter { it in manifest.perms }) {
        Line(when (perm) {
            Perm.Media -> stringResource(R.string.ctool_perm_media)
            Perm.Storage -> stringResource(R.string.ctool_perm_storage)
            Perm.Project -> stringResource(R.string.ctool_perm_project)
            Perm.Theme -> stringResource(R.string.ctool_perm_theme)
            Perm.Haptics -> stringResource(R.string.ctool_perm_haptics)
            Perm.Network -> stringResource(R.string.ctool_perm_network)
            Perm.Download -> stringResource(R.string.ctool_perm_download, manifest.downloadMb)
            Perm.Clipboard -> stringResource(R.string.ctool_perm_clipboard)
            Perm.Save -> stringResource(R.string.ctool_perm_save)
            Perm.Ai -> stringResource(R.string.ctool_perm_ai)
        }, if (perm.sensitive) Danger else Am.Navy, new = perm in added || perm == Perm.Download && "download" in newParts)
    }
    if (manifest.hosts.isNotEmpty()) {
        Heading(stringResource(R.string.ctool_connects_to))
        manifest.hosts.forEach { Line(it, new = it in addedHosts) }
    }
    if (manifest.models.isNotEmpty()) {
        Heading(stringResource(R.string.ctool_ai_models))
        manifest.models.forEach { m ->
            Line(stringResource(R.string.ctool_ai_model_info, m.name, formatBytes(m.bytes), m.host), new = "model:" + m.id in newParts)
            Line(stringResource(R.string.ctool_ai_licence, m.licence))
        }
    }
}

@Composable
private fun ToolModelAsk(models: List<ToolModel>, onYes: () -> Unit, onNo: () -> Unit) = AppDialog(
    onDismissRequest = onNo,
    title = { Text(stringResource(R.string.ctool_ai_agree_title), color = Am.Navy) },
    text = {
        Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
            models.forEach { m ->
                Text(stringResource(R.string.ctool_ai_model_info, m.name, formatBytes(m.bytes), m.host), color = Am.Navy, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.ctool_ai_licence, m.licence), Modifier.padding(bottom = 8.dp), color = Am.Navy, fontSize = 14.sp)
            }
            Text(stringResource(R.string.ctool_ai_agree), color = Am.Navy, fontSize = 14.sp, lineHeight = 19.sp)
        }
    },
    confirmButton = { DialogPill(stringResource(R.string.ctool_ai_download), onClick = onYes) },
    dismissButton = { DialogPill(stringResource(R.string.cancel), primary = false, onClick = onNo) },
    containerColor = Am.Card,
)

@Composable
private fun ToolModelsSection(tool: InstalledTool) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var revision by remember { mutableIntStateOf(0) }
    var asking by remember { mutableStateOf<ToolModel?>(null) }
    var busy by remember { mutableStateOf<ToolModel?>(null) }
    var percent by remember { mutableIntStateOf(0) }
    var job by remember { mutableStateOf<Job?>(null) }
    SectionTitle(stringResource(R.string.ctool_ai_models))
    val unavailable = remember { toolAiUnavailable(context) }
    tool.manifest.models.forEach { model ->
        val ready = remember(revision, busy) { toolModelReady(context, tool, model) }
        val working = busy == model
        val cannot = unavailable != null && !ready
        Column(Modifier.padding(bottom = 8.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Am.Card).padding(14.dp)) {
            Text(model.name, color = Am.Navy, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(stringResource(R.string.ctool_ai_source, formatBytes(model.bytes), model.host), color = Am.HomeDim, fontSize = 13.sp, lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(stringResource(R.string.ctool_ai_licence, model.licence), color = Am.HomeDim, fontSize = 13.sp, lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                when { working -> stringResource(R.string.ctool_ai_download_progress, percent); ready -> stringResource(R.string.ctool_ai_downloaded); cannot -> unavailable; else -> stringResource(R.string.ctool_ai_not_downloaded) },
                Modifier.padding(top = 6.dp), color = Am.Navy, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            if (!cannot) Spacer(Modifier.height(8.dp))
            if (!cannot) BigButton(
                stringResource(when { working -> R.string.cancel; ready -> R.string.ctool_ai_delete; else -> R.string.ctool_ai_download }), Modifier.fillMaxWidth(), primary = !ready && !working,
                enabled = busy == null || working,
            ) {
                when {
                    working -> job?.cancel()
                    ready -> scope.launch { withContext(Dispatchers.IO) { toolModelDelete(context, tool, model) }; revision++ }
                    else -> asking = model
                }
            }
        }
    }
    asking?.let { model ->
        ToolModelAsk(listOf(model), onYes = {
            asking = null
            if (!toolModelsAgree(context, tool, listOf(model))) {
                Toast.makeText(context, context.getString(R.string.ai_cannot_create_model_storage), Toast.LENGTH_LONG).show()
                return@ToolModelAsk
            }
            busy = model
            percent = 0
            job = scope.launch {
                try {
                    toolModelDownload(context, tool, model) { percent = (it * 100).roundToInt() }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Toast.makeText(context, e.message ?: e.javaClass.simpleName, Toast.LENGTH_LONG).show()
                } finally {
                    busy = null
                    revision++
                }
            }
        }, onNo = { asking = null })
    }
}

@Composable
internal fun ToolReviewDialog(review: Review, onDone: (InstalledTool?) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    val logo = remember(review) { review.files["logo.svg"]?.decodeToString()?.let(ToolLogo::parse) }
    AppDialog(
        onDismissRequest = { if (!busy) { review.discard(); onDone(null) } },
        title = { Text(stringResource(if (review.previous != null) R.string.ctool_update_title else R.string.ctool_add_title), color = Am.Navy) },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                ToolHeader(review.manifest, logo)
                TrustLine(review.signed)
                if (review.manifest.description.isNotEmpty()) Text(review.manifest.description, Modifier.padding(top = 10.dp), color = Am.Navy, fontSize = 14.sp, lineHeight = 19.sp)
                ToolPermissions(review.manifest, review.added, review.addedHosts, review.newParts)
            }
        },
        confirmButton = {
            DialogPill(stringResource(if (review.previous != null) R.string.ctool_update else R.string.community_add), enabled = !busy) {
                busy = true
                scope.launch {
                    try {
                        val tool = withContext(Dispatchers.IO) { installTool(context, review) }
                        ToolsChanged.bump()
                        Toast.makeText(context, context.getString(R.string.ctool_added, review.manifest.name), Toast.LENGTH_SHORT).show()
                        onDone(tool)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: ToolProblem) {
                        Toast.makeText(context, e.text.resolve(context), Toast.LENGTH_LONG).show()
                    } catch (_: Exception) {
                        Toast.makeText(context, context.getString(R.string.ctool_write_failed), Toast.LENGTH_LONG).show()
                    } finally {
                        busy = false
                    }
                }
            }
        },
        dismissButton = { DialogPill(stringResource(R.string.cancel), primary = false, enabled = !busy) { review.discard(); onDone(null) } },
        containerColor = Am.Card,
    )
}

@Composable
private fun toolStatus(tool: InstalledTool): String? = when {
    tool.revoked -> stringResource(R.string.ctool_revoked)
    tool.changed -> stringResource(R.string.ctool_changed)
    !tool.signed && !ToolVerification.off -> stringResource(R.string.ctool_not_signed)
    !tool.enabled -> stringResource(R.string.ctool_turned_off)
    else -> null
}

@Composable
internal fun AddedToolsSection(onOpen: (InstalledTool) -> Unit) {
    val tools = rememberUserTools()
    var review by remember { mutableStateOf<Review?>(null) }
    val pickFile = rememberToolFilePicker { review = it }
    SectionTitle(stringResource(R.string.ctool_added_tools))
    if (ToolVerification.off) Text(stringResource(R.string.ctool_verification_off), Modifier.padding(bottom = 8.dp), color = Danger, fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        tools.forEach { tool ->
            val logo = remember(tool.hash) { tool.logo() }
            val status = toolStatus(tool)
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Am.Card).deskPress(12.dp).clickable { onOpen(tool) }.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ToolLogoIcon(logo, 44.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(tool.manifest.name, color = Am.Navy, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(status ?: tool.manifest.description, color = if (status != null) Am.Accent else Am.HomeDim, fontSize = 14.sp, lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Icon(HomeIcons.ChevronRight, null, Modifier.size(22.dp), tint = Am.HomeMid)
            }
        }
    }
    Text(stringResource(R.string.ctool_get_more), Modifier.padding(top = 8.dp), color = Am.HomeDim, fontSize = 14.sp, lineHeight = 19.sp)
    if (ToolVerification.off) {
        Spacer(Modifier.height(8.dp))
        BigButton(stringResource(R.string.ctool_add_from_file), Modifier.fillMaxWidth(), HomeIcons.ImportFile, primary = false, onClick = pickFile)
    }
    review?.let { r -> ToolReviewDialog(r) { review = null } }
}

@Composable
internal fun rememberToolFilePicker(onReview: (Review) -> Unit): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val picker = rememberDocumentPicker { uri ->
        if (uri != null) scope.launch {
            try {
                onReview(ToolStore(context).review(context, uri))
            } catch (e: CancellationException) {
                throw e
            } catch (e: ToolProblem) {
                Toast.makeText(context, e.text.resolve(context), Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                Toast.makeText(context, context.getString(R.string.ctool_bad_zip), Toast.LENGTH_LONG).show()
            }
        }
    }
    return { picker.launch() }
}

@Composable
internal fun ToolPage(tool: InstalledTool, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val logo = remember(tool.hash) { tool.logo() }
    var enabled by remember(tool) { mutableStateOf(tool.enabled) }
    var removing by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf(false) }
    val values = remember(tool) { mutableStateMapOf<String, Any?>().apply { putAll(ToolSettings.values(context, tool)) } }
    val status = toolStatus(tool.copy(enabled = enabled))
    if (running) {
        UserToolOpener(tool) { running = false }
        return
    }
    ToolSheet(tool.manifest.name, onClose) {
        Spacer(Modifier.height(16.dp))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Am.Card).padding(14.dp)) {
            ToolHeader(tool.manifest, logo)
            TrustLine(tool.signed)
            if (tool.manifest.description.isNotEmpty()) Text(tool.manifest.description, Modifier.padding(top = 10.dp), color = Am.Navy, fontSize = 14.sp, lineHeight = 19.sp)
            if (status != null) Text(status, Modifier.padding(top = 10.dp), color = Am.Accent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
        if (!tool.revoked && !tool.changed) {
            Spacer(Modifier.height(8.dp))
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Am.Card)) {
                SwitchRow(stringResource(R.string.ctool_on), enabled, enabled = true) { on ->
                    enabled = on
                    scope.launch {
                        try {
                            withContext(SettingsWriter) { ToolStore(context).setEnabled(tool, on) }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            if (enabled == on) enabled = !on
                            Toast.makeText(context, context.getString(R.string.ctool_write_failed), Toast.LENGTH_LONG).show()
                            return@launch
                        }
                        if (!on && !enabled) ToolEffects.forget(context, tool.key)
                        ToolsChanged.bump()
                    }
                }
            }
            if (tool.manifest.where.contains("home") && enabled) {
                Spacer(Modifier.height(12.dp))
                BigButton(stringResource(R.string.ctool_open), Modifier.fillMaxWidth(), HomeIcons.ToolsTab) { running = true }
            }
        }
        if (tool.manifest.settings.isNotEmpty()) {
            SectionTitle(stringResource(R.string.ctool_settings))
            tool.manifest.settings.forEach { field ->
                ToolField(field, values[field.id], true) { v ->
                    values[field.id] = v
                    val saved = values.toMap()
                    scope.launch(SettingsWriter) {
                        try {
                            ToolSettings.save(context, tool, saved)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            withContext(Dispatchers.Main) { Toast.makeText(context, context.getString(R.string.ctool_write_failed), Toast.LENGTH_LONG).show() }
                        }
                    }
                }
            }
        }
        if (tool.manifest.models.isNotEmpty() && !tool.revoked && !tool.changed) ToolModelsSection(tool)
        Column(Modifier.padding(top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Am.Card).padding(horizontal = 14.dp, vertical = 6.dp)) {
            ToolPermissions(tool.manifest)
            Text(stringResource(R.string.ctool_remove), Modifier.padding(top = 12.dp, bottom = 6.dp).clip(RoundedCornerShape(8.dp)).clickable { removing = true }.padding(vertical = 6.dp),
                color = Am.Accent, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(24.dp))
    }
    if (removing) AppDialog(
        onDismissRequest = { removing = false },
        title = { Text(tool.manifest.name, color = Am.Navy) },
        text = { Text(stringResource(R.string.ctool_remove_note), color = Am.Navy) },
        confirmButton = {
            DialogPill(stringResource(R.string.ctool_remove)) {
                removing = false
                scope.launch {
                    withContext(Dispatchers.IO) { removeTool(context, ToolStore(context), tool) }
                    ToolEffects.forget(context, tool.key)
                    ToolsChanged.bump()
                    onClose()
                }
            }
        },
        dismissButton = { DialogPill(stringResource(R.string.cancel), primary = false) { removing = false } },
        containerColor = Am.Card,
    )
}

@Composable
internal fun UserToolOpener(tool: InstalledTool?, project: ToolProject? = null, onAdd: ((List<File>) -> Unit)? = null, panel: Boolean = false, onClose: () -> Unit) {
    if (tool == null) return
    val context = LocalContext.current
    val status = toolStatus(tool)
    if (status != null) LaunchedEffect(tool) {
        Toast.makeText(context, status, Toast.LENGTH_LONG).show()
        onClose()
    } else UserToolScreen(tool, project, onAdd, panel, onClose)
}

private sealed interface RunStep {
    data object Ready : RunStep
    data class Running(val percent: Int, val status: String) : RunStep
    data class Done(val result: ToolResult, val saved: Set<File> = emptySet()) : RunStep
    data class Failed(val message: String) : RunStep
}

@Composable
private fun UserToolScreen(tool: InstalledTool, project: ToolProject?, onAdd: ((List<File>) -> Unit)?, panel: Boolean, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val values = remember(tool) { mutableStateMapOf<String, Any?>().apply { tool.manifest.inputs.forEach { put(it.id, it.default) } } }
    var step by remember { mutableStateOf<RunStep>(RunStep.Ready) }
    var job by remember { mutableStateOf<Job?>(null) }
    val running = step is RunStep.Running
    val needsProject = Perm.Project in tool.manifest.perms && project == null
    val ready = !needsProject && tool.manifest.inputs.all { it.type !in FileTypes || values[it.id] != null && values[it.id] != emptyList<Any>() }
    val media = (step as? RunStep.Done)?.result?.outputs.orEmpty().filter { o -> listOf("video/", "image/", "audio/").any { o.mime.startsWith(it) } }
    var asking by remember { mutableStateOf<List<ToolModel>?>(null) }
    fun begin() {
        step = RunStep.Running(0, "")
        job = scope.launch {
            step = try {
                when (val end = runTool(context, tool, ToolStore(context), values.toMap(), project, { f -> (step as? RunStep.Running)?.let { step = it.copy(percent = (f * 100).roundToInt()) } }, { s -> (step as? RunStep.Running)?.let { step = it.copy(status = s) } })) {
                    is ToolEnd.Done -> RunStep.Done(end.result)
                    is ToolEnd.Failed -> RunStep.Failed(end.message.lineSequence().first())
                }
            } catch (e: CancellationException) {
                step = RunStep.Ready
                throw e
            } catch (e: ToolProblem) {
                RunStep.Failed(e.text.resolve(context))
            } catch (e: Exception) {
                RunStep.Failed(e.message ?: e.javaClass.simpleName)
            }
        }
    }
    fun start() {
        if (running || !ready) return
        val missing = toolModelsToAsk(context, tool)
        if (missing.isEmpty()) begin() else asking = missing
    }
    asking?.let { missing ->
        ToolModelAsk(missing, onYes = {
            asking = null
            if (toolModelsAgree(context, tool, missing)) begin() else Toast.makeText(context, context.getString(R.string.ai_cannot_create_model_storage), Toast.LENGTH_LONG).show()
        }, onNo = { asking = null })
    }
    val back = { if (running) job?.cancel() ?: Unit else onClose() }
    val frame: @Composable (@Composable ColumnScope.() -> Unit, @Composable ColumnScope.() -> Unit) -> Unit = { bottom, content ->
        if (panel) ToolPanel(tool.manifest.name, back, bottom, content) else ToolSheet(tool.manifest.name, back, bottom = bottom, content = content)
    }
    frame({
        val view = LocalView.current
        DisposableEffect(running) {
            view.keepScreenOn = running
            onDispose { view.keepScreenOn = false }
        }
        Column(Modifier.fillMaxWidth().background(Am.Card).padding(16.dp)) {
            Box(Modifier.fillMaxWidth().heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
                when (val s = step) {
                    is RunStep.Running -> Column(Modifier.fillMaxWidth()) {
                        Text(s.status.ifEmpty { stringResource(R.string.ctool_running, s.percent) }, color = Am.Navy, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        LinearProgressIndicator(progress = { s.percent / 100f }, Modifier.fillMaxWidth().padding(top = 10.dp).clip(RoundedCornerShape(4.dp)), color = Am.Accent, trackColor = Am.Navy.copy(alpha = 0.12f))
                    }
                    is RunStep.Failed -> Text(stringResource(R.string.tools_failed, s.message), color = Am.Accent, fontSize = 15.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    else -> if (needsProject) Text(stringResource(R.string.ctool_needs_project), color = Am.Accent, fontSize = 15.sp)
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val runLabel = tool.manifest.run.ifEmpty { stringResource(R.string.ctool_run) }
                when (val s = step) {
                    is RunStep.Running -> BigButton(stringResource(R.string.cancel), Modifier.weight(1f), primary = false) { job?.cancel() }
                    is RunStep.Failed -> {
                        var reporting by remember { mutableStateOf(false) }
                        if (reporting) ReportDialog(stringResource(R.string.tools_failed, s.message)) { reporting = false }
                        BigButton(runLabel, Modifier.weight(1f), enabled = ready, onClick = ::start)
                        BigButton(stringResource(R.string.report_button), Modifier.weight(1f), primary = false) { reporting = true }
                    }
                    is RunStep.Done -> if (onAdd != null && media.isNotEmpty()) {
                        BigButton(stringResource(R.string.tools_add_to_project), Modifier.weight(1f), HomeIcons.Plus) { onAdd(media.map { it.file }) }
                        BigButton(runLabel, Modifier.weight(1f), primary = false, enabled = ready, onClick = ::start)
                    } else BigButton(runLabel, Modifier.weight(1f), enabled = ready, onClick = ::start)
                    else -> BigButton(runLabel, Modifier.weight(1f), enabled = ready, onClick = ::start)
                }
            }
        }
    }) {
        Spacer(Modifier.height(if (panel) 4.dp else 16.dp))
        if (tool.manifest.description.isNotEmpty()) Text(tool.manifest.description, color = Am.HomeDim, fontSize = 15.sp, lineHeight = 20.sp)
        tool.manifest.inputs.forEach { input -> ToolField(input, values[input.id], !running) { v -> values[input.id] = v; if (step !is RunStep.Running) step = RunStep.Ready } }
        val done = step as? RunStep.Done
        if (done != null) {
            SectionTitle(stringResource(R.string.compress_result))
            done.result.text?.let { message ->
                SelectionContainer { Text(message, Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Am.Card).padding(14.dp), color = Am.Navy, fontSize = 14.sp, lineHeight = 19.sp) }
                Spacer(Modifier.height(8.dp))
            }
            done.result.outputs.forEach { output ->
                OutputRow(output, output.file in done.saved, onAdd != null, onSaved = {
                    val current = step as? RunStep.Done
                    if (current != null && current.result === done.result) step = current.copy(saved = current.saved + output.file)
                })
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
internal fun ToolPanel(title: String, onClose: () -> Unit, bottom: @Composable ColumnScope.() -> Unit, content: @Composable ColumnScope.() -> Unit) {
    app.absentmotion.platform.BackHandler(true, onClose)
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
        val wide = maxWidth >= 600.dp && maxHeight >= 420.dp
        val density = androidx.compose.ui.platform.LocalDensity.current
        var offset by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
        val width = if (wide) 380.dp else maxWidth
        val height = if (wide) minOf(560.dp, maxHeight - 32.dp) else maxHeight * 0.5f
        val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
        val roomX = with(density) { (maxWidth - width - 32.dp).toPx().coerceAtLeast(0f) }
        val roomY = with(density) { (maxHeight - height - 32.dp).toPx().coerceAtLeast(0f) }
        val shape = if (wide) RoundedCornerShape(20.dp) else RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
        Column(
            Modifier.align(if (wide) Alignment.TopEnd else Alignment.BottomCenter)
                .then(if (wide) Modifier.padding(16.dp).absoluteOffset { androidx.compose.ui.unit.IntOffset(offset.x.roundToInt(), offset.y.roundToInt()) } else Modifier)
                .width(width).heightIn(max = height)
                .windowFadeIn()
                .shadow(18.dp, shape).clip(shape).background(Am.SheetBg)
                .pointerInput(Unit) {}
                .semantics { paneTitle = title },
        ) {
            Row(
                Modifier.fillMaxWidth().height(52.dp).then(if (wide) Modifier.pointerInput(roomX, roomY, rtl) {
                    detectDragGestures { change, drag ->
                        change.consume()
                        offset = androidx.compose.ui.geometry.Offset((offset.x + drag.x).coerceIn(if (rtl) 0f else -roomX, if (rtl) roomX else 0f), (offset.y + drag.y).coerceIn(0f, roomY))
                    }
                } else Modifier).padding(start = 18.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(title, Modifier.weight(1f), color = Am.Navy, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Box(Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClose), Alignment.Center) {
                    Icon(HomeIcons.Close, stringResource(R.string.action_close), Modifier.size(20.dp), tint = Am.Navy)
                }
            }
            Column(Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), content = content)
            bottom()
        }
    }
}

@Composable
private fun OutputRow(output: ToolOutput, saved: Boolean, inProject: Boolean, onSaved: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp).clip(RoundedCornerShape(12.dp)).background(Am.Card).padding(12.dp)) {
        Text(output.file.name, color = Am.Navy, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(formatBytes(output.file.length()), color = Am.HomeDim, fontSize = 13.sp)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BigButton(stringResource(if (saved) R.string.compress_saved else R.string.tools_save), Modifier.weight(1f), HomeIcons.Download, enabled = !saved, primary = !inProject) {
                scope.launch {
                    try {
                        val where = saveToGallery(context, output.compressed())
                        onSaved()
                        Toast.makeText(context, context.getString(R.string.compress_saved_to, where), Toast.LENGTH_SHORT).show()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Toast.makeText(context, context.getString(R.string.compress_save_failed, e.message.orEmpty()), Toast.LENGTH_LONG).show()
                    }
                }
            }
            BigButton(stringResource(R.string.compress_share), Modifier.weight(1f), ExportIcons.Share, primary = false) { runCatching { shareCompressed(context, output.compressed()) } }
        }
    }
}

private val Swatches = listOf("#FFFFFF", "#111318", "#E8508F", "#FF7A45", "#FFC53D", "#22A861", "#13C2C2", "#3B82F6", "#9B6BFF", "#5B2BE0")

@Composable
private fun ToolField(input: ToolInput, value: Any?, enabled: Boolean, onChange: (Any?) -> Unit) {
    if (input.type != "switch") Label(input.label)
    when (input.type) {
        "video", "image", "media" -> MediaField(input.type, value as? Pair<*, *>, enabled, onChange)
        "audio" -> FileField(value as? Pair<*, *>, enabled, onChange)
        "videos" -> {
            val list = (value as? List<*>).orEmpty()
            val picker = rememberVideosPicker { uris -> if (uris.isNotEmpty()) onChange(uris.map { it to (it.lastPathSegment ?: "video") }) }
            BigButton(if (list.isEmpty()) stringResource(R.string.tools_choose_video) else list.size.toString() + " × " + stringResource(R.string.compress_change), Modifier.fillMaxWidth(),
                primary = false, enabled = enabled) { picker.launch() }
        }
        "number" -> {
            val v = (value as? Number)?.toDouble() ?: input.min
            Row(verticalAlignment = Alignment.CenterVertically) {
                app.absentmotion.ui.editor.panels.ThinSlider(
                    v.toFloat(), { f -> onChange((input.min + ((f - input.min) / input.step).roundToInt() * input.step).coerceIn(input.min, input.max)) },
                    Modifier.weight(1f), enabled = enabled, valueRange = input.min.toFloat()..input.max.toFloat(), active = Am.HomeAccent, inactive = Am.SwitchOff,
                )
                Text(if (v == v.roundToInt().toDouble()) v.roundToInt().toString() else "%.1f".format(v), Modifier.width(56.dp).padding(start = 8.dp), color = Am.Navy, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
        }
        "choice" -> Chips(input.options, (value as? Int) ?: 0, enabled) { onChange(it) }
        "switch" -> Box(Modifier.padding(top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Am.Card)) { SwitchRow(input.label, value == true, enabled) { onChange(it) } }
        "text" -> BasicTextField(
            (value as? String).orEmpty(), { if (it.length <= 500) onChange(it) }, Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Am.Card).padding(14.dp),
            enabled = enabled, textStyle = TextStyle(color = Am.Navy, fontSize = 16.sp).withUiFont(), cursorBrush = SolidColor(Am.Accent),
        )
        "colour" -> ColourField((value as? String) ?: "#FFFFFF", enabled, onChange)
    }
}

@Composable
private fun ColourField(value: String, enabled: Boolean, onChange: (Any?) -> Unit) {
    var text by remember(value) { mutableStateOf(value) }
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Swatches.forEach { hex ->
            val colour = Color(0xFF000000L or hex.substring(1).toLong(16))
            Box(Modifier.size(36.dp).clip(CircleShape).background(colour).border(if (hex == value) 3.dp else 1.dp, if (hex == value) Am.HomeAccent else Am.HomeLine, CircleShape)
                .clickable(enabled = enabled) { onChange(hex) })
        }
    }
    Spacer(Modifier.height(8.dp))
    BasicTextField(
        text, { t -> text = t.take(7); if (Regex("#[0-9A-Fa-f]{6}").matches(text)) onChange(text.uppercase()) },
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Am.Card).padding(14.dp),
        enabled = enabled, singleLine = true, textStyle = TextStyle(color = Am.Navy, fontSize = 16.sp).withUiFont(), cursorBrush = SolidColor(Am.Accent),
    )
}

@Composable
private fun MediaField(type: String, value: Pair<*, *>?, enabled: Boolean, onChange: (Any?) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var picked by remember { mutableStateOf<PickedMedia?>(null) }
    var unreadable by remember { mutableStateOf(false) }
    val picker = rememberMediaPicker(videoOnly = type == "video", imageOnly = type == "image") { uri ->
        if (uri != null) scope.launch {
            val found = readPicked(context, uri)
            picked = found
            unreadable = found == null
            onChange(found?.let { uri to it.name })
        }
    }
    if (value == null && picked != null) picked = null
    PickCard(picked, unreadable, enabled, if (type == "video") R.string.tools_choose_video else R.string.compress_pick) { picker.launch() }
}

@Composable
private fun FileField(value: Pair<*, *>?, enabled: Boolean, onChange: (Any?) -> Unit) {
    val picker = rememberDocumentPicker { uri -> if (uri != null) onChange(uri to (uri.lastPathSegment ?: "file")) }
    BigButton((value?.second as? String) ?: stringResource(R.string.compress_pick), Modifier.fillMaxWidth(), primary = false, enabled = enabled) { picker.launch() }
}

@Composable
internal fun ToolVerificationWarning() {
    if (!app.absentmotion.BuildConfig.TOOL_VERIFY_OFF) return
    var shown by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(!ToolWarningSeen.seen) }
    if (shown) AppDialog(
        onDismissRequest = { ToolWarningSeen.seen = true; shown = false },
        title = { Text(if (app.absentmotion.BuildConfig.TESTER) "Open Motion Native Tester" else stringResource(R.string.ctool_verification_off_title), color = Danger) },
        text = { Text(stringResource(R.string.ctool_verification_off), color = Am.Navy) },
        confirmButton = { DialogPill(stringResource(R.string.ok)) { ToolWarningSeen.seen = true; shown = false } },
        containerColor = Am.Card,
    )
}

private object ToolWarningSeen {
    var seen = false
}

internal fun Modifier.toolBackdrop(): Modifier = composed {
    val context = LocalContext.current
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { ToolEffects.load(context) } }
    val backdrop = ToolEffects.backdrop
    val colours = remember(backdrop) { backdrop?.colours?.map { Color(0xFF000000L or it.substring(1).toLong(16)) } }
    if (backdrop == null || colours == null) this
    else drawBehind {
        val turn = Math.toRadians(backdrop.angle)
        val reach = androidx.compose.ui.geometry.Offset((kotlin.math.cos(turn) * size.width / 2).toFloat(), (kotlin.math.sin(turn) * size.height / 2).toFloat())
        drawRect(androidx.compose.ui.graphics.Brush.linearGradient(colours, start = center - reach, end = center + reach))
    }
}

@Composable
fun ToolHost() {
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    LaunchedEffect(haptics) { ToolEffects.haptics.collect { haptics.performHapticFeedback(it) } }
    ToolVerificationWarning()
}

private val SettingsWriter = Dispatchers.IO.limitedParallelism(1)
