package app.absentmotion.ui.editor.effects

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.ai.AiKind
import app.absentmotion.ai.AiMark
import app.absentmotion.ai.fixTarget
import app.absentmotion.ai.quick
import app.absentmotion.ai.slowmo
import app.absentmotion.ai.smoothingOf
import app.absentmotion.export.FrameInterpolation
import app.absentmotion.export.MotionBlur
import app.absentmotion.ai.restorable
import app.absentmotion.ai.withoutAiMark
import app.absentmotion.editor.EditorState
import app.absentmotion.ui.editor.ChromeIcons
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.HoldName

internal val AiMarkRowHeight = 37.dp
internal val AiMarkRowGap = 6.5.dp

internal fun AiMark.titleParts(): List<Int> {
    val kind = kind ?: return emptyList()
    val smooth = smoothingOf(node["option"])?.takeIf { kind == AiKind.Smooth }
    val parts = listOfNotNull(source?.title, enhance?.mode?.title, R.string.smooth_slowmo_model_quick.takeIf { quick }, smooth?.method?.takeIf { it != FrameInterpolation.Off && !quick }?.label,
        smooth?.level?.label?.takeIf { smooth.method != FrameInterpolation.Off && !quick }, R.string.export_motion_blur.takeIf { smooth != null && smooth.blur != MotionBlur.Off })
    return listOf(if (kind == AiKind.Smooth && !slowmo) R.string.smooth_clip else kind.title) + parts
}

@Composable
internal fun AiMarkRow(state: EditorState, mark: AiMark) {
    val kind = mark.kind ?: return
    val name = mark.titleParts().map { stringResource(it) }.joinToString(" · ")
    Row(Modifier.padding(start = 6.5.dp, end = 6.5.dp, top = AiMarkRowGap).fillMaxWidth().height(AiMarkRowHeight).clip(RoundedCornerShape(5.dp)).background(Am.Field),
        verticalAlignment = Alignment.CenterVertically) {
        Text(name, Modifier.weight(1f).padding(start = 12.dp), color = Am.OnDark, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (kind == AiKind.Enhance && mark.attribute == "fillImage" && mark.original != null && mark.result != null) {
            Text(stringResource(R.string.ai_compare), Modifier.clickable {
                state.enhanceCompare = CompareImages(mark.original!!, mark.result!!, mark.media?.orientation ?: 0, state.scene.media(mark.result!!)?.orientation ?: 0)
            }.padding(horizontal = 6.dp), color = Am.Accent, fontSize = 12.sp, maxLines = 1)
        }
        if (kind == AiKind.Background || kind == AiKind.Video) state.selectedId?.takeIf { state.scene.layer(it)?.fixTarget != null }?.let { id ->
            Text(stringResource(R.string.cutout_fix), Modifier.clickable { state.fixCutout(id) }.padding(horizontal = 6.dp), color = Am.Accent, fontSize = 12.sp, maxLines = 1)
        }
        if (kind.ai && !mark.quick) Text(stringResource(R.string.ai), Modifier.padding(horizontal = 6.dp).clip(RoundedCornerShape(3.dp)).background(Am.Accent).padding(horizontal = 5.dp, vertical = 1.dp),
            color = Am.OnAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        if (mark.restorable) Box(Modifier.size(36.dp).clickable { state.selectedId?.let { id -> state.edit { it.withoutAiMark(id, kind) } } }) {
            Icon(ChromeIcons.Trash, stringResource(R.string.ai_mark_restore), Modifier.fillMaxSize().padding(7.dp), tint = Am.OnDark)
            HoldName(stringResource(R.string.restore))
        }
        else Spacer(Modifier.width(12.dp))
    }
}
