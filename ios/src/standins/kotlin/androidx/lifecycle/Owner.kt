package androidx.lifecycle.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.AppLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner

val LocalLifecycleOwner = staticCompositionLocalOf<LifecycleOwner> { AppLifecycle }

@Composable
fun Lifecycle.currentStateAsState(): State<Lifecycle.State> = remember(this) { derivedStateOf { currentState } }
