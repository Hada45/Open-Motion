package androidx.compose.ui.layout

import androidx.compose.ui.geometry.Offset

interface LayoutCoordinates {
    val isAttached: Boolean
    val size: androidx.compose.ui.unit.IntSize
    fun localPositionOf(sourceCoordinates: LayoutCoordinates, relativeToSource: Offset = Offset.Zero): Offset
    fun windowToLocal(relativeToWindow: Offset): Offset
}
