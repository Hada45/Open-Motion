package app.absentmotion.ui.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import app.absentmotion.R
import app.absentmotion.export.formatBytes
import app.absentmotion.library.AlightLinkPreview
import app.absentmotion.library.AlightResolverMode
import app.absentmotion.library.ImportFailed
import app.absentmotion.library.LinkProgressReporter
import app.absentmotion.library.ProjectLinkImportFailure
import app.absentmotion.library.ProjectStore
import app.absentmotion.library.alightHttps
import app.absentmotion.library.alightLinkIn
import app.absentmotion.library.alightLinkPreview
import app.absentmotion.library.alightPage
import app.absentmotion.library.alightPreviewHttp
import app.absentmotion.library.isAlightShare
import app.absentmotion.library.projectFileHttp
import app.absentmotion.library.projectFileLink
import app.absentmotion.library.projectQrBatch
import app.absentmotion.library.withProjectLinkFile
import app.absentmotion.model.Scene
import app.absentmotion.platform.Context
import app.absentmotion.platform.LocalContext
import android.provider.OpenableColumns
import app.absentmotion.platform.MobileDataRefused
import app.absentmotion.platform.Uri
import app.absentmotion.ui.AppDialog
import app.absentmotion.ui.editor.ChromeIcons
import app.absentmotion.ui.editor.PanelIcons
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.Motion
import app.absentmotion.ui.theme.withUiFont
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.net.URI
import kotlin.math.roundToInt

internal enum class LinkDialogStep { Input, Running, Done, Failed }

private fun qrPictureName(context: Context, uri: Uri): String =
    runCatching { context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull()
        ?: uri.lastPathSegment ?: uri.toString()

internal fun linkSceneDetails(scene: Scene, fileSize: Long = 0L, author: String? = null): String? {
    val size = aspectName(scene.width, scene.height) ?: "${scene.width}x${scene.height}"
    return listOfNotNull(
        author?.takeIf { it.isNotBlank() },
        size,
        duration(scene.totalTime),
        fileSize.takeIf { it > 0L }?.let(::formatBytes),
    ).joinToString("  ·  ").ifEmpty { null }
}

internal class ProjectLinkFlow(
    private val context: Context,
    private val scope: CoroutineScope,
    initialValue: String,
    private val httpFor: (URI) -> TrustedHttp,
    private val parseLink: (String) -> URI?,
    private val onImport: suspend (Uri, Boolean) -> String?,
) {
    var step by mutableStateOf(LinkDialogStep.Input)
    var value by mutableStateOf(initialValue)
        private set
    var resolverMode by mutableStateOf(AlightResolverMode.Auto)
    var failure by mutableStateOf<String?>(null)
    var scanning by mutableStateOf(false)
        private set
    var qrLinks by mutableStateOf(emptyList<URI>())
        private set
    var ticked by mutableStateOf(emptySet<URI>())
        private set
    var failures by mutableStateOf(emptyList<Pair<URI, String>>())
        private set
    var progress by mutableFloatStateOf(0f)
        private set
    var finishing by mutableStateOf(false)
        private set
    var downloadDone by mutableLongStateOf(0L)
        private set
    var downloadTotal by mutableLongStateOf(-1L)
        private set
    var activeTitle by mutableStateOf("")
        private set
    var activeDetail by mutableStateOf<String?>(null)
        private set
    var activePicture by mutableStateOf<ImageBitmap?>(null)
        private set
    var batchIndex by mutableIntStateOf(0)
        private set
    var batchCount by mutableIntStateOf(1)
        private set
    var importedId by mutableStateOf<String?>(null)
        private set
    var importedIsTemplate by mutableStateOf(false)
        private set
    var importedCount by mutableIntStateOf(0)
        private set
    var lastImportedTitle by mutableStateOf("")
        private set
    var reports by mutableStateOf(emptyList<app.absentmotion.library.ImportReport>())
        private set
    var link by mutableStateOf(parseLink(initialValue))
        private set
    var preview by mutableStateOf<AlightLinkPreview?>(null)
        private set
    var picture by mutableStateOf<ImageBitmap?>(null)
        private set
    var lookingUp by mutableStateOf(false)
        private set
    val qrPreviews = mutableStateMapOf<URI, Pair<AlightLinkPreview, ImageBitmap?>>()
    private var importJob by mutableStateOf<Job?>(null)
    private var active: TrustedHttp? = null
    private var previewHttp: TrustedHttp? = null
    private var lookup: Job? = null
    private var qrHttp: TrustedHttp? = null
    private var qrLookup: Job? = null
    private var looked: URI? = null

    val busy: Boolean get() = scanning || importJob != null
    val share: URI? get() = link?.takeIf { isAlightShare(it) && alightPage(alightHttps(it)) }
    val chosen: List<URI> get() = if (qrLinks.isEmpty()) listOfNotNull(link) else qrLinks.filter { it in ticked }

    init { look() }

    private fun look() {
        val now = share
        if (now == looked) return
        looked = now
        previewHttp?.abort()
        lookup?.cancel()
        preview = null
        picture = null
        lookingUp = now != null
        previewHttp = null
        lookup = null
        if (now == null) return
        val http = alightPreviewHttp()
        previewHttp = http
        lookup = scope.launch {
            val me = coroutineContext[Job]
            try {
                delay(450)
                val result = runInterruptible(Dispatchers.IO) {
                    val card = alightLinkPreview(now, http)
                    card to decodeCommunityThumb(card?.thumbnail)
                }
                preview = result.first
                picture = result.second
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            } finally {
                if (lookup === me) lookingUp = false
            }
        }
    }

    private fun showQr(links: List<URI>) {
        qrHttp?.abort()
        qrLookup?.cancel()
        qrPreviews.clear()
        qrHttp = null
        qrLookup = null
        qrLinks = links
        if (links.none(::isAlightShare)) return
        val http = alightPreviewHttp()
        qrHttp = http
        qrLookup = scope.launch {
            for (candidate in links.filter(::isAlightShare)) {
                try {
                    val result = runInterruptible(Dispatchers.IO) {
                        val card = alightLinkPreview(candidate, http) ?: return@runInterruptible null
                        card to decodeCommunityThumb(card.thumbnail)
                    }
                    if (result != null) qrPreviews[candidate] = result
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                }
            }
        }
    }

    fun dispose() {
        previewHttp?.abort()
        qrHttp?.abort()
        active?.abort()
    }

    fun edit(text: String) {
        value = text.take(8193)
        link = parseLink(value)
        failure = null
        showQr(emptyList())
        ticked = emptySet()
        failures = emptyList()
        look()
    }

    fun paste(clipboardText: String) {
        val picture = app.absentmotion.platform.clipboardPicture(context)
        if (picture != null) scan(listOf(picture)) else alightLinkIn(clipboardText)?.let(::edit)
    }

    fun begin() {
        resolverMode = ProjectLinkStart.takeResolverMode()
        ProjectLinkStart.takeText()?.takeIf { it.isNotBlank() }?.let(::edit)
        ProjectLinkStart.takePictures().takeIf { it.isNotEmpty() }?.let(::scan)
    }

    fun tick(candidate: URI, checked: Boolean) { ticked = if (checked) ticked + candidate else ticked - candidate }

    fun retry() {
        failure = null
        step = LinkDialogStep.Input
    }

    fun cancel() {
        active?.abort()
        importJob?.cancel()
    }

    fun scan(uris: List<Uri>) {
        if (!scanning && importJob == null && uris.isNotEmpty()) {
            scanning = true
            failure = null
            scope.launch {
                val found = try {
                    uris.map { uri ->
                        try {
                            runInterruptible(Dispatchers.IO) { readProjectQrPicture(context, uri) }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            emptyList()
                        }
                    }
                } finally {
                    scanning = false
                }
                val batch = projectQrBatch(found)
                val candidates = batch.links
                when (candidates.size) {
                    0 -> edit(value)
                    1 -> edit(candidates.first().toString())
                    else -> {
                        edit("")
                        showQr(candidates)
                        ticked = candidates.toSet()
                    }
                }
                failure = when {
                    batch.missed.isEmpty() -> null
                    uris.size == 1 -> context.getString(R.string.project_link_qr_none)
                    else -> context.getString(R.string.project_link_qr_missed, batch.missed.joinToString(", ") { qrPictureName(context, uris[it]) })
                }
            }
        }
    }

    fun startImport() {
        if (chosen.isNotEmpty() && importJob == null && !scanning) {
            val batch = qrLinks.isNotEmpty()
            val list = chosen
            failure = null
            failures = emptyList()
            progress = 0f
            finishing = false
            downloadDone = 0L
            downloadTotal = -1L
            importedId = null
            importedIsTemplate = false
            importedCount = 0
            lastImportedTitle = ""
            reports = emptyList()
            batchCount = list.size
            batchIndex = 0
            step = LinkDialogStep.Running
            importJob = scope.launch {
                val failed = mutableListOf<Pair<URI, String>>()
                try {
                    for ((index, candidate) in list.withIndex()) {
                        batchIndex = index
                        val base = index.toFloat() / list.size
                        val span = 1f / list.size
                        var itemProgress = 0f
                        fun bump(local: Float) {
                            itemProgress = maxOf(itemProgress, local.coerceIn(0f, 1f))
                            progress = maxOf(progress, (base + span * itemProgress).coerceIn(0f, 1f))
                        }
                        val card = if (batch) qrPreviews[candidate] else null
                        var latestTitle = if (batch) card?.first?.title ?: projectQrLabel(candidate) else preview?.title ?: projectQrLabel(candidate)
                        var latestTemplate = false
                        activeTitle = latestTitle
                        activeDetail = if (batch) card?.first?.description else preview?.description
                        activePicture = if (batch) card?.second else picture
                        downloadDone = 0L
                        downloadTotal = -1L
                        var http: TrustedHttp? = null
                        val itemOpen = java.util.concurrent.atomic.AtomicBoolean(true)
                        val titleRef = java.util.concurrent.atomic.AtomicReference<String?>(null)
                        val templateRef = java.util.concurrent.atomic.AtomicReference<Boolean?>(null)
                        val reportRef = java.util.concurrent.atomic.AtomicReference<app.absentmotion.library.ImportReport?>(null)
                        try {
                            val client = httpFor(candidate)
                            http = client
                            active = client
                            withProjectLinkFile(
                                candidate,
                                context.cacheDir,
                                http,
                                resolverMode = resolverMode,
                                onProgress = { done, total ->
                                    scope.launch {
                                        if (!itemOpen.get()) return@launch
                                        downloadDone = done
                                        downloadTotal = total
                                        if (total > 0L) {
                                            if (activeDetail == null) activeDetail = formatBytes(total)
                                            bump(0.05f + 0.60f * (done.toFloat() / total.toFloat()).coerceIn(0f, 1f))
                                        } else if (done == 0L) {
                                            bump(0.05f)
                                        } else {
                                            bump(0.08f + 0.48f * (1f - 1f / (1f + done.toFloat() / (2f * 1024f * 1024f))))
                                        }
                                    }
                                },
                            ) { file ->
                                bump(0.65f)
                                val resultId = withContext(
                                    LinkProgressReporter { update ->
                                        if (!itemOpen.get()) return@LinkProgressReporter
                                        update.title?.takeIf { it.isNotBlank() }?.let { titleRef.set(it) }
                                        update.template?.let { templateRef.set(it) }
                                        update.report?.let { reportRef.set(it) }
                                        scope.launch {
                                            if (!itemOpen.get()) return@launch
                                            update.fraction?.let { bump(0.65f + 0.34f * it.coerceIn(0f, 1f)) }
                                            update.title?.takeIf { it.isNotBlank() }?.let { activeTitle = it }
                                            update.detail?.takeIf { it.isNotBlank() }?.let { activeDetail = it }
                                            val thumbFile = update.thumbnail
                                            if (thumbFile != null && activePicture == null) {
                                                val decoded = withContext(Dispatchers.IO) { decodeThumbnail(thumbFile) }
                                                if (itemOpen.get() && decoded != null) activePicture = decoded
                                            }
                                        }
                                    },
                                ) {
                                    onImport(Uri.fromFile(file), isAlightShare(candidate))
                                }
                                titleRef.get()?.let { latestTitle = it }
                                templateRef.get()?.let { latestTemplate = it }
                                if (resultId != null) {
                                    importedId = resultId
                                    importedIsTemplate = latestTemplate
                                    importedCount++
                                    lastImportedTitle = latestTitle
                                    activeTitle = latestTitle
                                    reportRef.get()?.takeIf { it.sections.isNotEmpty() }?.let { reports = reports + it.copy(community = null) }
                                    if (activePicture == null) {
                                        val thumbFile = withContext(Dispatchers.IO) {
                                            ProjectStore(context).thumbnailFile(resultId).takeIf { it.exists() }
                                        }
                                        if (thumbFile != null) {
                                            val decoded = withContext(Dispatchers.IO) { decodeThumbnail(thumbFile) }
                                            if (decoded != null) activePicture = decoded
                                        }
                                    }
                                }
                                bump(1f)
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            val reason = when (e) {
                                is ImportFailed -> e.text.resolve(context)
                                is ProjectLinkImportFailure -> e.detail
                                is MobileDataRefused -> context.getString(R.string.mobile_data_refused)
                                else -> context.getString(R.string.community_download_failed)
                            }
                            failed += candidate to reason
                        } finally {
                            itemOpen.set(false)
                            http?.abort()
                            active = null
                        }
                    }
                    when {
                        failed.isEmpty() -> {
                            progress = 1f
                            finishing = true
                            delay(180)
                            step = LinkDialogStep.Done
                        }
                        batch -> {
                            failures = failed
                            ticked = failed.mapTo(linkedSetOf()) { it.first }
                            failure = null
                            step = LinkDialogStep.Failed
                        }
                        else -> {
                            failure = failed.single().second
                            step = LinkDialogStep.Failed
                        }
                    }
                } finally {
                    finishing = false
                    importJob = null
                }
            }
        }
    }
}

@Composable
private fun ResolverModeSelector(selected: AlightResolverMode, enabled: Boolean, onSelect: (AlightResolverMode) -> Unit) {
    val options = listOf(
        AlightResolverMode.Auto to "Auto",
        AlightResolverMode.Official to "Cloudflare ≤5MB",
        AlightResolverMode.Public to "Publik ≤256MB",
    )
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            options.forEach { (mode, label) ->
                val active = mode == selected
                val pillShape = RoundedCornerShape(10.dp)
                Box(
                    Modifier.weight(1f).heightIn(min = 34.dp).clip(pillShape)
                        .background(if (active) Am.AccentDeep else Am.HomePanel)
                        .border(1.dp, if (active) Am.Accent else Am.HomeLine, pillShape)
                        .clickable(enabled = enabled, role = Role.RadioButton) { onSelect(mode) }
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        color = if (active) Am.Accent else Am.HomeMid,
                        fontSize = 11.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Text(
            "Resolver: resolver.openmotionapp.my.id",
            color = Am.HomeDim,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Suppress("DEPRECATION")
@Composable
internal fun ProjectLinkDialog(
    onDismiss: () -> Unit,
    initialValue: String = "",
    onOpen: (String, Boolean) -> Unit = { _, _ -> },
    httpFor: (URI) -> TrustedHttp = ::projectFileHttp,
    parseLink: (String) -> URI? = ::projectFileLink,
    onImport: suspend (Uri, Boolean) -> String?,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val flow = remember(initialValue) { ProjectLinkFlow(context, scope, initialValue, httpFor, parseLink, onImport) }
    DisposableEffect(flow) { onDispose { flow.dispose() } }
    LaunchedEffect(flow) { flow.begin() }
    val close: () -> Unit = {
        flow.cancel()
        onDismiss()
    }
    val bodyScroll = rememberScrollState()
    val shape = RoundedCornerShape(16.dp)
    val animatedProgress by animateFloatAsState(
        targetValue = flow.progress.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing),
        label = "linkImportProgress",
    )
    val percent = (animatedProgress * 100f).roundToInt().coerceIn(0, 100)

    AppDialog(
        onDismissRequest = close,
        modifier = projectQrDropTarget(!flow.busy && flow.step == LinkDialogStep.Input, flow::scan),
        properties = DialogProperties(dismissOnClickOutside = flow.step != LinkDialogStep.Running),
        title = {
            when (flow.step) {
                LinkDialogStep.Done -> Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(30.dp).background(Am.Accent, CircleShape), Alignment.Center) {
                        Icon(PanelIcons.Check, null, Modifier.size(18.dp), tint = Am.OnAccent)
                    }
                    Text(
                        if (flow.importedCount <= 1) stringResource(R.string.project_link_imported, flow.lastImportedTitle.ifBlank { flow.activeTitle })
                        else pluralStringResource(R.plurals.project_link_imported_many, flow.importedCount, flow.importedCount),
                        color = Am.Navy, fontWeight = FontWeight.SemiBold, fontSize = 19.sp, textAlign = TextAlign.Start,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
                LinkDialogStep.Failed -> Text(
                    stringResource(R.string.project_link_qr_failed),
                    color = Am.Navy, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, textAlign = TextAlign.Center,
                )
                else -> Text(
                    stringResource(R.string.project_link_import),
                    color = Am.Navy, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, textAlign = TextAlign.Center,
                )
            }
        },
        text = {
            AnimatedContent(
                flow.step,
                transitionSpec = { fadeIn(Motion.enter()) togetherWith fadeOut(Motion.exit()) },
                label = "linkDialogStep",
            ) { current ->
                when (current) {
                    LinkDialogStep.Input -> Column(
                        Modifier.fillMaxWidth().verticalScroll(bodyScroll),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        OutlinedTextField(
                            flow.value, flow::edit,
                            Modifier.fillMaxWidth().onPreviewKeyEvent { key ->
                                if (flow.busy || key.type != KeyEventType.KeyDown || key.key != Key.V || !(key.isCtrlPressed || key.isMetaPressed)) return@onPreviewKeyEvent false
                                val picture = app.absentmotion.platform.clipboardPicture(context) ?: return@onPreviewKeyEvent false
                                flow.scan(listOf(picture))
                                true
                            },
                            shape = shape,
                            label = { Text(stringResource(R.string.project_link_url), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            trailingIcon = {
                                IconButton(
                                    onClick = { flow.paste(clipboard.getText()?.text.orEmpty()) },
                                    enabled = !flow.busy,
                                ) {
                                    Icon(
                                        ChromeIcons.Paste,
                                        stringResource(R.string.project_link_paste),
                                        Modifier.size(20.dp),
                                        tint = Am.Navy,
                                    )
                                }
                            },
                            textStyle = TextStyle(fontSize = 15.sp, textDirection = TextDirection.Ltr).withUiFont(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                            singleLine = true, enabled = !flow.busy,
                            isError = flow.failure != null || flow.value.isNotBlank() && flow.link == null,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = Am.HomeInk, unfocusedTextColor = Am.HomeInk,
                                errorTextColor = Am.HomeInk, disabledTextColor = Am.HomeMid,
                                cursorColor = Am.Navy, errorCursorColor = Am.Navy,
                                focusedLabelColor = Am.Navy, unfocusedLabelColor = Am.HomeMid,
                                errorLabelColor = Am.HomeMid, disabledLabelColor = Am.HomeMid,
                                focusedBorderColor = Am.Navy, unfocusedBorderColor = Am.HomeMid.copy(alpha = 0.65f),
                                focusedContainerColor = Am.HomeBg, unfocusedContainerColor = Am.HomeBg,
                                disabledContainerColor = Am.HomeBg, errorContainerColor = Am.HomeBg,
                            ),
                        )
                        if (flow.link?.let(::isAlightShare) == true || flow.qrLinks.any(::isAlightShare) || flow.resolverMode != AlightResolverMode.Auto) {
                            ResolverModeSelector(flow.resolverMode, enabled = !flow.busy) { flow.resolverMode = it }
                        }
                        flow.preview?.let { LinkPreviewCard(it, flow.picture) }
                        flow.failure?.let { Text(it, color = Am.HomeInk) }
                        if (flow.scanning || flow.lookingUp) {
                            LinearProgressIndicator(Modifier.fillMaxWidth(), color = Am.Accent, trackColor = Am.HomeLine)
                        }
                        if (flow.failures.isNotEmpty()) {
                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(stringResource(R.string.project_link_qr_failed), color = Am.Navy, fontWeight = FontWeight.SemiBold)
                                for ((candidate, reason) in flow.failures) {
                                    Text(candidate.toString(), color = Am.HomeInk, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text(reason, color = Am.HomeMid, fontSize = 12.sp)
                                }
                            }
                        }
                        if (flow.qrLinks.isNotEmpty()) {
                            Text(stringResource(R.string.project_link_qr_found, flow.qrLinks.size), color = Am.Navy, fontWeight = FontWeight.SemiBold)
                            for (candidate in flow.qrLinks) {
                                val card = flow.qrPreviews[candidate]
                                ProjectQrRow(card?.first?.title ?: projectQrLabel(candidate), card?.second, candidate in flow.ticked, !flow.busy) { checked -> flow.tick(candidate, checked) }
                            }
                        }
                    }

                    LinkDialogStep.Running -> Column(
                        Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        LinkProjectCard(flow.activeTitle.ifBlank { "…" }, flow.activeDetail, flow.activePicture)
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            LinearProgressIndicator(
                                progress = { animatedProgress },
                                modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                                color = Am.Accent,
                                trackColor = Am.HomeLine,
                                strokeCap = StrokeCap.Round,
                                gapSize = 0.dp,
                                drawStopIndicator = {},
                            )
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                val left = when {
                                    flow.batchCount > 1 -> "${flow.batchIndex + 1} / ${flow.batchCount}"
                                    flow.downloadTotal > 0L && flow.progress < 0.65f -> stringResource(R.string.update_progress, formatBytes(flow.downloadDone), formatBytes(flow.downloadTotal))
                                    else -> ""
                                }
                                Text(left, Modifier.weight(1f), color = Am.HomeMid, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    "$percent%",
                                    Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                                    color = Am.Navy, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                    }

                    LinkDialogStep.Done -> Column(
                        Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        LinkProjectCard(flow.lastImportedTitle.ifBlank { flow.activeTitle.ifBlank { "…" } }, flow.activeDetail, flow.activePicture)
                        if (flow.reports.isNotEmpty()) Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())) { ImportReports(flow.reports) }
                    }

                    LinkDialogStep.Failed -> Column(
                        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (flow.failures.isNotEmpty()) {
                            for ((candidate, reason) in flow.failures) {
                                Text(candidate.toString(), color = Am.HomeInk, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(reason, color = Am.HomeMid, fontSize = 13.sp)
                            }
                        } else {
                            flow.failure?.let { Text(it, color = Am.HomeInk) }
                        }
                    }
                }
            }
        },
        dismissButton = when (flow.step) {
            LinkDialogStep.Input -> { { DialogPill(stringResource(R.string.cancel), primary = false, onClick = close) } }
            LinkDialogStep.Running -> null
            LinkDialogStep.Done -> if (flow.importedId != null) { { DialogPill(stringResource(R.string.action_close), primary = false, onClick = onDismiss) } } else null
            LinkDialogStep.Failed -> { { DialogPill(stringResource(R.string.action_close), primary = false, onClick = close) } }
        },
        confirmButton = {
            when (flow.step) {
                LinkDialogStep.Input -> DialogPill(
                    if (flow.qrLinks.isEmpty()) stringResource(R.string.desk_import) else stringResource(R.string.project_link_qr_import_count, flow.chosen.size),
                    enabled = flow.chosen.isNotEmpty() && !flow.busy,
                    onClick = flow::startImport,
                )
                LinkDialogStep.Running -> DialogPill(stringResource(R.string.cancel), primary = false, enabled = !flow.finishing, onClick = close)
                LinkDialogStep.Done -> {
                    val target = flow.importedId
                    if (target != null) {
                        DialogPill(stringResource(R.string.open)) {
                            onDismiss()
                            onOpen(target, flow.importedIsTemplate)
                        }
                    } else {
                        DialogPill(stringResource(R.string.action_close), primary = false, onClick = onDismiss)
                    }
                }
                LinkDialogStep.Failed -> DialogPill(stringResource(R.string.community_try_again), onClick = flow::retry)
            }
        },
        containerColor = Am.Card,
    )
}

internal fun projectQrLabel(link: URI): String =
    if (isAlightShare(link)) link.host.orEmpty()
    else link.path.orEmpty().substringAfterLast('/').ifBlank { link.host.orEmpty() }

@Composable
private fun ProjectQrRow(title: String, picture: ImageBitmap?, checked: Boolean, enabled: Boolean, onChecked: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(10.dp)).background(Am.HomeBg)
            .toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChecked)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(
            checked, null, enabled = enabled,
            colors = CheckboxDefaults.colors(checkedColor = Am.Navy, uncheckedColor = Am.HomeMid, checkmarkColor = Am.OnNavy),
        )
        if (picture != null) {
            Image(picture, null, Modifier.size(42.dp).clip(RoundedCornerShape(6.dp)), contentScale = ContentScale.Fit)
        }
        Text(title, Modifier.weight(1f), color = Am.HomeInk, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun LinkPreviewCard(preview: AlightLinkPreview, picture: ImageBitmap?) {
    LinkProjectCard(preview.title, preview.description, picture)
}

@Composable
private fun LinkProjectCard(title: String, detail: String?, picture: ImageBitmap?) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier.fillMaxWidth().background(Am.HomeBg, shape).padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val thumb = Modifier.size(76.dp).clip(RoundedCornerShape(10.dp))
        if (picture != null) Image(picture, null, thumb, contentScale = ContentScale.Fit)
        else Box(thumb.background(Am.HomePanel), contentAlignment = Alignment.Center) {
            Icon(HomeIcons.Link, null, Modifier.size(24.dp), tint = Am.HomeMid)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, color = Am.HomeInk, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            detail?.let { Text(it, color = Am.HomeMid, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 3, overflow = TextOverflow.Ellipsis) }
        }
    }
}
