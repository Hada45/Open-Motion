package app.absentmotion.pc

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runSkikoComposeUiTest
import app.absentmotion.R
import app.absentmotion.i18n.AppText
import app.absentmotion.ui.home.HomeImportRow
import app.absentmotion.ui.home.ProjectLinkDialog
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Rule
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.image.BufferedImage
import javax.imageio.ImageIO

@OptIn(ExperimentalTestApi::class)
class ProjectLinkQrDeskTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun holdingTheImportButtonOpensTheMenuAndLettingGoOnAnEntryRunsIt() {
        runSkikoComposeUiTest(size = Size(800f, 480f)) {
            var links = 0
            setContent { HomeImportRow(assets = false, onClick = {}, onLink = { links++ }) }
            val button = onNodeWithText(AppText.get(R.string.home_import_link_row))
            val from = button.fetchSemanticsNode().positionOnScreen
            button.performTouchInput { down(center) }
            mainClock.advanceTimeBy(500)
            waitForIdle()
            val row = onNodeWithText(AppText.get(R.string.project_link_paste)).assertIsDisplayed().fetchSemanticsNode()
            val to = row.positionOnScreen - from + androidx.compose.ui.geometry.Offset(row.size.width / 2f, row.size.height / 2f)
            button.performTouchInput { moveTo(to) }
            waitForIdle()
            assertEquals(0, links)
            button.performTouchInput { up() }
            waitForIdle()
            assertEquals(1, links)
            onAllNodesWithText(AppText.get(R.string.project_link_paste)).assertCountEquals(0)

            button.performTouchInput { down(center) }
            mainClock.advanceTimeBy(500)
            waitForIdle()
            button.performTouchInput { up() }
            waitForIdle()
            assertEquals(1, links)
            onNodeWithText(AppText.get(R.string.project_link_paste)).assertIsDisplayed()
        }
    }

    @Test fun scannedLinksStartTickedAndChangeTheImportCount() {
        val files = listOf("one.absproj", "two.xml", "three.zip")
        val size = 180
        val picture = BufferedImage(size * files.size, size, BufferedImage.TYPE_INT_RGB)
        for ((index, file) in files.withIndex()) {
            val code = QRCodeWriter().encode("https://example.org/$file", BarcodeFormat.QR_CODE, size, size)
            for (y in 0 until size) for (x in 0 until size) {
                picture.setRGB(index * size + x, y, if (code[x, y]) 0 else 0xffffff)
            }
        }
        val png = temp.newFile("qr.png")
        ImageIO.write(picture, "png", png)
        val previous = System.setProperty("am.pick", png.absolutePath)
        try {
            runSkikoComposeUiTest(size = Size(800f, 480f)) {
                setContent {
                    var open by remember { mutableStateOf(false) }
                    HomeImportRow(assets = false, onClick = {}, onLink = { open = true })
                    if (open) ProjectLinkDialog({ open = false }) { _, _ -> null }
                }
                onNodeWithText(AppText.get(R.string.home_import_link_row)).performClick()
                onNodeWithText(AppText.get(R.string.project_link_paste)).assertIsDisplayed()
                onNodeWithText(AppText.get(R.string.project_link_import_from_phone)).assertIsDisplayed()
                onNodeWithText(AppText.get(R.string.project_link_scan_image)).performClick()
                waitUntil(timeoutMillis = 5000) {
                    onAllNodesWithText("Found 3 QR codes").fetchSemanticsNodes().isNotEmpty()
                }
                onNodeWithText("Import 3").assertExists()
                for ((index, file) in files.withIndex()) {
                    val row = onNodeWithText(file)
                    row.performScrollTo().assertIsOn()
                    row.performClick().assertIsOff()
                    onNodeWithText("Import ${files.lastIndex - index}").assertExists()
                }
                onNodeWithText("Import 0").assertIsNotEnabled()
            }
        } finally {
            if (previous == null) System.clearProperty("am.pick") else System.setProperty("am.pick", previous)
        }
    }

    @Test fun severalPicturesImportEveryLinkOnceAndNameThePicturesWithoutACode() {
        val size = 180
        fun picture(name: String, vararg links: String) = temp.newFile(name).also { file ->
            val image = BufferedImage(size * maxOf(1, links.size), size, BufferedImage.TYPE_INT_RGB)
            for (y in 0 until size) for (x in 0 until image.width) image.setRGB(x, y, 0xffffff)
            for ((index, link) in links.withIndex()) {
                val code = QRCodeWriter().encode(link, BarcodeFormat.QR_CODE, size, size)
                for (y in 0 until size) for (x in 0 until size) image.setRGB(index * size + x, y, if (code[x, y]) 0 else 0xffffff)
            }
            ImageIO.write(image, "png", file)
        }
        val pictures = listOf(
            picture("a.png", "https://example.org/one.absproj", "https://example.org/two.xml"),
            picture("blank.png"),
            picture("b.png", "https://example.org/two.xml", "https://example.org/three.zip"),
            picture("empty.png"),
        ) + (1..10).map { picture("extra$it.png", "https://example.org/extra$it.zip") }
        val previous = System.setProperty("am.pick", pictures.joinToString(java.io.File.pathSeparator) { it.absolutePath })
        try {
            runSkikoComposeUiTest(size = Size(800f, 480f)) {
                setContent {
                    var open by remember { mutableStateOf(false) }
                    HomeImportRow(assets = false, onClick = {}, onLink = { open = true })
                    if (open) ProjectLinkDialog({ open = false }) { _, _ -> null }
                }
                onNodeWithText(AppText.get(R.string.home_import_link_row)).performClick()
                onNodeWithText(AppText.get(R.string.project_link_scan_image)).performClick()
                waitUntil(timeoutMillis = 15000) {
                    onAllNodesWithText("Found 9 QR codes").fetchSemanticsNodes().isNotEmpty()
                }
                onNodeWithText("Import 9").assertExists()
                onNodeWithText(AppText.get(R.string.project_link_qr_missed, "blank.png, empty.png")).assertExists()
                onAllNodesWithText("extra7.zip").assertCountEquals(0)
            }
        } finally {
            if (previous == null) System.clearProperty("am.pick") else System.setProperty("am.pick", previous)
        }
    }
}
