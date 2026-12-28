package app.absentmotion.ui.editor.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.FullColor
import app.absentmotion.editor.KeyTarget
import app.absentmotion.effects.EffectParam
import app.absentmotion.model.Layer
import app.absentmotion.model.PropRef
import app.absentmotion.model.parseColor
import app.absentmotion.platform.LocalContext
import app.absentmotion.platform.rememberMediaPicker
import app.absentmotion.ui.editor.LocalEditorScope
import app.absentmotion.ui.editor.deskVerticalScroll
import app.absentmotion.ui.theme.Am

internal val LightIntensity = EffectParam("intensity", "", "float", "1", 0f, 4f, 0.01f)
internal val LightFalloff = EffectParam("falloff", "", "float", "1", 0f, 100f, 0.05f)
internal val LightShadowStrength = EffectParam("shadowStrength", "", "float", "0.6", 0f, 1f, 0.01f)
internal val LightShadowSoftness = EffectParam("shadowSoftness", "", "float", "20", 0f, 200f, 0.5f)
internal val LightPhotoTurn = EffectParam("photoTurn", "", "angle", "0", -3600f, 3600f, 1f)
internal val LightColorRef = PropRef.shape("color")

internal val Layer.lightType: String get() = node["type"] ?: "directional"
internal val Layer.lightShadows: Boolean get() = node["shadows"] == "true" && (lightType == "directional" || lightType == "point")

internal fun EditorState.lightPhoto(layer: Layer): String? = layer.node["fillImage"]?.let { uri -> scene.media(uri)?.filename?.ifEmpty { null } ?: uri.substringAfterLast('/') }

internal fun Layer.withLightShadows(on: Boolean): Layer = copy(node = node.copy(attrs = if (on) node.attrs + ("shadows" to "true") else node.attrs - "shadows"))

internal fun lightDefault(active: String): String = listOf(LightShadowStrength, LightShadowSoftness, LightPhotoTurn).find { it.id == active }?.default ?: "1"

@Composable
internal fun LightPanel(state: EditorState, layer: Layer, modifier: Modifier = Modifier) {
    var active by remember { mutableStateOf("intensity") }
    val type = layer.lightType
    val shadows = layer.lightShadows
    val colour = parseColor(layer.propText("color")) ?: 0xffffffff.toInt()
    SideEffect {
        if (type != "point" && active == "falloff" || !shadows && active.startsWith("shadow") || type != "photo" && active == "photoTurn" || type == "photo" && active == "color") active = "intensity"
        state.keyTarget = if (active == "color") KeyTarget(LightColorRef, "#ffffffff", "color") else KeyTarget(PropRef.shape(active), lightDefault(active))
    }
    val context = LocalContext.current
    val scope = LocalEditorScope.current
    val picker = rememberMediaPicker(imageOnly = true) { uri -> if (uri != null) state.fillFromPick(context, uri, layer.id, scope) }
    Column(modifier.deskVerticalScroll()) {
        Row(Modifier.fillMaxWidth().height(40.dp)) {
            listOf("ambient" to R.string.light_ambient, "directional" to R.string.light_directional, "point" to R.string.light_point, "photo" to R.string.light_photo).forEach { (id, label) ->
                Box(Modifier.weight(1f).padding(2.dp).background(if (id == type) Am.Field else PanelDark)
                    .clickable { state.editSelected { it.copy(node = it.node.with("type", id)) } }, contentAlignment = Alignment.Center) {
                    Text(stringResource(label), color = if (id == type) Am.Accent else Am.OnDark, fontSize = 13.sp, maxLines = 1)
                }
            }
        }
        if (type == "photo") Row(Modifier.fillMaxWidth().height(40.dp).clickable(role = Role.Button, onClick = picker::launch).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            val name = state.lightPhoto(layer)
            Text(stringResource(R.string.light_photo), Modifier.weight(1f), color = Am.OnDark, fontSize = 14.sp)
            Text(name ?: stringResource(R.string.tools_enhance_pick), Modifier.weight(1f), color = if (name != null) Am.OnDark else Am.Caption, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        } else Row(Modifier.fillMaxWidth().height(40.dp).clickable {
            active = "color"
            state.fullColor = FullColor(colour) { value, drag -> state.setColour(LightColorRef, value, if (drag) "light-color" else null) }
        }.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.color), Modifier.weight(1f), color = Am.OnDark, fontSize = 14.sp)
            Box(Modifier.weight(1f).height(28.dp).background(Color(colour)))
        }
        @Composable
        fun numbers(plain: EffectParam, label: Int) {
            val param = plain.copy(label = stringResource(label))
            EffectNumbers(state, param, layer.propText(param.id) ?: param.default, true, active == param.id, { active = param.id }) { text, gesture ->
                active = param.id
                state.editSelected(if (gesture) "light-${param.id}" else null) { it.withProp(param.id, "float", text) }
            }
        }
        numbers(LightIntensity, R.string.light_intensity)
        if (type == "point") numbers(LightFalloff, R.string.light_falloff)
        if (type == "photo") {
            numbers(LightPhotoTurn, R.string.puppet_rotation)
            Text(stringResource(R.string.light_photo_hint), Modifier.padding(horizontal = 8.dp, vertical = 6.dp), color = Am.OnDarkDim, fontSize = 12.sp)
        }
        if (type == "directional" || type == "point") SwitchRow(stringResource(R.string.light_shadows), shadows) { on -> state.editSelected { it.withLightShadows(on) } }
        if (shadows) {
            numbers(LightShadowStrength, R.string.beat_strength)
            numbers(LightShadowSoftness, R.string.cutout_softness)
            Text(stringResource(R.string.light_shadows_hint), Modifier.padding(horizontal = 8.dp, vertical = 6.dp), color = Am.OnDarkDim, fontSize = 12.sp)
        }
    }
}
