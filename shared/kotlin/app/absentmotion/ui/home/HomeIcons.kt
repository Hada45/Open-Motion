package app.absentmotion.ui.home

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

internal object HomeIcons {
    val Menu = icon("Menu", stroke = "M3.2 6.5L20.8 6.5M3.2 12L20.8 12M3.2 17.5L20.8 17.5", width = 1.8f)
    val ChevronUp = icon("ChevronUp", stroke = "M5.1 15.45L12 8.55L18.9 15.45", width = 1.8f)
    val ChevronDown = icon("ChevronDown", stroke = "M5.1 8.55L12 15.45L18.9 8.55", width = 1.8f)
    val ChevronRight = icon("ChevronRight", stroke = "M9 18L15 12L9 6", mirror = true)
    val Close = icon("Close", stroke = "M19.2 4.8L4.8 19.2M4.8 4.8L19.2 19.2", width = 1.8f)
    val Discord = icon("Discord", fill = "M 20.317 4.3698 a 19.7913 19.7913 0 0 0 -4.8851 -1.5152 .0741 .0741 0 0 0 -.0785 .0371 c -.211 .3753 -.4447 .8648 -.6083 1.2495 -1.8447 -.2762 -3.68 -.2762 -5.4868 0 -.1636 -.3933 -.4058 -.8742 -.6177 -1.2495 a .077 .077 0 0 0 -.0785 -.037 19.7363 19.7363 0 0 0 -4.8852 1.515 .0699 .0699 0 0 0 -.0321 .0277 C .5334 9.0458 -.319 13.5799 .0992 18.0578 a .0824 .0824 0 0 0 .0312 .0561 c 2.0528 1.5076 4.0413 2.4228 5.9929 3.0294 a .0777 .0777 0 0 0 .0842 -.0276 c .4616 -.6304 .8731 -1.2952 1.226 -1.9942 a .076 .076 0 0 0 -.0416 -.1057 c -.6528 -.2476 -1.2743 -.5495 -1.8722 -.8923 a .077 .077 0 0 1 -.0076 -.1277 c .1258 -.0943 .2517 -.1923 .3718 -.2914 a .0743 .0743 0 0 1 .0776 -.0105 c 3.9278 1.7933 8.18 1.7933 12.0614 0 a .0739 .0739 0 0 1 .0785 .0095 c .1202 .099 .246 .1981 .3728 .2924 a .077 .077 0 0 1 -.0066 .1276 12.2986 12.2986 0 0 1 -1.873 .8914 .0766 .0766 0 0 0 -.0407 .1067 c .3604 .698 .7719 1.3628 1.225 1.9932 a .076 .076 0 0 0 .0842 .0286 c 1.961 -.6067 3.9495 -1.5219 6.0023 -3.0294 a .077 .077 0 0 0 .0313 -.0552 c .5004 -5.177 -.8382 -9.6739 -3.5485 -13.6604 a .061 .061 0 0 0 -.0312 -.0286z M 8.02 15.3312 c -1.1825 0 -2.1569 -1.0857 -2.1569 -2.419 0 -1.3332 .9555 -2.4189 2.157 -2.4189 1.2108 0 2.1757 1.0952 2.1568 2.419 0 1.3332 -.9555 2.4189 -2.1569 2.4189z m 7.9748 0 c -1.1825 0 -2.1569 -1.0857 -2.1569 -2.419 0 -1.3332 .9554 -2.4189 2.1569 -2.4189 1.2108 0 2.1757 1.0952 2.1568 2.419 0 1.3332 -.946 2.4189 -2.1568 2.4189Z")
    val TikTok = icon("TikTok", fill = "M12.525.02c1.31-.02 2.61-.01 3.91-.02.08 1.53.63 3.09 1.75 4.17 1.12 1.11 2.7 1.62 4.24 1.79v4.03c-1.44-.05-2.89-.35-4.2-.97-.57-.26-1.1-.59-1.62-.93-.01 2.92.01 5.84-.02 8.75-.08 1.4-.54 2.79-1.35 3.94-1.31 1.92-3.58 3.17-5.91 3.21-1.43.08-2.86-.31-4.08-1.03-2.02-1.19-3.44-3.37-3.65-5.71-.02-.5-.03-1-.01-1.49.18-1.9 1.12-3.72 2.58-4.96 1.66-1.44 3.98-2.13 6.15-1.72.02 1.48-.04 2.96-.04 4.44-.99-.32-2.15-.23-3.02.37-.63.41-1.11 1.04-1.36 1.75-.21.51-.15 1.07-.14 1.61.24 1.64 1.82 3.02 3.5 2.87 1.12-.01 2.19-.66 2.77-1.61.19-.33.4-.67.41-1.06.1-1.79.06-3.57.07-5.36.01-4.03-.01-8.05.02-12.07z")
    val YouTube = icon("YouTube", fill = "M23.498 6.186a3.016 3.016 0 0 0-2.122-2.136C19.505 3.545 12 3.545 12 3.545s-7.505 0-9.377.505A3.017 3.017 0 0 0 .502 6.186C0 8.07 0 12 0 12s0 3.93.502 5.814a3.016 3.016 0 0 0 2.122 2.136c1.871.505 9.376.505 9.376.505s7.505 0 9.377-.505a3.015 3.015 0 0 0 2.122-2.136C24 15.93 24 12 24 12s0-3.93-.502-5.814zM9.545 15.568V8.432L15.818 12l-6.273 3.568z")
    val Plus = icon("Plus", stroke = "M1.85 12L22.15 12M12 1.85L12 22.15", width = 1.8f)
    val ClearCircle = icon("ClearCircle", stroke = "M4.2 12A7.8 7.8 0 1 0 19.8 12A7.8 7.8 0 1 0 4.2 12ZM14.34 9.66L9.66 14.34M9.66 9.66L14.34 14.34", width = 1.4f)
    val More = icon("More", stroke = "M10.9 12A1.1 1.1 0 1 0 13.1 12A1.1 1.1 0 1 0 10.9 12ZM18.6 12A1.1 1.1 0 1 0 20.8 12A1.1 1.1 0 1 0 18.6 12ZM3.2 12A1.1 1.1 0 1 0 5.4 12" +
            "A1.1 1.1 0 1 0 3.2 12Z", width = 3.4f)
    val Pencil = icon("Pencil", stroke = "M21.174 6.812A1 1 0 0 0 17.188 2.825L3.842 16.174A2 2 0 0 0 3.342 17.004L2.021 21.356A0.5 0.5 0 0 0 2.644 21.978L6.997 20.658A2 2 0 0 0 7.827 20.161Z" +
            "M15 5L19 9")
    val Upload = icon("Upload", stroke = "M6 22A2 2 0 0 1 4 20L4 4A2 2 0 0 1 6 2L14 2A2.4 2.4 0 0 1 15.704 2.706L19.292 6.294A2.4 2.4 0 0 1 20 8L20 20A2 2 0 0 1 18 22ZM14 2L14 7A1 1 0 0 0 15 8" +
            "L20 8M12 12L12 18M15 15L12 12L9 15")
    val Link = icon("Link", stroke = "M9 17L7 17A5 5 0 0 1 7 7L9 7M15 7L17 7A5 5 0 1 1 17 17L15 17M8 12L16 12")
    val Picture = icon("Picture", stroke = "M5 4L19 4A2 2 0 0 1 21 6L21 18A2 2 0 0 1 19 20L5 20A2 2 0 0 1 3 18L3 6A2 2 0 0 1 5 4ZM3 16L8.5 11L13 15.5L15.5 13L21 18M15 8.5H15.1", width = 1.7f)
    val Split = icon("Split", stroke = "M4 9L12 5L20 9L12 13ZM4 13L12 17L20 13M4 17L12 21L20 17", width = 1.7f)
    val FrameGrab = icon("FrameGrab", stroke = "M3 8L3 5A2 2 0 0 1 5 3L8 3M16 3L19 3A2 2 0 0 1 21 5L21 8M21 16L21 19A2 2 0 0 1 19 21L16 21M8 21L5 21A2 2 0 0 1 3 19L3 16M7 15L10 11.5L12.5 14L14.5 12L17 15ZM14.5 8.5A1 1 0 1 0 16.5 8.5A1 1 0 1 0 14.5 8.5Z", width = 1.8f)
    val Slowmo = icon("Slowmo", stroke = "M4 12A8 8 0 1 0 20 12A8 8 0 1 0 4 12ZM10.5 8.8L15.6 12L10.5 15.2ZM2 8L4.5 9.5M2 12L4 12M2 16L4.5 14.5", width = 1.7f)
    val QrScan = icon("QrScan", stroke = "M3 8V5A2 2 0 0 1 5 3H8M16 3H19A2 2 0 0 1 21 5V8M21 16V19A2 2 0 0 1 19 21H16M8 21H5A2 2 0 0 1 3 19V16M8 8H11V11H8ZM13 13H16V16H13ZM13 8H16M8 13V16H11", width = 1.6f)
    val ImportFile = icon("ImportFile", stroke = "M6 12V4A1.5 1.5 0 0 1 7.5 2.5H13L18 7.5V12M13 2.5V7.5H18M12 10V17M9.25 14.25L12 17L14.75 14.25M3.5 14.5V19.5A2 2 0 0 0 5.5 21.5H18.5A2 2 0 0 0 20.5 19.5V14.5", width = 1.7f)
    val ProjectImporter = icon("ProjectImporter", stroke = "M9 3V14M5.5 10.5L9 14L12.5 10.5M3 14V19A2 2 0 0 0 5 21H19A2 2 0 0 0 21 19V14M15.5 3H21V8.5H15.5ZM18.25 5.75H18.35", width = 1.7f)
    val ArrowDown = icon("ArrowDown", stroke = "M12 5L12 19M19 12L12 19L5 12", width = 1f)
    val Devices = icon("Devices", stroke = "M3.8 8.5L7.6 8.5A1.6 1.6 0 0 1 9.2 10.1L9.2 18.9A1.6 1.6 0 0 1 7.6 20.5L3.8 20.5A1.6 1.6 0 0 1 2.2 18.9L2.2 10.1A1.6 1.6 0 0 1 3.8 8.5ZM5.2 18L6.2 18" +
            "M13.6 10.6L20.2 10.6A1 1 0 0 1 21.2 11.6L21.2 15.8A1 1 0 0 1 20.2 16.8L13.6 16.8A1 1 0 0 1 12.6 15.8L12.6 11.6A1 1 0 0 1 13.6 10.6ZM11 19.6L22.8 19.6M5.6 5.6C8.4 2.6 13.6 2.4 16.6 5.8M17 3L16.7 6L13.7 5.7")
    val Wifi = icon("Wifi", stroke = "M2.5 9A14 14 0 0 1 21.5 9M5.5 12.3A9.6 9.6 0 0 1 18.5 12.3M8.6 15.6A5 5 0 0 1 15.4 15.6", fill = "M10.7 19A1.3 1.3 0 1 0 13.3 19A1.3 1.3 0 1 0 10.7 19Z", width = 1.7f)

    val Aspect = icon("Aspect", stroke = "M15 15L21 21M15 9L21 3M21 16L21 21L16 21M21 8L21 3L16 3M3 16L3 21L8 21M3 21L9 15M3 8L3 3L8 3M9 9L3 3")
    val Resolution = icon("Resolution", stroke = "M5 3L19 3A2 2 0 0 1 21 5L21 19A2 2 0 0 1 19 21L5 21A2 2 0 0 1 3 19L3 5A2 2 0 0 1 5 3ZM3 9L21 9M3 15L21 15M9 3L9 21M15 3L15 21")
    val Folder = icon("Folder", stroke = "M20 20A2 2 0 0 0 22 18L22 8A2 2 0 0 0 20 6L12.1 6A2 2 0 0 1 10.41 5.1L9.6 3.9A2 2 0 0 0 7.93 3L4 3A2 2 0 0 0 2 5L2 18A2 2 0 0 0 4 20Z")
    val FrameRate = icon("FrameRate", stroke = "M5 3L19 3A2 2 0 0 1 21 5L21 19A2 2 0 0 1 19 21L5 21A2 2 0 0 1 3 19L3 5A2 2 0 0 1 5 3ZM7 3L7 21M3 7.5L7 7.5M3 12L21 12M3 16.5L7 16.5M17 3L17 21M17 7.5" +
            "L21 7.5M17 16.5L21 16.5")

    val Select = icon("Select", stroke = "M22 14A8 8 0 0 1 14 22M18 11L18 10A2 2 0 0 0 16 8A2 2 0 0 0 14 10M14 10L14 9A2 2 0 0 0 12 7A2 2 0 0 0 10 9L10 10M10 9.5L10 4A2 2 0 0 0 8 2" +
            "A2 2 0 0 0 6 4L6 14M18 11A2 2 0 1 1 22 11L22 14A8 8 0 0 1 14 22L12 22C9.2 22 7.5 21.14 6.01 19.66L2.41 16.06A2 2 0 0 1 5.24 13.24L7 15")
    val Export = icon("Export", stroke = "M12 2L12 15M16 6L12 2L8 6M4 12L4 20A2 2 0 0 0 6 22L18 22A2 2 0 0 0 20 20L20 12")
    val Duplicate = icon("Duplicate", stroke = "M10 8L20 8A2 2 0 0 1 22 10L22 20A2 2 0 0 1 20 22L10 22A2 2 0 0 1 8 20L8 10A2 2 0 0 1 10 8ZM4 16C2.9 16 2 15.1 2 14L2 4C2 2.9 2.9 2 4 2L14 2" +
            "C15.1 2 16 2.9 16 4")
    val Delete = icon("Delete", stroke = "M10 11L10 17M14 11L14 17M19 6L19 20A2 2 0 0 1 17 22L7 22A2 2 0 0 1 5 20L5 6M3 6L21 6M8 6L8 4A2 2 0 0 1 10 2L14 2A2 2 0 0 1 16 4L16 6")

    val Pin = icon("Pin", stroke = "M12 17L12 22M5 17L19 17M9 3L15 3L14.2 10.5L17 14L17 17L7 17L7 14L9.8 10.5Z", width = 1.7f)

    val Replace = icon("Replace", stroke = "M16 3L20 7L16 11M20 7L4 7M8 21L4 17L8 13M4 17L20 17")
    val CropFill = icon("CropFill", stroke = "M5 5.5L19 5.5A2 2 0 0 1 21 7.5L21 16.5A2 2 0 0 1 19 18.5L5 18.5A2 2 0 0 1 3 16.5L3 7.5A2 2 0 0 1 5 5.5Z", fill = "M5 5.5L19 5.5A2 2 0 0 1 21 7.5L21 16.5A2 2 0 0 1 19 18.5L5 18.5A2 2 0 0 1 3 16.5L3 7.5A2 2 0 0 1 5 5.5Z")
    val CropFit = icon("CropFit", stroke = "M5 5.5L19 5.5A2 2 0 0 1 21 7.5L21 16.5A2 2 0 0 1 19 18.5L5 18.5A2 2 0 0 1 3 16.5L3 7.5A2 2 0 0 1 5 5.5Z", fill = "M9 9L15 9A1 1 0 0 1 16 10L16 14A1 1 0 0 1 15 15L9 15A1 1 0 0 1 8 14L8 10A1 1 0 0 1 9 9Z")
    val CropStretch = icon("CropStretch", stroke = "M5 5.5L19 5.5A2 2 0 0 1 21 7.5L21 16.5A2 2 0 0 1 19 18.5L5 18.5A2 2 0 0 1 3 16.5L3 7.5A2 2 0 0 1 5 5.5ZM15.72 9.52L18.2 12L15.72 14.48M5.8 12L18.2 12" +
            "M8.28 9.52L5.8 12L8.28 14.48")

    val Squares = icon("Squares", stroke = "M4 4L10 4L10 10L4 10ZM14 4L20 4L20 10L14 10ZM4 14L10 14L10 20L4 20ZM14 14L20 14L20 20L14 20Z", width = 1.7f)
    val Rows = icon("Rows", stroke = "M4 5L8 5L8 9L4 9ZM4 15L8 15L8 19L4 19ZM12 7L20 7M12 17L20 17", width = 1.7f, mirror = true)

    val ProjectsTab = icon("ProjectsTab", fill = "M5 3L19 3A2 2 0 0 1 21 5L21 19A2 2 0 0 1 19 21L5 21A2 2 0 0 1 3 19L3 5A2 2 0 0 1 5 3ZM9 9.003A1 1 0 0 1 10.517 8.144L15.514 11.141" +
            "A1 1 0 0 1 15.514 12.859L10.517 15.856A1 1 0 0 1 9 14.996Z", width = 1.8f)
    val ProjectsTabOff = icon("ProjectsTabOff", stroke = "M5 3L19 3A2 2 0 0 1 21 5L21 19A2 2 0 0 1 19 21L5 21A2 2 0 0 1 3 19L3 5A2 2 0 0 1 5 3ZM9 9.003A1 1 0 0 1 10.517 8.144L15.514 11.141" +
            "A1 1 0 0 1 15.514 12.859L10.517 15.856A1 1 0 0 1 9 14.996Z", width = 1.8f)
    val TemplatesTabOn = icon("TemplatesTabOn", stroke = "M4 3L20 3A1 1 0 0 1 21 4L21 9A1 1 0 0 1 20 10L4 10A1 1 0 0 1 3 9L3 4A1 1 0 0 1 4 3ZM4 14L11 14A1 1 0 0 1 12 15L12 20A1 1 0 0 1 11 21L4 21" +
            "A1 1 0 0 1 3 20L3 15A1 1 0 0 1 4 14ZM17 14L20 14A1 1 0 0 1 21 15L21 20A1 1 0 0 1 20 21L17 21A1 1 0 0 1 16 20L16 15A1 1 0 0 1 17 14Z", fill = "M4 3L20 3A1 1 0 0 1 21 4L21 9A1 1 0 0 1 20 10L4 10A1 1 0 0 1 3 9L3 4A1 1 0 0 1 4 3Z", width = 1.8f)
    val ToolsTab = icon("ToolsTab", stroke = WRENCH, width = 1.8f)
    val CommunityTab = icon("CommunityTab", stroke = PEOPLE)
    val CommunityTabOn = icon("CommunityTabOn", stroke = PEOPLE, fill = PEOPLE_FILL)
    val ToolsTabOn = icon("ToolsTabOn", stroke = WRENCH, fill = WRENCH, width = 1.8f)
    val Compress = icon("Compress", stroke = "M15 15L21 21M15 15L15 19.8M15 15L19.8 15M9 19.8L9 15M9 15L4.2 15M9 15L3 21M15 4.2L15 9M15 9L19.8 9M15 9L21 3M9 4.2L9 9M9 9L4.2 9" +
            "M9 9L3 3", width = 1.8f)
    val Audio = icon("Audio", stroke = "M9 18L9 5L21 3L21 16M3 18A3 3 0 1 0 9 18A3 3 0 1 0 3 18ZM15 16A3 3 0 1 0 21 16A3 3 0 1 0 15 16Z", width = 1.8f)
    val Gif = icon("Gif", stroke = "M17 2L21 6L17 10M3 11L3 10A4 4 0 0 1 7 6L21 6M7 22L3 18L7 14M21 13L21 14A4 4 0 0 1 17 18L3 18", width = 1.8f)
    val ImageConvert = icon("ImageConvert", stroke = "M5 3L13 3A2 2 0 0 1 15 5L15 13A2 2 0 0 1 13 15L5 15A2 2 0 0 1 3 13L3 5A2 2 0 0 1 5 3ZM3 12L7 8.5L11 12L12.5 10.8L15 13" +
            "M10 6.6A0.6 0.6 0 1 0 11.2 6.6A0.6 0.6 0 1 0 10 6.6ZM19 9L19 17A2 2 0 0 1 17 19L10 19M16 12L19 9L22 12M13 16L10 19L13 22", width = 1.8f)
    val Merge = icon("Merge", stroke = "M8 6L12 2L16 6M12 2L12 12.3A4 4 0 0 1 10.83 15.17L4 22M20 22L15 17", width = 1.8f)
    val Trim = icon("Trim", stroke = "M3 6A3 3 0 1 0 9 6A3 3 0 1 0 3 6ZM3 18A3 3 0 1 0 9 18A3 3 0 1 0 3 18ZM20 4L8.12 15.88M14.47 14.48L20 20M8.12 8.12L12 12", width = 1.8f)
    val Notes = icon("Notes", stroke = "M6.5 2.5L14 2.5L19.5 8L19.5 19.5A2 2 0 0 1 17.5 21.5L6.5 21.5A2 2 0 0 1 4.5 19.5L4.5 4.5A2 2 0 0 1 6.5 2.5ZM14 2.5L14 8L19.5 8M8.5 12L15.5 12M8.5 16L15.5 16", width = 1.6f)
    val Download = icon("Download", stroke = "M12 15L12 3M21 15L21 19A2 2 0 0 1 19 21L5 21A2 2 0 0 1 3 19L3 15M7 10L12 15L17 10", width = 1.8f)
    val TemplatesTab = icon("TemplatesTab", stroke ="M4 3L20 3A1 1 0 0 1 21 4L21 9A1 1 0 0 1 20 10L4 10A1 1 0 0 1 3 9L3 4A1 1 0 0 1 4 3ZM4 14L11 14A1 1 0 0 1 12 15L12 20A1 1 0 0 1 11 21L4 21" +
            "A1 1 0 0 1 3 20L3 15A1 1 0 0 1 4 14ZM17 14L20 14A1 1 0 0 1 21 15L21 20A1 1 0 0 1 20 21L17 21A1 1 0 0 1 16 20L16 15A1 1 0 0 1 17 14Z", width = 1.8f)
}

private const val WRENCH = "M14.7 6.3A1 1 0 0 0 14.7 7.7L16.3 9.3A1 1 0 0 0 17.7 9.3L20.806 6.195C21.126 5.873 21.669 5.975 21.789 6.413A6 6 0 0 1 13.53 13.47L5.62 21.38" +
    "A1 1 0 0 1 2.621 18.38L10.531 10.47A6 6 0 0 1 17.588 2.211C18.026 2.331 18.128 2.873 17.807 3.195Z"

private const val PEOPLE = "M12.5 8A3.5 3.5 0 1 1 5.5 8A3.5 3.5 0 1 1 12.5 8ZM3 20L3 19A5 5 0 0 1 8 14L10 14A5 5 0 0 1 15 19L15 20M15 4.6A3 3 0 0 1 15 10.4M17.5 14.2A4.5 4.5 0 0 1 21 18.6L21 20"
private const val PEOPLE_FILL = "M12.5 8A3.5 3.5 0 1 1 5.5 8A3.5 3.5 0 1 1 12.5 8ZM3 20L3 19A5 5 0 0 1 8 14L10 14A5 5 0 0 1 15 19L15 20Z"

private fun icon(name: String, stroke: String? = null, fill: String? = null, width: Float = 1.6f, mirror: Boolean = false): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f, autoMirror = mirror).apply {
        if (fill != null) {
            addPath(addPathNodes(fill), pathFillType = PathFillType.EvenOdd, fill = SolidColor(Color.Black))
        }
        if (stroke != null) {
            addPath(
                addPathNodes(stroke), stroke = SolidColor(Color.Black), strokeLineWidth = width,
                strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
            )
        }
    }.build()
