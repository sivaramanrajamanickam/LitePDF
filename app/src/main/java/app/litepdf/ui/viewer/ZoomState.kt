package app.litepdf.ui.viewer

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Pinch-zoom and pan for the whole page list. Content is scaled from the top-left corner;
 * vertical panning beyond the zoomed viewport scrolls the list itself, so zoomed reading flows
 * from page to page. [settled] changes only when a gesture ends, which triggers sharper renders.
 */
@Stable
class ZoomState(val list: LazyListState) {
    var scale by mutableFloatStateOf(1f); private set
    var offsetX by mutableFloatStateOf(0f); private set
    var offsetY by mutableFloatStateOf(0f); private set
    var settled by mutableFloatStateOf(1f); private set
    var width = 1f
    var height = 1f
    private var anim: Job? = null

    fun transform(zoom: Float, pan: Offset, centroid: Offset) {
        val newScale = (scale * zoom).coerceIn(1f, MAX)
        val z = newScale / scale
        var ox = centroid.x - (centroid.x - offsetX) * z + pan.x
        var oy = centroid.y - (centroid.y - offsetY) * z + pan.y
        scale = newScale
        ox = ox.coerceIn(width - width * scale, 0f)
        val minY = height - height * scale
        if (oy > 0f) { list.dispatchRawDelta(-oy / scale); oy = 0f }
        else if (oy < minY) { list.dispatchRawDelta(-(oy - minY) / scale); oy = minY }
        offsetX = ox; offsetY = oy
        if (scale <= 1.001f) { scale = 1f; offsetX = 0f; offsetY = 0f }
    }

    fun settle() { settled = scale }

    fun animateTo(scope: CoroutineScope, target: Float, focus: Offset) {
        anim?.cancel()
        anim = scope.launch {
            val a = Animatable(scale)
            a.animateTo(target, tween(220)) { transform(value / scale, Offset.Zero, focus) }
            settle()
        }
    }

    fun reset() { scale = 1f; offsetX = 0f; offsetY = 0f; settled = 1f }

    fun fling(scope: CoroutineScope, velocityY: Float) {
        if (scale <= 1f) return
        anim?.cancel()
        anim = scope.launch {
            var last = 0f
            list.scroll {
                AnimationState(0f, -velocityY / scale).animateDecay(exponentialDecay()) {
                    scrollBy(value - last); last = value
                }
            }
        }
    }

    companion object { const val MAX = 5f }
}

/** Two fingers always zoom; one finger pans only while zoomed (otherwise the list scrolls normally). */
fun Modifier.zoomable(state: ZoomState, scope: CoroutineScope): Modifier = pointerInput(state) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val tracker = VelocityTracker()
        var handled = false
        do {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val pressed = event.changes.count { it.pressed }
            if (pressed >= 2 || state.scale > 1.01f) {
                val zoom = if (pressed >= 2) event.calculateZoom() else 1f
                val pan = event.calculatePan()
                val centroid = event.calculateCentroid(useCurrent = true)
                if (zoom != 1f || pan != Offset.Zero) {
                    state.transform(zoom, pan, if (centroid.isSpecified()) centroid else Offset.Zero)
                    handled = true
                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                }
                if (pressed == 1) event.changes.firstOrNull { it.pressed }?.let { tracker.addPosition(it.uptimeMillis, it.position) }
            }
        } while (event.changes.any { it.pressed })
        if (handled) {
            state.settle()
            if (state.scale > 1.01f) state.fling(scope, tracker.calculateVelocity().y)
        }
    }
}

private fun Offset.isSpecified() = x.isFinite() && y.isFinite()
