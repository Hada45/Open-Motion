package app.absentmotion.platform

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.absentmotion.R
import app.absentmotion.ui.theme.Am
import kotlinx.coroutines.delay

private const val LoadingAfterMs = 350L
private const val LoadingAtMostMs = 30_000L

@Composable
internal fun SceneLoadingOverlay(waiting: Boolean, key: Any? = null) {
    var shown by remember(key) { mutableStateOf(false) }
    LaunchedEffect(waiting, key) {
        if (waiting) {
            delay(LoadingAfterMs)
            shown = true
            delay(LoadingAtMostMs)
        }
        shown = false
    }
    AnimatedVisibility(shown && waiting, enter = fadeIn(tween(160)), exit = fadeOut(tween(160))) {
        val label = stringResource(R.string.about_loading)
        Box(Modifier.fillMaxSize().background(Am.PreviewBg), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(Modifier.size(28.dp).semantics { contentDescription = label }, color = Am.Accent, strokeWidth = 2.5.dp)
        }
    }
}
