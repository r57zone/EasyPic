@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.r57zone.easypic.ui

import com.r57zone.easypic.R
import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import com.r57zone.easypic.GalleryViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp

/** Статичные обои: рамка с пропорциями экрана, по умолчанию по центру; двигаем, чтобы выбрать область. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WallpaperScreen(vm: GalleryViewModel, id: Long, which: Int, mode: String, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val item = remember(id) { vm.all.value.firstOrNull { it.id == id } }
    if (item == null) {
        LaunchedEffect(Unit) { onClose() }
        return
    }

    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var box by remember { mutableStateOf(IntSize.Zero) }
    var frame by remember { mutableStateOf<Rect?>(null) }
    var saving by remember { mutableStateOf(false) }

    // реальный размер экрана вместе с системными панелями; иначе обои чуть «ездят» (~20 px)
    val bounds = ctx.getSystemService(android.view.WindowManager::class.java).maximumWindowMetrics.bounds
    val screenW = minOf(bounds.width(), bounds.height())
    val screenH = maxOf(bounds.width(), bounds.height())
    val outW = if (mode == "scroll") screenW * 2 else screenW   // прокручиваемые: два экрана в ширину
    val ratio = outW.toFloat() / screenH

    LaunchedEffect(id) {
        val b = withContext(Dispatchers.IO) { decodeBitmap(ctx, item.uri) }
        if (b == null) {
            Toast.makeText(ctx, str(R.string.could_not_open_the_image), Toast.LENGTH_SHORT).show()
            onClose()
        } else bitmap = b
    }

    val density = LocalDensity.current
    val slop = with(density) { 36.dp.toPx() }
    val minSide = with(density) { 56.dp.toPx() }

    val bmp = bitmap
    val fit = remember(bmp, box) {
        if (bmp != null && box.width > 0 && box.height > 0)
            fitRect(bmp.width, bmp.height, box.width.toFloat(), box.height.toFloat())
        else null
    }
    LaunchedEffect(fit) { frame = fit?.let { frameFor(ratio, it) } }   // по умолчанию — центр

    fun apply() {
        val b = bmp ?: return
        val f = frame ?: return
        val ir = fit ?: return
        scope.launch {
            saving = true
            val ok = withContext(Dispatchers.Default) {
                val sx = b.width / ir.width
                val sy = b.height / ir.height
                val x = ((f.left - ir.left) * sx).roundToInt().coerceIn(0, b.width - 1)
                val y = ((f.top - ir.top) * sy).roundToInt().coerceIn(0, b.height - 1)
                val w = (f.width * sx).roundToInt().coerceIn(1, b.width - x)
                val h = (f.height * sy).roundToInt().coerceIn(1, b.height - y)
                // результат ровно по размеру экрана: нечего прокручивать в статичном режиме
                scaleSmooth(Bitmap.createBitmap(b, x, y, w, h), outW, screenH)
            }.let { vm.repo.setWallpaperBitmap(it, which) }
            saving = false
            Toast.makeText(ctx, if (ok) str(R.string.done) else str(R.string.failed), Toast.LENGTH_SHORT).show()
            if (ok) onClose()
        }
    }

    Scaffold(topBar = {
        AppCenterTopBar(
            title = { Text(str(R.string.set_as_menu)) },
            navigationIcon = { BackIcon(onClose) },
            actions = { IconButton(onClick = { apply() }) { Icon(Icons.Default.Check, str(R.string.done)) } }
        )
    }, bottomBar = {
        BottomAppBar {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                // сброс области обратно в центр
                TextButton(onClick = { frame = fit?.let { frameFor(ratio, it) } }) { Text(str(R.string.default_label)) }
            }
        }
    }) { pad ->
        Box(Modifier.padding(pad).fillMaxSize().background(Color.Black).onSizeChanged { box = it }) {
            if (bmp == null) {
                CircularProgressIndicator(Modifier.align(Alignment.Center))
            } else {
                Image(bmp.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                Canvas(
                    Modifier.fillMaxSize().pointerInput(fit) {
                        var handle = 0
                        detectDragGestures(
                            onDragStart = { start -> handle = frame?.let { pickHandle(it, start, slop) } ?: 0 },
                            onDrag = { change, drag ->
                                val f = frame
                                val ir = fit
                                if (handle != 0 && f != null && ir != null) {
                                    // внутри рамки — двигаем, за края/углы — меняем размер (пропорции экрана сохраняются)
                                    frame = adjustLocked(f, handle, drag, ir, minSide, ratio)
                                    change.consume()
                                }
                            }
                        )
                    }
                ) { frame?.let { drawCropOverlay(it, handles = true) } }
            }
            if (bmp != null) {
                Text(
                    if (mode == "scroll") str(R.string.scrolling_wallpaper_area) else str(R.string.static_wallpaper_area),
                    color = Color.White,
                    modifier = Modifier.align(Alignment.TopCenter).padding(8.dp)
                        .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 10.dp, vertical = 3.dp)
                )
            }
            if (saving) CircularProgressIndicator(Modifier.align(Alignment.Center))
        }
    }
}
