package androidx.activity.compose

import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf

@Composable
fun <I, O> rememberLauncherForActivityResult(contract: ActivityResultContract<I, O>, onResult: (O) -> Unit): ActivityResultLauncher<I> {
    val latest by rememberUpdatedState(onResult)
    val shown by rememberUpdatedState(contract)
    return remember { ActivityResultLauncher { input -> shown.launch(input) { result -> app.absentmotion.ios.Main.post { latest(result) } } } }
}

class DeskActivity { fun shouldShowRequestPermissionRationale(permission: String) = false; fun recreate() {}; fun finish() {} }

val LocalActivity = staticCompositionLocalOf<DeskActivity?> { DeskActivity() }
