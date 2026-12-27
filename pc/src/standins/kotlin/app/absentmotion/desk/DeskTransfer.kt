package app.absentmotion.desk

import android.net.Uri
import app.absentmotion.ui.editor.Incoming
import app.absentmotion.ui.editor.freePicture
import app.absentmotion.ui.editor.mediaLinks
import java.awt.Image
import java.awt.Toolkit
import java.awt.datatransfer.Clipboard
import java.awt.datatransfer.ClipboardOwner
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

internal object DeskTransfer {
    private val LayerFlavor = DataFlavor("application/x-absentmotion-layers;class=java.lang.String", "AbsentMotion layers")

    private object Layers : Transferable, ClipboardOwner {
        override fun getTransferDataFlavors() = arrayOf(LayerFlavor)
        override fun isDataFlavorSupported(flavor: DataFlavor) = flavor == LayerFlavor
        override fun getTransferData(flavor: DataFlavor): Any = if (flavor == LayerFlavor) "" else throw UnsupportedFlavorException(flavor)
        override fun lostOwnership(clipboard: Clipboard, contents: Transferable) {}
    }

    var board: () -> Clipboard? = { runCatching { Toolkit.getDefaultToolkit().systemClipboard }.getOrNull() }

    private val clipboard: Clipboard? get() = board()

    private class Picture(private val image: Image) : Transferable {
        override fun getTransferDataFlavors() = arrayOf(DataFlavor.imageFlavor)
        override fun isDataFlavorSupported(flavor: DataFlavor) = flavor == DataFlavor.imageFlavor
        override fun getTransferData(flavor: DataFlavor): Any = if (flavor == DataFlavor.imageFlavor) image else throw UnsupportedFlavorException(flavor)
    }

    fun putPicture(file: File): Boolean = runCatching {
        val image = ImageIO.read(file) ?: return false
        val board = clipboard ?: return false
        board.setContents(Picture(image), null)
        true
    }.getOrDefault(false)

    fun markLayers() { runCatching { clipboard?.setContents(Layers, Layers) } }

    fun layersOnClipboard(): Boolean = runCatching { clipboard?.isDataFlavorAvailable(LayerFlavor) ?: true }.getOrDefault(true)

    fun clipboard(inbox: File): Incoming? = runCatching { clipboard?.getContents(null) }.getOrNull()?.let { read(it, inbox) }

    fun read(transfer: Transferable, inbox: File): Incoming? {
        val flavors = runCatching { transfer.transferDataFlavors }.getOrNull().orEmpty().filterNotNull()
        if (flavors.isEmpty()) return null
        fun data(flavor: DataFlavor): Any? = runCatching { transfer.getTransferData(flavor) }.getOrNull()
        fun text(mime: String) = flavors.filter { it.isMimeTypeEqual(mime) && it.representationClass == String::class.java }.firstNotNullOfOrNull { data(it) as? String }
        val files = flavors.firstOrNull { it.isFlavorJavaFileListType }?.let { data(it) as? List<*> }.orEmpty().filterIsInstance<File>().filter { it.isFile }
            .ifEmpty { uriListFiles(text("text/uri-list")) }
        if (files.isNotEmpty()) return Incoming(files.map(Uri::fromFile))
        val urls = flavors.filter { it.representationClass == java.net.URL::class.java }.mapNotNull { (data(it) as? java.net.URL)?.toString() }
        val plain = if (flavors.any { it == DataFlavor.stringFlavor }) data(DataFlavor.stringFlavor) as? String else null
        val links = mediaLinks(text("text/html"), (listOfNotNull(text("text/uri-list")) + urls).joinToString("\n"), plain)
        val picture = if (flavors.any { it == DataFlavor.imageFlavor }) (data(DataFlavor.imageFlavor) as? Image)?.let { save(it, inbox) } else null
        return Incoming(links = links, picture = picture)
    }

    private fun save(image: Image, inbox: File): Uri? {
        val loaded = image as? BufferedImage ?: javax.swing.ImageIcon(image).image
        val width = loaded.getWidth(null)
        val height = loaded.getHeight(null)
        if (width <= 0 || height <= 0) return null
        val pixels = loaded as? BufferedImage ?: BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB).also { it.createGraphics().apply { drawImage(loaded, 0, 0, null); dispose() } }
        val file = freePicture(inbox)
        return runCatching { if (ImageIO.write(pixels, "png", file)) Uri.fromFile(file) else null }.getOrNull()
    }
}

internal fun uriListFiles(list: String?): List<File> = list.orEmpty().lineSequence().map { it.trim() }
    .filter { it.startsWith("file:", ignoreCase = true) }
    .mapNotNull { runCatching { File(java.net.URI(it)) }.getOrNull() ?: Uri.parse(it).toFile() }
    .filter { it.isFile }.toList()
