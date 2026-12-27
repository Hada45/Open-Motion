package app.absentmotion.pc

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class RowOrderTest {
    private class Rows(val name: String, val file: String, val from: String, val to: String, val old: String, val upwards: Boolean = false, val closed: Boolean = false, val without: String = "")

    private val token = Regex("""R\.(?:string|plurals)\.(\w+)|\b((?!(?:Menu|Switch|Action|Setting|Pick|Sort)?Row\b)\w+Rows?)\(""")

    private val lists = listOf(
        Rows("theme and appearance rows", "ui/home/SettingsDrawer.kt", "fun CustomizationAppearanceRows(settings", "\n}\n", "ThemeRow HomePictureRows AccentRow FontRow", closed = true),
        Rows("customization rows", "ui/home/SettingsDrawer.kt", "fun CustomizationBehaviorRows(settings", "\n}\n", "settings_scrim_closes settings_allow_landscape settings_computer_layout settings_quick_customize tools_customize"),
        Rows("editor rows", "ui/home/SettingsDrawer.kt", "fun EditorBehaviorRows(settings", "\n}\n", "DurationRow settings_timeline_snap settings_legacy_rotation_dial settings_vibration settings_scrub_snap settings_transition_in_preview settings_packs_in_categories settings_drag_past_edge settings_discord_status", closed = true),
        Rows("editor page on computers", "ui/home/SettingsDrawer.kt", "fun EditorRows(settings", "\n}\n", "EditorBehaviorRows EditorEmojiRow"),
        Rows("project rows", "ui/home/SettingsDrawer.kt", "fun ProjectFileRows(settings", "\n}\n", "settings_open_xml settings_keep_media_copies", closed = true),
        Rows("projects page on computers", "ui/home/SettingsDrawer.kt", "fun ProjectsSettings(settings", "\n}\n", "settings_open_xml settings_keep_media_copies ExportFolderRows DemoModeRow settings_ask_mobile_data AiRows AiGpuRow"),
        Rows("theme menu", "ui/home/SettingsDrawer.kt", "fun ThemeRow(settings", "if (making)", "settings_theme_read_failed PickerRow theme_select settings_import_theme theme_create"),
        Rows("customization page", "ui/home/SettingsPage.kt", "SettingsSection.Customization -> {", "SettingsSection.Editor -> {", "CustomizationAppearanceRows CustomizationBehaviorRows"),
        Rows("editor page", "ui/home/SettingsPage.kt", "SettingsSection.Editor -> {", "SettingsSection.Playback -> {", "EditorBehaviorRows EditorEmojiRow"),
        Rows("projects page", "ui/home/SettingsPage.kt", "SettingsSection.Projects -> {", "SettingsSection.Ai ->", "ProjectFileRows ExportFolderRows MobileDataRow"),
        Rows("layer menu", "ui/editor/EditorMenus.kt", "fun LayerMenu(state", "internal object DropOrRise", "menu_save_to_my_assets menu_flip_horizontally menu_flip_vertically layer_tool_crop menu_fit_to_canvas menu_fill_the_canvas menu_stretch_to_canvas menu_follow_camera menu_ignore_camera menu_release_clipping_mask menu_create_clipping_mask layer_tool_ungroup menu_convert_to_outline menu_extract_audio draw_title_track_motion menu_remove_proxy menu_create_proxy menu_mark_beats beat_link menu_remove_all_bookmarks media_info"),
        Rows("project settings", "ui/editor/EditorMenus.kt", "private fun SettingsPanel(state", "private fun GroupSettingsPanel", "action_close action_close AspectRow menu_asset_resolution menu_resolution menu_frame_rate menu_background menu_custom version_history earlier_versions menu_precompose menu_retiming preview_quality timeline_auto_scroll audio_choice_on audio_choice_off audio_choice_on audio_choice_off"),
        Rows("effects panel menu", "ui/editor/panels/EffectsPanel.kt", "TransformOrigin(0f, 1f)) {", "\n                }\n            }\n", "effects_copy_effects effects_paste_effect effects_paste_effects", upwards = true),
        Rows("transform panel menu", "ui/editor/LayerTools.kt", "val menuExtra:", "\n    }\n", "a11y_tab_pivot transform_enable_xyz_rotation transform_3d_rotation transform_free_rotate", upwards = true),
        Rows("project card menu", "ui/home/HomeScreen.kt", "R.string.home_more", "\n}\n", "export home_duplicate_asset home_duplicate home_collect_media version_history send_to_device home_delete_asset delete"),
        Rows("File menu on computers", "desk/DeskMenu.kt", "t(R.string.desk_menu_file)", "t(R.string.history_edit), children", "desk_menu_new_project settings desk_menu_import_media desk_menu_import_project project_link_import desk_menu_link_folder desk_menu_unlink_folder export desk_menu_close_project", without = "desk_export_quit"),
        Rows("Edit menu on computers", "desk/DeskMenu.kt", "t(R.string.history_edit), children", "t(R.string.desk_menu_view)", "draw_undo draw_redo desk_menu_cut_layer desk_menu_copy_layer desk_menu_paste_layer menu_paste_style menu_paste_style style_options home_duplicate timeline_split a11y_trim_start a11y_trim_end beat_markers_title beat_link quick_effects_title delete"),
        Rows("audio export formats", "export/ExportOptions.kt", "enum class AudioFormat", "\n}\n", "export_audio_wav16 export_audio_wav24 export_audio_flac export_audio_m4a export_audio_ogg export_audio_mp3"),
    )

    @Test
    fun rowsOf571StayWhereTheyWere() {
        for (list in lists) {
            val text = File("../shared/kotlin/app/absentmotion/${list.file}").readText().replace("\r\n", "\n")
            val start = text.indexOf(list.from)
            check(start >= 0) { "${list.name}: '${list.from}' is gone, point this test at the list again" }
            val end = text.indexOf(list.to, start + list.from.length).takeIf { it >= 0 } ?: text.length
            val now = token.findAll(text.substring(start + list.from.length, end)).map { it.groupValues[1].ifEmpty { it.groupValues[2] } }.filter { it != list.without }.toList()
            val old = list.old.split(' ')
            assertEquals(list.name, old, when {
                list.closed -> now
                list.upwards -> now.takeLast(old.size)
                else -> now.take(old.size)
            })
        }
    }
}
