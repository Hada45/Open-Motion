package app.absentmotion.pc

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.*
import app.absentmotion.ui.home.AboutPage
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.Palette
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

@OptIn(ExperimentalTestApi::class)
class AboutLinksTest {
    @Test fun theAboutPageOpensTikTokAndYouTube() {
        val opened = mutableListOf<String>()
        val handler = object : UriHandler { override fun openUri(uri: String) { opened += uri } }
        val dir = File("build/ui-shots/about").also { it.mkdirs() }
        val before = Am.palette
        try {
            for ((name, size) in listOf("phone" to Size(400f, 860f), "computer" to Size(1280f, 800f))) for ((look, palette) in listOf("light" to Palette.AbsentMotion, "dark" to Palette.Dark)) runSkikoComposeUiTest(size = size) {
                opened.clear()
                Am.palette = palette
                setContent { CompositionLocalProvider(LocalUriHandler provides handler) { Box(Modifier.fillMaxSize().background(Am.SheetBg)) { AboutPage({}, {}, {}) } } }
                waitForIdle()
                for (label in listOf("TikTok", "YouTube")) onNodeWithText(label).performScrollTo().performClick()
                waitForIdle()
                assertEquals(listOf("https://www.tiktok.com/@absentmotionapp", "https://www.youtube.com/@absentmotion"), opened)
                ImageIO.write(onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage(), "png", dir.resolve("$name-$look.png"))
            }
        } finally { Am.palette = before }
    }
}
