package app.absentmotion.ui.theme

import androidx.compose.runtime.getValue
import app.absentmotion.globalState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

data class Palette(
    val TopBar: Color,
    val PreviewBg: Color,
    val TimelineBg: Color,
    val Panel: Color,
    val PanelInset: Color,
    val Button: Color,
    val Field: Color,
    val FieldHi: Color,
    val Chosen: Color,
    val Well: Color,
    val Deepest: Color,
    val Line: Color,
    val MenuLine: Color,
    val KeyDigit: Color,
    val KeySymbol: Color,
    val Scrim: Color,
    val PressEditor: Color,
    val OnDark: Color,
    val OnDarkDim: Color,
    val Caption: Color,
    val Faint: Color,
    val Inactive: Color,
    val OnScrim: Color,
    val Accent: Color,
    val AccentLit: Color,
    val AccentGlow: Color,
    val AccentDeep: Color,
    val OnAccent: Color,
    val Cool: Color,
    val CoolDeep: Color,
    val Gold: Color,
    val Favorite: Color,
    val Warning: Color,
    val Bookmark: Color,
    val LayerBar: Color,
    val LayerBarStripe: Color,
    val TextBar: Color,
    val TextBarStripe: Color,
    val AudioBar: Color,
    val AudioWave: Color,
    val OnBar: Color,
    val OnAudioBar: Color,
    val HomeBg: Color,
    val Card: Color,
    val SheetBg: Color,
    val Navy: Color,
    val HomeAccent: Color,
    val OnNavy: Color,
    val OnNavyAccent: Color,
    val NavyHi: Color,
    val NavyLine: Color,
    val HomeInk: Color,
    val HomeMid: Color,
    val HomeDim: Color,
    val HomeFaint: Color,
    val HomeLine: Color,
    val HomePanel: Color,
    val HomeDrawer: Color,
    val SwitchOff: Color,
    val Thumb: Color,
    val MenuScrim: Color,
    val PressHome: Color,
    val SelectionBorder: Color? = null,
    val SelectionHandle: Color? = null,
    val KeyDiamond: Color? = null,
) {
    fun toMap(): Map<String, Color> = linkedMapOf(
        "TopBar" to TopBar,
        "PreviewBg" to PreviewBg,
        "TimelineBg" to TimelineBg,
        "Panel" to Panel,
        "PanelInset" to PanelInset,
        "Button" to Button,
        "Field" to Field,
        "FieldHi" to FieldHi,
        "Chosen" to Chosen,
        "Well" to Well,
        "Deepest" to Deepest,
        "Line" to Line,
        "MenuLine" to MenuLine,
        "KeyDigit" to KeyDigit,
        "KeySymbol" to KeySymbol,
        "Scrim" to Scrim,
        "PressEditor" to PressEditor,
        "OnDark" to OnDark,
        "OnDarkDim" to OnDarkDim,
        "Caption" to Caption,
        "Faint" to Faint,
        "Inactive" to Inactive,
        "OnScrim" to OnScrim,
        "Accent" to Accent,
        "AccentLit" to AccentLit,
        "AccentGlow" to AccentGlow,
        "AccentDeep" to AccentDeep,
        "OnAccent" to OnAccent,
        "Cool" to Cool,
        "CoolDeep" to CoolDeep,
        "Gold" to Gold,
        "Favorite" to Favorite,
        "Warning" to Warning,
        "Bookmark" to Bookmark,
        "LayerBar" to LayerBar,
        "LayerBarStripe" to LayerBarStripe,
        "TextBar" to TextBar,
        "TextBarStripe" to TextBarStripe,
        "AudioBar" to AudioBar,
        "AudioWave" to AudioWave,
        "OnBar" to OnBar,
        "OnAudioBar" to OnAudioBar,
        "HomeBg" to HomeBg,
        "Card" to Card,
        "SheetBg" to SheetBg,
        "Navy" to Navy,
        "HomeAccent" to HomeAccent,
        "OnNavy" to OnNavy,
        "OnNavyAccent" to OnNavyAccent,
        "NavyHi" to NavyHi,
        "NavyLine" to NavyLine,
        "HomeInk" to HomeInk,
        "HomeMid" to HomeMid,
        "HomeDim" to HomeDim,
        "HomeFaint" to HomeFaint,
        "HomeLine" to HomeLine,
        "HomePanel" to HomePanel,
        "HomeDrawer" to HomeDrawer,
        "SwitchOff" to SwitchOff,
        "Thumb" to Thumb,
        "MenuScrim" to MenuScrim,
        "PressHome" to PressHome,
        "SelectionBorder" to (SelectionBorder ?: Accent),
        "SelectionHandle" to (SelectionHandle ?: OnDark),
        "KeyDiamond" to (KeyDiamond ?: Color.White),
    )

    companion object {
        val Names: List<String> = listOf(
            "TopBar",
            "PreviewBg",
            "TimelineBg",
            "Panel",
            "PanelInset",
            "Button",
            "Field",
            "FieldHi",
            "Chosen",
            "Well",
            "Deepest",
            "Line",
            "MenuLine",
            "KeyDigit",
            "KeySymbol",
            "Scrim",
            "PressEditor",
            "OnDark",
            "OnDarkDim",
            "Caption",
            "Faint",
            "Inactive",
            "OnScrim",
            "Accent",
            "AccentLit",
            "AccentGlow",
            "AccentDeep",
            "OnAccent",
            "Cool",
            "CoolDeep",
            "Gold",
            "Favorite",
            "Warning",
            "Bookmark",
            "LayerBar",
            "LayerBarStripe",
            "TextBar",
            "TextBarStripe",
            "AudioBar",
            "AudioWave",
            "OnBar",
            "OnAudioBar",
            "HomeBg",
            "Card",
            "SheetBg",
            "Navy",
            "HomeAccent",
            "OnNavy",
            "OnNavyAccent",
            "NavyHi",
            "NavyLine",
            "HomeInk",
            "HomeMid",
            "HomeDim",
            "HomeFaint",
            "HomeLine",
            "HomePanel",
            "HomeDrawer",
            "SwitchOff",
            "Thumb",
            "MenuScrim",
            "PressHome",
            "SelectionBorder",
            "SelectionHandle",
            "KeyDiamond",
        )

        fun from(colours: Map<String, Color>, base: Palette = AbsentMotion): Palette = Palette(
            TopBar = colours["TopBar"] ?: base.TopBar,
            PreviewBg = colours["PreviewBg"] ?: base.PreviewBg,
            TimelineBg = colours["TimelineBg"] ?: base.TimelineBg,
            Panel = colours["Panel"] ?: base.Panel,
            PanelInset = colours["PanelInset"] ?: base.PanelInset,
            Button = colours["Button"] ?: base.Button,
            Field = colours["Field"] ?: base.Field,
            FieldHi = colours["FieldHi"] ?: base.FieldHi,
            Chosen = colours["Chosen"] ?: base.Chosen,
            Well = colours["Well"] ?: base.Well,
            Deepest = colours["Deepest"] ?: base.Deepest,
            Line = colours["Line"] ?: base.Line,
            MenuLine = colours["MenuLine"] ?: base.MenuLine,
            KeyDigit = colours["KeyDigit"] ?: base.KeyDigit,
            KeySymbol = colours["KeySymbol"] ?: base.KeySymbol,
            Scrim = colours["Scrim"] ?: base.Scrim,
            PressEditor = colours["PressEditor"] ?: base.PressEditor,
            OnDark = colours["OnDark"] ?: base.OnDark,
            OnDarkDim = colours["OnDarkDim"] ?: base.OnDarkDim,
            Caption = colours["Caption"] ?: base.Caption,
            Faint = colours["Faint"] ?: base.Faint,
            Inactive = colours["Inactive"] ?: base.Inactive,
            OnScrim = colours["OnScrim"] ?: base.OnScrim,
            Accent = colours["Accent"] ?: base.Accent,
            AccentLit = colours["AccentLit"] ?: base.AccentLit,
            AccentGlow = colours["AccentGlow"] ?: base.AccentGlow,
            AccentDeep = colours["AccentDeep"] ?: base.AccentDeep,
            OnAccent = colours["OnAccent"] ?: base.OnAccent,
            Cool = colours["Cool"] ?: base.Cool,
            CoolDeep = colours["CoolDeep"] ?: base.CoolDeep,
            Gold = colours["Gold"] ?: base.Gold,
            Favorite = colours["Favorite"] ?: colours["Gold"] ?: base.Favorite,
            Warning = colours["Warning"] ?: base.Warning,
            Bookmark = colours["Bookmark"] ?: base.Bookmark,
            LayerBar = colours["LayerBar"] ?: base.LayerBar,
            LayerBarStripe = colours["LayerBarStripe"] ?: base.LayerBarStripe,
            TextBar = colours["TextBar"] ?: base.TextBar,
            TextBarStripe = colours["TextBarStripe"] ?: base.TextBarStripe,
            AudioBar = colours["AudioBar"] ?: base.AudioBar,
            AudioWave = colours["AudioWave"] ?: base.AudioWave,
            OnBar = colours["OnBar"] ?: base.OnBar,
            OnAudioBar = colours["OnAudioBar"] ?: base.OnAudioBar,
            HomeBg = colours["HomeBg"] ?: base.HomeBg,
            Card = colours["Card"] ?: base.Card,
            SheetBg = colours["SheetBg"] ?: base.SheetBg,
            Navy = colours["Navy"] ?: base.Navy,
            HomeAccent = colours["HomeAccent"] ?: base.HomeAccent,
            OnNavy = colours["OnNavy"] ?: base.OnNavy,
            OnNavyAccent = colours["OnNavyAccent"] ?: base.OnNavyAccent,
            NavyHi = colours["NavyHi"] ?: base.NavyHi,
            NavyLine = colours["NavyLine"] ?: base.NavyLine,
            HomeInk = colours["HomeInk"] ?: base.HomeInk,
            HomeMid = colours["HomeMid"] ?: base.HomeMid,
            HomeDim = colours["HomeDim"] ?: base.HomeDim,
            HomeFaint = colours["HomeFaint"] ?: base.HomeFaint,
            HomeLine = colours["HomeLine"] ?: base.HomeLine,
            HomePanel = colours["HomePanel"] ?: base.HomePanel,
            HomeDrawer = colours["HomeDrawer"] ?: base.HomeDrawer,
            SwitchOff = colours["SwitchOff"] ?: base.SwitchOff,
            Thumb = colours["Thumb"] ?: base.Thumb,
            MenuScrim = colours["MenuScrim"] ?: base.MenuScrim,
            PressHome = colours["PressHome"] ?: base.PressHome,
            SelectionBorder = colours["SelectionBorder"]?.takeIf { it != (colours["Accent"] ?: base.Accent) },
            SelectionHandle = colours["SelectionHandle"]?.takeIf { it != (colours["OnDark"] ?: base.OnDark) },
            KeyDiamond = colours["KeyDiamond"]?.takeIf { it != Color.White },
        )

        val AbsentMotion = Palette(
            TopBar = Color(0xFF21252D),
            PreviewBg = Color(0xFF13151A),
            TimelineBg = Color(0xFF1B1E24),
            Panel = Color(0xFF232730),
            PanelInset = Color(0xFF262B35),
            Button = Color(0xFF2A2F3A),
            Field = Color(0xFF2D3340),
            FieldHi = Color(0xFF353C4B),
            Chosen = Color(0xFF3D4556),
            Well = Color(0xFF171A20),
            Deepest = Color(0xFF0E1014),
            Line = Color(0xFF2E3440),
            MenuLine = Color(0xFF292F3B),
            KeyDigit = Color(0xFF3B4354),
            KeySymbol = Color(0xFF2B313E),
            Scrim = Color(0xF20E1014),
            PressEditor = Color(0x1CFFFFFF),
            OnDark = Color(0xFFE6EAF2),
            OnDarkDim = Color(0xFFA4AEBF),
            Caption = Color(0xFFBCC5D4),
            Faint = Color(0xFF848E9F),
            Inactive = Color(0xFF5A6375),
            OnScrim = Color(0xFFFFFFFF),
            Accent = Color(0xFF38BDF8),
            AccentLit = Color(0xFF67CEFA),
            AccentGlow = Color(0xFF8CDCFD),
            AccentDeep = Color(0xFF14384A),
            OnAccent = Color(0xFF08131C),
            Cool = Color(0xFF70AEFC),
            CoolDeep = Color(0xFF1E345C),
            Gold = Color(0xFFEBC158),
            Favorite = Color(0xFFF5C84C),
            Warning = Color(0xFFFF8093),
            Bookmark = Color(0xFFA78BFA),
            LayerBar = Color(0xFF172A33),
            LayerBarStripe = Color(0xFF1C333E),
            TextBar = Color(0xFF2C2618),
            TextBarStripe = Color(0xFF352E1D),
            AudioBar = Color(0xFF1A243A),
            AudioWave = Color(0xFF7CB1F9),
            OnBar = Color(0xFFE6EDF5),
            OnAudioBar = Color(0xFFE6EEFA),
            HomeBg = Color(0xFFF4F6FA),
            Card = Color(0xFFFFFFFF),
            SheetBg = Color(0xFFECEFF5),
            Navy = Color(0xFF111622),
            HomeAccent = Color(0xFF007EA7),
            OnNavy = Color(0xFFFFFFFF),
            OnNavyAccent = Color(0xFF00D4FF),
            NavyHi = Color(0xFF222A3C),
            NavyLine = Color(0xFF2C354A),
            HomeInk = Color(0xFF0E131D),
            HomeMid = Color(0xFF465063),
            HomeDim = Color(0xFF556075),
            HomeFaint = Color(0xFFA6B0C2),
            HomeLine = Color(0xFFD5DCE6),
            HomePanel = Color(0xFFE6EAF2),
            HomeDrawer = Color(0xFFFAFBFE),
            SwitchOff = Color(0xFFB0B9C9),
            Thumb = Color(0xFFFFFFFF),
            MenuScrim = Color(0xCCF4F6FA),
            PressHome = Color(0x12000000),
        )

        val Dark = AbsentMotion.copy(
            HomeBg = Color(0xFF0B0D12),
            Card = Color(0xFF161A24),
            SheetBg = Color(0xFF11141C),
            Navy = Color(0xFFF4F6FA),
            HomeAccent = Color(0xFF00D4FF),
            OnNavy = Color(0xFF07080B),
            OnNavyAccent = Color(0xFF006B8F),
            NavyHi = Color(0xFFDCE2EE),
            NavyLine = Color(0xFFC2CBD9),
            HomeInk = Color(0xFFF4F6FA),
            HomeMid = Color(0xFFB0B8C8),
            HomeDim = Color(0xFF929CB0),
            HomeFaint = Color(0xFF616A7D),
            HomeLine = Color(0xFF232938),
            HomePanel = Color(0xFF1D2230),
            HomeDrawer = Color(0xFF11141C),
            SwitchOff = Color(0xFF343C4E),
            Thumb = Color(0xFFF4F6FA),
            MenuScrim = Color(0xCC07080B),
            PressHome = Color(0x14FFFFFF),
        )

        val Daylight = Palette(
            TopBar = Color(0xFFFFFFFF),
            PreviewBg = Color(0xFFDDE0E6),
            TimelineBg = Color(0xFFE9EBEF),
            Panel = Color(0xFFF6F7F9),
            PanelInset = Color(0xFFECEEF2),
            Button = Color(0xFFE4E7EC),
            Field = Color(0xFFEEF0F5),
            FieldHi = Color(0xFFE2E6EC),
            Chosen = Color(0xFFD2D8E1),
            Well = Color(0xFFE3E6EB),
            Deepest = Color(0xFFC6CBD4),
            Line = Color(0xFFDCE0E7),
            MenuLine = Color(0xFFE6E9EE),
            KeyDigit = Color(0xFFE9ECF1),
            KeySymbol = Color(0xFFDDE1E8),
            Scrim = Color(0xF2121317),
            PressEditor = Color(0x12000000),
            OnDark = Color(0xFF1B1E24),
            OnDarkDim = Color(0xFF566070),
            Caption = Color(0xFF465060),
            Faint = Color(0xFF727A8A),
            Inactive = Color(0xFFA9B0BC),
            OnScrim = Color(0xFFFFFFFF),
            Accent = Color(0xFF03649A),
            AccentLit = Color(0xFF0284C7),
            AccentGlow = Color(0xFF075985),
            AccentDeep = Color(0xFFBAE6FD),
            OnAccent = Color(0xFFFFFFFF),
            Cool = Color(0xFF1A5BA8),
            CoolDeep = Color(0xFFBCD6F4),
            Gold = Color(0xFFA56A00),
            Favorite = Color(0xFFAE7200),
            Warning = Color(0xFFB91F28),
            Bookmark = Color(0xFFD0357F),
            LayerBar = Color(0xFF5BB4A0),
            LayerBarStripe = Color(0xFF52AB97),
            TextBar = Color(0xFFE8B64C),
            TextBarStripe = Color(0xFFDFAC40),
            AudioBar = Color(0xFF6A58C8),
            AudioWave = Color(0xFFD2CBF7),
            OnBar = Color(0xFF121316),
            OnAudioBar = Color(0xFFFFFFFF),
            HomeBg = Color(0xFFF4F5F7),
            Card = Color(0xFFFFFFFF),
            SheetBg = Color(0xFFE8EAEE),
            Navy = Color(0xFF20242B),
            HomeAccent = Color(0xFF03649A),
            OnNavy = Color(0xFFFFFFFF),
            OnNavyAccent = Color(0xFF38BDF8),
            NavyHi = Color(0xFF363B44),
            NavyLine = Color(0xFF2D3139),
            HomeInk = Color(0xFF12141A),
            HomeMid = Color(0xFF565E6C),
            HomeDim = Color(0xFF5E6877),
            HomeFaint = Color(0xFFB4BAC5),
            HomeLine = Color(0xFFDADDE4),
            HomePanel = Color(0xFFE9EBEF),
            HomeDrawer = Color(0xFFFAFBFC),
            SwitchOff = Color(0xFFB6BCC7),
            Thumb = Color(0xFFFFFFFF),
            MenuScrim = Color(0xCCF4F5F7),
            PressHome = Color(0x12000000),
        )

        val LightGreen = AbsentMotion.copy(
            TopBar = Color(0xFF202332),
            PreviewBg = Color(0xFF141620),
            TimelineBg = Color(0xFF191B27),
            Panel = Color(0xFF333750),
            PanelInset = Color(0xFF292D40),
            Button = Color(0xFF292D40),
            Field = Color(0xFF141620),
            FieldHi = Color(0xFF3B3F54),
            Chosen = Color(0xFF141620),
            Well = Color(0xFF191B27),
            Deepest = Color(0xFF0C0D13),
            Line = Color(0xFF222535),
            MenuLine = Color(0xFF222535),
            KeyDigit = Color(0xFF626575),
            KeySymbol = Color(0xFF252944),
            Scrim = Color(0xF2050508),
            PressEditor = Color(0x1CFFFFFF),
            OnDark = Color(0xFFFFFFFF),
            OnDarkDim = Color(0xFFA9ABB4),
            Caption = Color(0xFFB8B9C2),
            Faint = Color(0xFF7F8290),
            Inactive = Color(0xFF626575),
            OnScrim = Color(0xFFFFFFFF),
            Accent = Color(0xFF00FFA8),
            AccentLit = Color(0xFF69FC97),
            AccentGlow = Color(0xFF9CFFD6),
            AccentDeep = Color(0xFF316463),
            OnAccent = Color(0xFF000000),
            Gold = Color(0xFFFFCD4B),
            Favorite = Color(0xFFFFCD4B),
            Cool = Color(0xFF6DB8FF),
            CoolDeep = Color(0xFF24466F),
            Warning = Color(0xFFFF8A94),
            Bookmark = Color(0xFFF26AA8),
            LayerBar = Color(0xFF5BB4A0),
            LayerBarStripe = Color(0xFF52AB97),
            TextBar = Color(0xFFE8B64C),
            TextBarStripe = Color(0xFFDFAC40),
            AudioBar = Color(0xFF6A58C8),
            AudioWave = Color(0xFFD2CBF7),
            OnBar = Color(0xFF121316),
            OnAudioBar = Color(0xFFFFFFFF),
            HomeBg = Color(0xFFF6F6F6),
            Card = Color(0xFFFFFFFF),
            SheetBg = Color(0xFFEAEAEC),
            Navy = Color(0xFF1E2239),
            HomeAccent = Color(0xFF009965),
            OnNavy = Color(0xFFFFFFFF),
            OnNavyAccent = Color(0xFF00FFA8),
            NavyHi = Color(0xFF333750),
            NavyLine = Color(0xFF43486B),
            HomeInk = Color(0xFF000000),
            HomeMid = Color(0xFF494C5A),
            HomeDim = Color(0xFF5D606F),
            HomeFaint = Color(0xFFBBBBBB),
            HomeLine = Color(0xFFD9D9DD),
            HomePanel = Color(0xFFEAEAEC),
            HomeDrawer = Color(0xFFFFFFFF),
            SwitchOff = Color(0xFFA3A3A5),
            Thumb = Color(0xFFECECEC),
            MenuScrim = Color(0xB30F1010),
            PressHome = Color(0x12000000),
        )

        val BuiltIn: List<Pair<String, Palette>> = listOf("AbsentMotion" to AbsentMotion, "Dark" to Dark, "Daylight" to Daylight, "LightGreen" to LightGreen)

        val BuiltInDevices: Map<String, Map<String, Map<String, Color>>> = mapOf(
            "LightGreen" to mapOf("tablet" to mapOf("Panel" to Color(0xFF202332), "PanelInset" to Color(0xFF262A3C))),
        )
    }
}

object Am {
    var palette: Palette by globalState { mutableStateOf(Palette.AbsentMotion) }

    val BrandCyan = Color(0xFF00D4FF)
    val BrandBlue = Color(0xFF3B82F6)
    val BrandViolet = Color(0xFF8B5CF6)
    val OnBrandGradient = Color(0xFF061018)
    val isBrandCyan: Boolean get() = palette.Accent == Palette.AbsentMotion.Accent || palette.Accent == BrandCyan
    fun brandCtaBrush(): androidx.compose.ui.graphics.Brush =
        if (isBrandCyan) androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(BrandCyan, BrandBlue, BrandViolet))
        else androidx.compose.ui.graphics.SolidColor(Accent)
    val brandCtaInk: Color get() = if (isBrandCyan) OnBrandGradient else OnAccent

    val editorIsLight: Boolean get() = palette.TopBar.luminance() > 0.5f
    val homeIsLight: Boolean get() = palette.HomeBg.luminance() > 0.5f
    val OnScrimAccent: Color get() = if (homeIsLight) palette.OnNavyAccent else palette.HomeAccent
    private val navyIsLight: Boolean get() = palette.Navy.luminance() > 0.5f
    val DoneBg: Color get() = if (navyIsLight) palette.HomeBg else palette.Navy
    val OnDone: Color get() = if (navyIsLight) palette.HomeInk else palette.OnNavy
    val OnDoneAccent: Color get() = if (navyIsLight) palette.HomeAccent else palette.OnNavyAccent
    val DoneButton: Color get() = if (navyIsLight) palette.Card else palette.NavyHi

    val TopBar: Color get() = palette.TopBar
    val PreviewBg: Color get() = palette.PreviewBg
    val TimelineBg: Color get() = palette.TimelineBg
    val Panel: Color get() = palette.Panel
    val PanelInset: Color get() = palette.PanelInset
    val Button: Color get() = palette.Button
    val Field: Color get() = palette.Field
    val FieldHi: Color get() = palette.FieldHi
    val CardHeader: Color get() = palette.FieldHi
    val Chosen: Color get() = palette.Chosen
    val Well: Color get() = palette.Well
    val Deepest: Color get() = palette.Deepest
    val Line: Color get() = palette.Line
    val MenuLine: Color get() = palette.MenuLine
    val KeyDigit: Color get() = palette.KeyDigit
    val KeySymbol: Color get() = palette.KeySymbol
    val Scrim: Color get() = palette.Scrim
    val PressEditor: Color get() = palette.PressEditor

    val OnDark: Color get() = palette.OnDark
    val OnDarkDim: Color get() = palette.OnDarkDim
    val Caption: Color get() = palette.Caption
    val Faint: Color get() = palette.Faint
    val Inactive: Color get() = palette.Inactive
    val OnScrim: Color get() = palette.OnScrim

    val Accent: Color get() = palette.Accent
    val AccentLit: Color get() = palette.AccentLit
    val AccentGlow: Color get() = palette.AccentGlow
    val AccentDeep: Color get() = palette.AccentDeep
    val OnAccent: Color get() = palette.OnAccent

    val Cool: Color get() = palette.Cool
    val CoolDeep: Color get() = palette.CoolDeep
    val Gold: Color get() = palette.Gold
    val Favorite: Color get() = palette.Favorite
    val Warning: Color get() = palette.Warning
    val Bookmark: Color get() = palette.Bookmark
    val LayerBar: Color get() = palette.LayerBar
    val LayerBarStripe: Color get() = palette.LayerBarStripe
    val TextBar: Color get() = palette.TextBar
    val TextBarStripe: Color get() = palette.TextBarStripe
    val AudioBar: Color get() = palette.AudioBar
    val AudioWave: Color get() = palette.AudioWave
    val OnBar: Color get() = palette.OnBar
    val OnAudioBar: Color get() = palette.OnAudioBar

    val HomeBg: Color get() = palette.HomeBg
    val Card: Color get() = palette.Card
    val SheetBg: Color get() = palette.SheetBg
    val Navy: Color get() = palette.Navy
    val HomeAccent: Color get() = palette.HomeAccent
    val OnNavy: Color get() = palette.OnNavy
    val OnNavyAccent: Color get() = palette.OnNavyAccent
    val NavyHi: Color get() = palette.NavyHi
    val NavyLine: Color get() = palette.NavyLine
    val HomeInk: Color get() = palette.HomeInk
    val HomeMid: Color get() = palette.HomeMid
    val HomeDim: Color get() = palette.HomeDim
    val HomeFaint: Color get() = palette.HomeFaint
    val HomeLine: Color get() = palette.HomeLine
    val HomePanel: Color get() = palette.HomePanel
    val HomeDrawer: Color get() = palette.HomeDrawer
    val SwitchOff: Color get() = palette.SwitchOff
    val Thumb: Color get() = palette.Thumb
    val MenuScrim: Color get() = palette.MenuScrim
    val PressHome: Color get() = palette.PressHome
    val SelectionBorder: Color get() = palette.SelectionBorder ?: palette.Accent
    val SelectionHandle: Color get() = palette.SelectionHandle ?: palette.OnDark
    val KeyDiamond: Color get() = palette.KeyDiamond ?: Color.White
}
