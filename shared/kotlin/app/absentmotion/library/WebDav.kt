package app.absentmotion.library

import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Base64

internal object WebDav {
    fun upload(folder: String, user: String, password: String, file: File, name: String, step: () -> Unit = {}): String {
        val base = folder.trim()
        if (!base.startsWith("http://") && !base.startsWith("https://")) throw IOException("the server address must start with http:// or https://")
        val target = URL(base.trimEnd('/') + "/" + URLEncoder.encode(name, "UTF-8").replace("+", "%20"))
        val connection = target.openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "PUT"
            connection.doOutput = true
            connection.connectTimeout = 20_000
            connection.readTimeout = (120_000L + file.length() / 5_000L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            connection.setRequestProperty("Content-Type", "application/octet-stream")
            if (user.isNotEmpty()) {
                val token = Base64.getEncoder().encodeToString("$user:$password".toByteArray(Charsets.UTF_8))
                connection.setRequestProperty("Authorization", "Basic $token")
            }
            connection.setFixedLengthStreamingMode(file.length())
            file.inputStream().use { input -> connection.outputStream.use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    step()
                    val n = input.read(buffer)
                    if (n < 0) break
                    output.write(buffer, 0, n)
                }
            } }
            val code = connection.responseCode
            if (code !in 200..299) {
                val message = connection.errorStream?.bufferedReader()?.use { it.readText().take(300) }.orEmpty()
                throw IOException("HTTP $code${if (message.isBlank()) "" else ": $message"}")
            }
            return target.toString()
        } finally {
            connection.disconnect()
        }
    }
}
