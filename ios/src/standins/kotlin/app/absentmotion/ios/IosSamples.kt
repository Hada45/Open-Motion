package app.absentmotion.ios

import app.absentmotion.library.ProjectStore
import app.absentmotion.model.Scene
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object IosSamples {
    @Throws(Exception::class)
    suspend fun install(store: ProjectStore, context: android.content.Context, changed: () -> Unit) = fromSwift(Dispatchers.IO) {
        val marker = File(IosOs.dataDir, "samples-installed")
        val bundled = File(IosOs.bundle, "samples")
        if (marker.exists() || !bundled.isDirectory) return@fromSwift
        val media = File(context.filesDir, "samples")
        try {
            media.mkdirs()
            File(bundled, "media").listFiles()?.forEach { it.copyTo(File(media, it.name), overwrite = true) }
        } catch (e: Exception) {
            android.util.Log.e("AMSamples", "cannot copy sample media", e)
            media.deleteRecursively()
            return@fromSwift
        }
        val prefix = "file://" + media.absolutePath + "/"
        File(bundled, "scenes").listFiles { f -> f.extension == "xml" }?.sortedByDescending { it.name }?.forEach { file ->
            runCatching { store.create(Scene.parse(file.readText().replace("testdata/media/", prefix))) }
                .onFailure { android.util.Log.e("AMSamples", "cannot add ${file.name}", it) }
        }
        runCatching { marker.writeText("1") }.onFailure { android.util.Log.e("AMSamples", "cannot mark samples installed", it) }
        withContext(Dispatchers.Main) { changed() }
    }
}
