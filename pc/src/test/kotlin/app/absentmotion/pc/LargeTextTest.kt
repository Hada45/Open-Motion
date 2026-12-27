package app.absentmotion.pc

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.absentmotion.R
import app.absentmotion.desk.Strings
import app.absentmotion.export.ExportClock
import app.absentmotion.export.ExportKind
import app.absentmotion.export.ThermalLevel
import app.absentmotion.library.AppSettings
import app.absentmotion.library.SavedSize
import app.absentmotion.platform.Context
import app.absentmotion.tools.findMediaLink
import app.absentmotion.ui.editor.*
import app.absentmotion.ui.export.*
import app.absentmotion.ui.home.*
import app.absentmotion.ui.theme.Am
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.junit.Test
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO

@OptIn(ExperimentalTestApi::class)
class LargeTextTest {
    private val shots = File("build/ui-shots/large-text").also { it.mkdirs() }

    private fun speak(folder: String) {
        val load = Strings::class.java.getDeclaredMethod("load", File::class.java).apply { isAccessible = true }
        load.invoke(Strings, Strings.resDir().resolve("values/strings.xml"))
        if (folder.isNotEmpty()) load.invoke(Strings, Strings.resDir().resolve("$folder/strings.xml"))
    }

    private fun s(id: Int) = Strings.get(id)

    @Test fun pictures() {
        System.setProperty("am.data", File("build/large-text-data").also { it.deleteRecursively(); it.mkdirs() }.absolutePath)
        val before = Locale.getDefault()
        try {
            for ((tag, folder, locale) in listOf(Triple("en", "", Locale.US), Triple("de", "values-de", Locale.GERMANY))) for (font in listOf(1f, 1.3f, 2f)) {
                Locale.setDefault(locale)
                speak(folder)
                val settings = AppSettings(Context())
                settings.savedSizes = listOf(SavedSize("Instagram Reel", 1080, 1920))
                val form = Form(settings.newProject, emptyList(), app.absentmotion.ui.home.DefaultNames(Context()), false)
                runSkikoComposeUiTest(size = Size(2280f, 3600f), density = Density(2f)) {
                    mainClock.autoAdvance = false
                    setContent {
                        CompositionLocalProvider(LocalDensity provides Density(2f, font)) {
                            Row(Modifier.fillMaxSize().background(Am.SheetBg), Arrangement.spacedBy(30.dp)) {
                                Column(Modifier.width(360.dp), Arrangement.spacedBy(8.dp)) { export() }
                                Column(Modifier.width(360.dp), Arrangement.spacedBy(8.dp)) { home(settings, form) }
                                Column(Modifier.width(360.dp), Arrangement.spacedBy(8.dp)) { editor() }
                            }
                        }
                    }
                    mainClock.advanceTimeBy(1500)
                    ImageIO.write(onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage(), "png", File(shots, "$tag-$font.png"))
                }
            }
        } finally {
            Locale.setDefault(before)
            speak("")
        }
    }

    @androidx.compose.runtime.Composable
    private fun export() {
        InfoRow(s(R.string.export_available_space), "12.4 GB · " + s(R.string.export_space_not_enough), true)
        InfoRow(s(R.string.export_estimated_time), "2:35", false)
        OptionCard(true, true, null, s(R.string.export_kind_video), "MP4 · 1080 × 1920 · 30 fps", null, {}, {}, Modifier)
        for (kind in ExportKind.entries) OptionCard(false, true, null, s(kind.title()), null, null, {}, {}, Modifier)
        NavRow(s(R.string.export_audio_settings), s(R.string.export_no_sound_yet), {})
        TemplateToggle(true, {}, {})
        Box(Modifier.fillMaxWidth().height(520.dp).background(Am.Navy)) {
            RunningPanel(Phase.Running(ExportKind.Video, Job(), ExportClock(null)), ThermalLevel.entries.last(), null, {})
        }
    }

    @androidx.compose.runtime.Composable
    private fun home(settings: AppSettings, form: Form) {
        PickCard(null, false, true) {}
        PickCard(null, true, true) {}
        Box(Modifier.width(211.dp).background(Am.Card)) { SortRow(s(R.string.home_sort_date), true) {} }
        Column(Modifier.width(270.dp).background(Am.Card)) {
            MenuRow(s(R.string.home_duplicate_asset), HomeIcons.Duplicate, {})
            MenuRow(s(R.string.home_recently_deleted), HomeIcons.Delete, {})
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            for (handle in 0..1) Stepper(s(if (handle == 0) R.string.tools_start else R.string.tools_end), 72_500_000, 90_000_000, true, handle == 0, {}, {}, {}, Modifier.weight(1f))
        }
        for (id in listOf("compress", "slowmo", "importer")) CustomizeRow(id, true, Modifier, {}) {}
        BarText(Strings.get(R.string.compress_failed, "The video format of this file is not supported by this phone."), Am.Accent)
        LinkCard(null, Check.Idle, null, true)
        LinkCard(findMediaLink("https://youtu.be/dQw4w9WgXcQ"), Check.Failed(R.string.downloader_nothing_to_paste), null, true)
        DownloadBar(Fetch.Failed(R.string.downloader_engine_unavailable), true, {}, {}, {}, {})
        SavedSizeStrip(form, settings, true) {}
    }

    @androidx.compose.runtime.Composable
    private fun editor() {
        Column(Modifier.width(220.dp).background(Am.Panel)) {
            app.absentmotion.ui.editor.MenuRow(s(R.string.menu_save_to_my_assets))
            app.absentmotion.ui.editor.MenuRow(s(R.string.menu_flip_horizontally), subText = s(R.string.animation_replaces_transition))
        }
        Box(Modifier.background(Am.Panel)) { ProjectToolsPreview { } }
        Row(Modifier.background(Am.Button), Arrangement.spacedBy(6.dp)) {
            for (label in listOf(R.string.layer_tool_fill_color, R.string.layer_tool_frame_shadow, R.string.layer_tool_opacity_blend, R.string.layer_tool_transform, R.string.layer_tool_effects))
                Box(Modifier.width(64.dp)) { RailButton(PanelIcons.Star, s(label), false) {} }
        }
        for (row in listOf(R.string.layer_tool_fill_color, R.string.layer_tool_frame_shadow, R.string.layer_tool_opacity_blend, R.string.layer_tool_transform, R.string.layer_tool_camera_options, R.string.layer_tool_draw_on_layer, R.string.beat_markers_title, R.string.auto_captions).chunked(4)) {
            Row(Modifier.fillMaxWidth().height(68.dp).background(Am.Panel), Arrangement.spacedBy(6.dp)) {
                for (label in row) ToolButton(Tool(label, PanelIcons.Star, 18.1f), Modifier.weight(1f))
            }
        }
    }
}
