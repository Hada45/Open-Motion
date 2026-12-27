package androidx.activity.result.contract

import android.net.Uri
import androidx.activity.result.PickVisualMediaRequest
import app.absentmotion.ios.IosPick

abstract class ActivityResultContract<I, O> {
    abstract fun launch(input: I, done: (O) -> Unit)
}

private fun kindOf(request: PickVisualMediaRequest): Int = when (val type = request.mediaType) {
    ActivityResultContracts.PickVisualMedia.VideoOnly -> 1
    ActivityResultContracts.PickVisualMedia.ImageOnly -> 2
    is ActivityResultContracts.PickVisualMedia.SingleMimeType -> when {
        type.mimeType.startsWith("video/") -> 1
        type.mimeType.startsWith("image/") -> 2
        else -> 0
    }
    else -> 0
}

@kotlin.native.ObjCName("JavaContractActivityResultContracts") object ActivityResultContracts {
    class OpenDocument : ActivityResultContract<Array<String>, Uri?>() {
        override fun launch(input: Array<String>, done: (Uri?) -> Unit) = IosPick.files(input.toList(), false) { done(it.firstOrNull()) }
    }
    class OpenMultipleDocuments : ActivityResultContract<Array<String>, List<Uri>>() {
        override fun launch(input: Array<String>, done: (List<Uri>) -> Unit) = IosPick.files(input.toList(), true, done)
    }
    class GetContent : ActivityResultContract<String, Uri?>() {
        override fun launch(input: String, done: (Uri?) -> Unit) = IosPick.files(listOf(input), false) { done(it.firstOrNull()) }
    }
    class CreateDocument(private val mime: String = "*/*") : ActivityResultContract<String, Uri?>() {
        override fun launch(input: String, done: (Uri?) -> Unit) {
            val dir = app.absentmotion.ios.IosOs.exports
            val raw = java.io.File(input).name.ifEmpty { "document" }
            val dot = raw.lastIndexOf('.').takeIf { it > 0 } ?: raw.length
            val base = raw.substring(0, dot)
            val ext = raw.substring(dot)
            var target = java.io.File(dir, raw)
            var n = 2
            while (target.exists()) {
                target = java.io.File(dir, "$base ($n)$ext")
                n++
            }
            done(Uri.fromFile(target))
        }
    }
    class PickVisualMedia : ActivityResultContract<PickVisualMediaRequest, Uri?>() {
        override fun launch(input: PickVisualMediaRequest, done: (Uri?) -> Unit) = IosPick.media(kindOf(input), false) { done(it.firstOrNull()) }
        interface VisualMediaType
        object ImageAndVideo : VisualMediaType
        object ImageOnly : VisualMediaType
        object VideoOnly : VisualMediaType
        class SingleMimeType(val mimeType: String) : VisualMediaType
    }
    class PickMultipleVisualMedia(val max: Int = 100) : ActivityResultContract<PickVisualMediaRequest, List<Uri>>() {
        override fun launch(input: PickVisualMediaRequest, done: (List<Uri>) -> Unit) =
            IosPick.media(kindOf(input), (input.maxItems ?: max).coerceAtLeast(1), done)
    }
    class RequestPermission : ActivityResultContract<String, Boolean>() {
        override fun launch(input: String, done: (Boolean) -> Unit) = app.absentmotion.ios.IosGalleryAccess.ask(arrayOf(input)) { done(it[input] == true) }
    }
    class RequestMultiplePermissions : ActivityResultContract<Array<String>, Map<String, Boolean>>() {
        override fun launch(input: Array<String>, done: (Map<String, Boolean>) -> Unit) = app.absentmotion.ios.IosGalleryAccess.ask(input, done)
    }
    class StartActivityForResult : ActivityResultContract<android.content.Intent, Any?>() {
        override fun launch(input: android.content.Intent, done: (Any?) -> Unit) = done(null)
    }
}
