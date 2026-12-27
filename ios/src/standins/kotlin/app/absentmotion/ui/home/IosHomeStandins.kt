package app.absentmotion.ui.home

import androidx.compose.runtime.Composable
import app.absentmotion.R
import app.absentmotion.library.ProjectQrMaxPictures
import app.absentmotion.platform.Context
import app.absentmotion.platform.Uri


fun readProjectQrPicture(context: Context, uri: Uri): List<String> = uri.path?.let { app.absentmotion.ios.IosHost.native?.qrCodes(it) }.orEmpty()

fun sendDeviceName(context: Context): String = platform.UIKit.UIDevice.currentDevice.name.take(64).ifBlank { "iPhone" }

fun sendWifiName(context: Context): String? = null

fun wifiSettings(context: Context): (() -> Unit)? = null

fun holdFastWifi(context: Context): () -> Unit = {}

fun sendHelp(): Pair<Int, Int?> = R.string.send_help_linux to null

fun openSendSettings() {}

object Updater {
    fun inApp(context: Context, source: UpdateSource): Boolean = false
    fun reveal(): Boolean = false
}
