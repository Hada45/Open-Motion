@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package app.absentmotion.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import app.absentmotion.R

import app.absentmotion.ui.theme.Am
import java.io.File
import platform.Foundation.NSURL
import platform.WebKit.WKWebView

private operator fun NSURL.plus(anchor: String?): NSURL = anchor?.let { NSURL.URLWithString("#$it", relativeToURL = this) } ?: this
