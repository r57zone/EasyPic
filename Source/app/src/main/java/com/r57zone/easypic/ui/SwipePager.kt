@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.r57zone.easypic.ui

import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt

// Параметры листания. Всё просто: палец сдвинули дальше порога — листаем в сторону сдвига; скорость броска не важна.
private const val FLIP_DELTA_PX = 90f  // порог сдвига в пикселях экрана: больше — листаем, меньше — возвращаемся
private const val BACK_PX = 90f        // палец вернули назад от самой дальней точки больше чем на столько — «передумал», остаёмся
private const val SETTLE_MS = 260      // длительность доезда страницы
private const val SLIDESHOW_MS = 450   // переход в слайдшоу
private const val GAP_DP = 24f         // зазор между фото, как у QuickPic
private const val EDGE_RESISTANCE = 0.35f  // «резинка» на первом/последнем фото

/** Кривая «вязкой жидкости» (та же, что у QuickPic и Scroller): быстрый старт и мягкое торможение. */
private val ViscousEasing = Easing { x ->
    fun v(t: Float): Float {
        val f = 6f * t
        return if (f < 1f) f - (1f - exp(-f)) else (1f - exp(1f - f)) * (1f - 0.36787945f) + 0.36787945f
    }
    v(x) / v(1f)
}

@Stable
class SwipePagerState(initialPage: Int) {
    var currentPage by mutableStateOf(initialPage)
    var offset by mutableStateOf(0f)        // смещение при перетаскивании, px
    var widthPx by mutableStateOf(0f)
    var gapPx by mutableStateOf(0f)

    /** Доехать до страницы [target] (текущая или соседняя) и перейти на неё. */
    suspend fun settleTo(target: Int, durationMs: Int = SETTLE_MS) {
        val to = (currentPage - target) * (widthPx + gapPx)
        animate(offset, to, animationSpec = tween(durationMs, easing = ViscousEasing)) { value, _ -> offset = value }
        currentPage = target
        offset = 0f
    }

    private var edgePeak = 0f   // самое дальнее смещение при перетягивании от края

    /** Палец тянет страницу, когда увеличенная картинка упёрлась в край. «Резинка» только на самом первом/последнем фото. */
    fun edgeDrag(dx: Float, count: Int) {
        val next = offset + dx
        val outward = abs(next) > abs(offset)
        val atEdge = (currentPage == 0 && next > 0f) || (currentPage == count - 1 && next < 0f)
        offset += if (atEdge && outward) dx * EDGE_RESISTANCE else dx
        if (abs(offset) > abs(edgePeak)) edgePeak = offset
    }

    /** Отпустили палец после перетягивания: листаем или возвращаем — по тем же правилам, что и обычный свайп. */
    suspend fun edgeRelease(count: Int) {
        val delta = offset
        val peak = edgePeak
        edgePeak = 0f
        val retreated = abs(peak) - abs(delta) >= BACK_PX || peak * delta < 0f
        val target = when {
            retreated -> currentPage
            delta >= FLIP_DELTA_PX -> currentPage - 1
            delta <= -FLIP_DELTA_PX -> currentPage + 1
            else -> currentPage
        }.coerceIn(0, count - 1)
        settleTo(target)
    }

    /** Страница, которая сейчас занимает больше половины экрана: по ней обновляется шапка, не дожидаясь конца анимации. */
    fun nearestPage(count: Int): Int {
        val step = widthPx + gapPx
        if (step <= 0f) return currentPage.coerceIn(0, count - 1)
        return (currentPage - (offset / step).roundToInt()).coerceIn(0, count - 1)
    }

    /** Для слайдшоу: к соседней странице — с анимацией, к далёкой — сразу. */
    suspend fun animateTo(target: Int, count: Int) {
        val t = target.coerceIn(0, count - 1)
        if (abs(t - currentPage) == 1) settleTo(t, SLIDESHOW_MS) else { currentPage = t; offset = 0f }
    }
}

/**
 * Листание фото: на экране текущая страница и соседние, между ними зазор.
 * Переключение — по знаку сдвига пальца, если он больше [FLIP_DELTA_PX] пикселей (скорость броска не учитывается).
 */
@Composable
fun SwipePager(
    state: SwipePagerState, count: Int, swipeEnabled: Boolean, modifier: Modifier = Modifier,
    content: @Composable (Int) -> Unit
) {
    val density = LocalDensity.current
    val gap = with(density) { GAP_DP.dp.toPx() }
    val scope = rememberCoroutineScope()
    val job = remember { arrayOfNulls<Job>(1) }
    SideEffect { state.gapPx = gap }

    Box(
        modifier.clipToBounds()
            .onSizeChanged { state.widthPx = it.width.toFloat() }
            .pointerInput(swipeEnabled, count) {
                if (!swipeEnabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    job[0]?.cancel()
                    var lastX = down.position.x
                    var peak = 0f   // самый дальний сдвиг от места касания (со знаком)
                    fun track(x: Float) {
                        lastX = x
                        val d = x - down.position.x
                        if (abs(d) > abs(peak)) peak = d
                    }

                    fun rubber(dx: Float): Float {
                        val next = state.offset + dx
                        val atEdge = (state.currentPage == 0 && next > 0f) ||
                            (state.currentPage == count - 1 && next < 0f)
                        return if (atEdge) dx * EDGE_RESISTANCE else dx
                    }

                    val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { change, over ->
                        change.consume()
                        track(change.position.x)
                        state.offset += rubber(over)
                    }
                    if (drag != null) {
                        track(drag.position.x)
                        horizontalDrag(drag.id) { change ->
                            track(change.position.x)
                            state.offset += rubber(change.positionChange().x)
                            change.consume()
                        }
                        // сколько палец прошёл по горизонтали: знак — направление, порог — FLIP_DELTA_PX
                        val delta = lastX - down.position.x
                        // «передумал»: палец вернули назад (или за точку касания) — остаёмся на месте без перелистывания
                        val retreated = abs(peak) - abs(delta) >= BACK_PX || peak * delta < 0f
                        val target = when {
                            retreated -> state.currentPage
                            delta >= FLIP_DELTA_PX -> state.currentPage - 1
                            delta <= -FLIP_DELTA_PX -> state.currentPage + 1
                            else -> state.currentPage
                        }.coerceIn(0, count - 1)
                        job[0] = scope.launch { state.settleTo(target) }
                    }
                }
            }
    ) {
        for (i in (state.currentPage - 1)..(state.currentPage + 1)) {
            if (i in 0 until count) {
                key(i) {
                    Box(
                        Modifier.fillMaxSize().graphicsLayer {
                            translationX = state.offset + (i - state.currentPage) * (state.widthPx + state.gapPx)
                        }
                    ) { content(i) }
                }
            }
        }
    }
}
