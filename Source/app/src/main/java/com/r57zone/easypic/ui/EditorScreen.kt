@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.r57zone.easypic.ui

import com.r57zone.easypic.R
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Flip
import androidx.compose.material.icons.filled.Loop
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.RotateLeft
import androidx.compose.material.icons.filled.RotateRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.r57zone.easypic.GalleryViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val EDGE_L = 1
private const val EDGE_T = 2
private const val EDGE_R = 4
private const val EDGE_B = 8
private const val MOVE = 16

private val EDITABLE = setOf("image/jpeg", "image/png", "image/webp")

/** Пропорции для «Обрезать → пропорции» (+ «Свободно», «Исходные», «Задать…»). */
private val RATIOS = listOf(
    1 to 1, 4 to 3, 3 to 4, 3 to 2, 2 to 3, 16 to 9, 9 to 16, 5 to 4, 4 to 5, 21 to 9
)

/** Разрешения для «Обрезать → разрешение»: от маленьких «для отправки» до Full HD. */
private val RESOLUTIONS = listOf(
    "4:3" to listOf(320 to 240, 640 to 480, 800 to 600, 1024 to 768),
    "3:4" to listOf(240 to 320, 480 to 640, 600 to 800, 768 to 1024),
    "16:9" to listOf(480 to 270, 640 to 360, 854 to 480, 1280 to 720, 1920 to 1080),
    "9:16" to listOf(270 to 480, 360 to 640, 480 to 854, 720 to 1280, 1080 to 1920),
    "3:2" to listOf(480 to 320, 720 to 480, 1200 to 800),
    "2:3" to listOf(320 to 480, 480 to 720, 800 to 1200),
    "1:1" to listOf(256 to 256, 512 to 512, 1024 to 1024)
)

private class Region(val x: Int, val y: Int, val w: Int, val h: Int)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
/** [onSaved]: id итогового файла (тот же — если перезаписали, новый — если сохранили копию) и его папка. */
fun EditorScreen(vm: GalleryViewModel, id: Long, onClose: () -> Unit, onSaved: (Long, String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val actions = rememberMediaActions(vm)
    val item = remember(id) { vm.all.value.firstOrNull { it.id == id } }

    if (item == null || item.isVideo) {
        LaunchedEffect(Unit) {
            Toast.makeText(ctx, str(R.string.this_format_can_t_be), Toast.LENGTH_SHORT).show()
            onClose()
        }
        return
    }

    // jpg/png/webp можно перезаписать; остальные (heic, gif, bmp, avif…) после правки сохраняются как новый jpg
    val native = item.mime in EDITABLE
    var original by remember { mutableStateOf<Bitmap?>(null) }
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var box by remember { mutableStateOf(IntSize.Zero) }
    var scale by remember { mutableStateOf(1f) }              // масштаб фоновой картинки (пинч)
    var offset by remember { mutableStateOf(Offset.Zero) }    // сдвиг фоновой картинки
    var frame by remember { mutableStateOf<Rect?>(null) }     // рамка обрезки (в координатах контейнера)
    var ratio by remember { mutableStateOf<Float?>(null) }    // зафиксированные пропорции (ширина/высота)
    var target by remember { mutableStateOf<IntSize?>(null) } // выходное разрешение
    var dlg by remember { mutableStateOf(0) }                 // 1 = свои пропорции, 2 = своё разрешение, 3 = перезаписать?
    var saving by remember { mutableStateOf(false) }
    var rot by remember { mutableStateOf(0f) }                 // поворот картинки двумя пальцами (предпросмотр)
    var pending by remember { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(id) {
        val b = withContext(Dispatchers.IO) { decodeBitmap(ctx, item.uri) }
        if (b == null) {
            Toast.makeText(ctx, str(R.string.could_not_open_the_image), Toast.LENGTH_SHORT).show()
            onClose()
        } else { original = b; bitmap = b }
    }

    val bmp = bitmap
    val fit = remember(bmp, box) {
        if (bmp != null && box.width > 0 && box.height > 0)
            fitRect(bmp.width, bmp.height, box.width.toFloat(), box.height.toFloat())
        else null
    }
    val density = LocalDensity.current
    val slop = with(density) { 36.dp.toPx() }
    val minSide = with(density) { 56.dp.toPx() }

    // ---------- геометрия ----------
    fun imgRect(s: Float, o: Offset): Rect? {
        val f = fit ?: return null
        val w = f.width * s
        val h = f.height * s
        val cx = box.width / 2f + o.x
        val cy = box.height / 2f + o.y
        return Rect(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f)
    }

    /** Где может находиться рамка: внутри видимой части картинки. */
    fun bounds(): Rect? {
        val r = imgRect(scale, offset) ?: return null
        return r.intersect(Rect(0f, 0f, box.width.toFloat(), box.height.toFloat()))
    }

    /** Картинка всегда должна полностью закрывать рамку. */
    fun coverOffset(o: Offset, s: Float, f: Rect, fr: Rect): Offset {
        val dw = fr.width * s
        val dh = fr.height * s
        val cx = box.width / 2f
        val cy = box.height / 2f
        return Offset(
            safeClamp(o.x, f.right - cx - dw / 2f, f.left - cx + dw / 2f),
            safeClamp(o.y, f.bottom - cy - dh / 2f, f.top - cy + dh / 2f)
        )
    }

    fun resetView(r: Float?) {
        scale = 1f
        offset = Offset.Zero
        frame = fit?.let { frameFor(r, it) }
    }
    // новая картинка (поворот, сброс) или размер → картинка по центру, рамка под выбранные пропорции
    LaunchedEffect(fit, bmp) { resetView(ratio) }

    fun pinch(zoom: Float, pan: Offset, c: Offset) {
        val f = frame ?: return
        val fr = fit ?: return
        val minS = max(f.width / fr.width, f.height / fr.height)
        val ns = (scale * zoom).coerceIn(min(minS, 10f), 10f)
        val cc = c - Offset(box.width / 2f, box.height / 2f)
        val ds = ns / scale
        offset = coverOffset(cc - (cc - offset) * ds + pan, ns, f, fr)
        scale = ns
    }

    fun region(b: Bitmap): Region? {
        val ir = imgRect(scale, offset) ?: return null
        val f = frame ?: return null
        val sx = b.width / ir.width
        val sy = b.height / ir.height
        val x = ((f.left - ir.left) * sx).roundToInt().coerceIn(0, b.width - 1)
        val y = ((f.top - ir.top) * sy).roundToInt().coerceIn(0, b.height - 1)
        val w = (f.width * sx).roundToInt().coerceIn(1, b.width - x)
        val h = (f.height * sy).roundToInt().coerceIn(1, b.height - y)
        return Region(x, y, w, h)
    }

    fun produce(b: Bitmap): Bitmap? {
        val rg = region(b) ?: return null
        var out = if (rg.w == b.width && rg.h == b.height) b else Bitmap.createBitmap(b, rg.x, rg.y, rg.w, rg.h)
        target?.let { out = scaleSmooth(out, it.width, it.height) }
        return out
    }

    // ---------- действия ----------
    suspend fun rotateNow(deg: Float) {
        val b = bitmap ?: return
        bitmap = withContext(Dispatchers.Default) { b.rotated(deg) }
    }

    fun rotate(deg: Float) { scope.launch { rotateNow(deg) } }

    fun flip(horizontal: Boolean) {
        val b = bitmap ?: return
        scope.launch { bitmap = withContext(Dispatchers.Default) { b.flipped(horizontal) } }
    }

    /** Отпустили два пальца: докручиваем до ближайших 0/90/180/270° и поворачиваем картинку по-настоящему. */
    fun snapRotation(angle: Float) {
        // осознанный поворот (больше порога) фиксируется шагами по 90° в сторону вращения; меньше порога — без поворота
        val steps = if (abs(angle) < ROTATE_START_DEG) 0 else {
            val n = max(1, (abs(angle) / 90f).roundToInt())
            if (angle < 0f) -n else n
        }
        val target = steps * 90
        scope.launch {
            androidx.compose.animation.core.animate(
                rot, target.toFloat(), animationSpec = androidx.compose.animation.core.tween(220)
            ) { v, _ -> rot = v }
            val q = ((target % 360) + 360) % 360
            if (q != 0) rotateNow(q.toFloat())
            rot = 0f
        }
    }

    fun setRatio(w: Int, h: Int) {
        val r = w.toFloat() / h
        ratio = r; target = null
        resetView(r)
    }

    fun setResolution(w: Int, h: Int) {
        val r = w.toFloat() / h
        ratio = r; target = IntSize(w, h)
        resetView(r)
    }

    fun reset() {
        bitmap = original
        rot = 0f
        ratio = null; target = null
        resetView(null)
    }

    fun overwrite(out: Bitmap) {
        actions.withWriteAccess(listOf(item.uri)) {
            scope.launch {
                saving = true
                val ok = vm.repo.overwrite(item, out)
                if (ok) vm.refreshNow()
                saving = false
                Toast.makeText(ctx, if (ok) str(R.string.saved) else str(R.string.could_not_save), Toast.LENGTH_SHORT).show()
                if (ok) onSaved(item.id, item.folderPath)       // открываем изменённый файл
            }
        }
    }

    fun saveCopy(out: Bitmap, jpeg: Boolean = false) {
        scope.launch {
            saving = true
            val name = uniqueName(vm.all.value, item, if (jpeg) ".jpg" else null)
            val newId = vm.repo.saveNew(item, out, name, if (jpeg) "image/jpeg" else item.mime)
            if (newId != null) vm.refreshNow()
            saving = false
            Toast.makeText(ctx, if (newId != null) str(R.string.saved_as, name) else str(R.string.could_not_save), Toast.LENGTH_SHORT).show()
            if (newId != null) onSaved(newId, item.folderPath)   // открываем новый файл
        }
    }

    fun done() {
        val b = bitmap ?: return
        scope.launch {
            saving = true
            val out = withContext(Dispatchers.Default) { produce(b) }
            saving = false
            when {
                out == null -> {}
                out === original -> onClose()           // ничего не менялось
                !native -> saveCopy(out, jpeg = true)   // другой формат → новый файл jpg
                else -> { pending = out; dlg = 3 }      // «Перезаписать файл?»
            }
        }
    }

    fun adjust(fr: Rect, m: Int, d: Offset, bd: Rect): Rect {
        val r = ratio
        return if (r == null) adjustFree(fr, m, d, bd, minSide) else adjustLocked(fr, m, d, bd, minSide, r)
    }

    // ---------- интерфейс ----------
    Scaffold(
        topBar = {
            AppTopBar(
                title = { Text(str(R.string.edit)) },
                navigationIcon = { BackIcon(onClose) },
                actions = {
                    IconButton(onClick = { reset() }) { Icon(Icons.Default.Restore, str(R.string.reset)) }
                    IconButton(onClick = { done() }) { Icon(Icons.Default.Check, str(R.string.done)) }
                    CropMenu(
                        onFree = { ratio = null; target = null },
                        onOriginal = { bitmap?.let { setRatio(it.width, it.height) } },
                        onRatio = { w, h -> setRatio(w, h) },
                        onCustomRatio = { dlg = 1 },
                        onRes = { w, h -> setResolution(w, h) },
                        onCustomRes = { dlg = 2 }
                    )
                }
            )
        },
        bottomBar = {
            BottomAppBar {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    RotateButton(Icons.Default.RotateLeft, str(R.string.left)) { rotate(-90f) }
                    RotateButton(Icons.Default.RotateRight, str(R.string.right)) { rotate(90f) }
                    RotateButton(Icons.Default.Flip, str(R.string.horizontal)) { flip(true) }
                    RotateButton(Icons.Default.Flip, str(R.string.vertical), iconRotation = 90f) { flip(false) }
                }
            }
        }
    ) { pad ->
        Box(
            Modifier.padding(pad).fillMaxSize().background(Color.Black).clipToBounds().onSizeChanged { box = it }
        ) {
            if (bmp == null) {
                CircularProgressIndicator(Modifier.align(Alignment.Center))
            } else {
                val img = remember(bmp) { bmp.asImageBitmap() }
                Image(
                    img, null, contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().graphicsLayer {
                        scaleX = scale; scaleY = scale
                        translationX = offset.x; translationY = offset.y
                        rotationZ = rot
                    }
                )
                Canvas(
                    Modifier.fillMaxSize().pointerInput(fit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            var handle = frame?.let { pickHandle(it, down.position, slop) } ?: 0
                            var gestureRot = 0f
                            var rotating = false   // вращение включилось (повернули больше порога)
                            do {
                                val ev = awaitPointerEvent()
                                val pressed = ev.changes.count { it.pressed }
                                if (pressed >= 2) {
                                    // два пальца: масштабируется/двигается фон, рамка стоит на месте
                                    handle = 0
                                    val c = ev.calculateCentroid()
                                    if (c.isSpecified) {
                                        gestureRot += ev.calculateRotation()
                                        // небольшие повороты при масштабировании игнорируем — картинка не «пляшет»
                                        if (!rotating && abs(gestureRot) >= ROTATE_START_DEG) rotating = true
                                        if (rotating) {
                                            val sign = if (gestureRot < 0f) -1f else 1f
                                            rot = sign * (abs(gestureRot) - ROTATE_START_DEG).coerceAtLeast(0f)
                                        }
                                        pinch(ev.calculateZoom(), ev.calculatePan(), c)
                                    }
                                    ev.changes.forEach { it.consume() }
                                } else if (pressed == 1) {
                                    val ch = ev.changes.first { it.pressed }
                                    val d = ch.positionChange()
                                    if (d != Offset.Zero) {
                                        val fr = frame
                                        val bd = bounds()
                                        val f0 = fit
                                        if (handle != 0 && fr != null && bd != null) {
                                            // один палец: двигаем рамку; у краёв/углов — меняем её размер
                                            frame = adjust(fr, handle, d, bd)
                                        } else if (handle == 0 && fr != null && f0 != null) {
                                            offset = coverOffset(offset + d, scale, fr, f0)
                                        }
                                        ch.consume()
                                    }
                                }
                            } while (ev.changes.any { it.pressed })
                            if (rotating) snapRotation(gestureRot)
                        }
                    }
                ) { frame?.let { drawCropOverlay(it, handles = true) } }

                // размер результата
                val rg = region(bmp)
                val outW = target?.width ?: rg?.w
                val outH = target?.height ?: rg?.h
                if (outW != null && outH != null) {
                    Text(
                        "$outW × $outH", color = Color.White,
                        modifier = Modifier.align(Alignment.TopCenter).padding(8.dp)
                            .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(6.dp))
                            .padding(horizontal = 10.dp, vertical = 3.dp)
                    )
                }
            }
            if (saving) CircularProgressIndicator(Modifier.align(Alignment.Center))
        }
    }

    when (dlg) {
        1 -> PairInputDialog(str(R.string.aspect_ratio), ":", 16, 9,
            onConfirm = { w, h -> dlg = 0; setRatio(w, h) }, onDismiss = { dlg = 0 })

        2 -> PairInputDialog(str(R.string.resolution), "×", 1280, 720,
            onConfirm = { w, h -> dlg = 0; setResolution(w, h) }, onDismiss = { dlg = 0 })

        3 -> {
            val out = pending
            AlertDialog(
                onDismissRequest = { dlg = 0; pending = null },
                text = { Text(str(R.string.overwrite_the_file)) },
                confirmButton = {
                    Row {
                        TextButton(onClick = { dlg = 0; pending = null }) { Text(str(R.string.cancel)) }
                        TextButton(onClick = { dlg = 0; pending = null; if (out != null) saveCopy(out) }) { Text(str(R.string.no)) }
                        TextButton(onClick = { dlg = 0; pending = null; if (out != null) overwrite(out) }) { Text(str(R.string.yes)) }
                    }
                }
            )
        }
    }
}

@Composable
private fun RotateButton(icon: ImageVector, label: String, iconRotation: Float = 0f, onClick: () -> Unit) {
    Column(
        Modifier.clickable(onClick = onClick).padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(icon, label, Modifier.graphicsLayer { rotationZ = iconRotation })
        Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1)
    }
}

/** Три точки редактора: Обрезать → пропорции / разрешение. */
@Composable
private fun CropMenu(
    onFree: () -> Unit, onOriginal: () -> Unit, onRatio: (Int, Int) -> Unit, onCustomRatio: () -> Unit,
    onRes: (Int, Int) -> Unit, onCustomRes: () -> Unit
) {
    var main by remember { mutableStateOf(false) }
    var ratios by remember { mutableStateOf(false) }
    var res by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { main = true }) { Icon(Icons.Default.MoreVert, str(R.string.more)) }
        DropdownMenu(expanded = main, onDismissRequest = { main = false }) {
            DropdownMenuItem(text = { Text(str(R.string.crop_aspect_ratio)) }, onClick = { main = false; ratios = true })
            DropdownMenuItem(text = { Text(str(R.string.crop_resolution)) }, onClick = { main = false; res = true })
        }
        DropdownMenu(expanded = ratios, onDismissRequest = { ratios = false }) {
            DropdownMenuItem(text = { Text(str(R.string.free)) }, onClick = { ratios = false; onFree() })
            DropdownMenuItem(text = { Text(str(R.string.original)) }, onClick = { ratios = false; onOriginal() })
            RATIOS.forEach { (w, h) ->
                DropdownMenuItem(text = { Text("$w:$h") }, onClick = { ratios = false; onRatio(w, h) })
            }
            DropdownMenuItem(text = { Text(str(R.string.custom)) }, onClick = { ratios = false; onCustomRatio() })
        }
        DropdownMenu(expanded = res, onDismissRequest = { res = false }) {
            RESOLUTIONS.forEach { (title, sizes) ->
                DropdownMenuItem(
                    text = { Text(title, color = MaterialTheme.colorScheme.primary) },
                    onClick = {}, enabled = false
                )
                sizes.forEach { (w, h) ->
                    DropdownMenuItem(text = { Text("$w × $h") }, onClick = { res = false; onRes(w, h) })
                }
            }
            DropdownMenuItem(text = { Text(str(R.string.custom)) }, onClick = { res = false; onCustomRes() })
        }
    }
}

/** Ввод двух чисел: пропорции (16 : 9) или разрешение (1280 × 720). */
@Composable
private fun PairInputDialog(
    title: String, sep: String, a0: Int, b0: Int,
    onConfirm: (Int, Int) -> Unit, onDismiss: () -> Unit
) {
    var a by remember { mutableStateOf(a0.toString()) }
    var b by remember { mutableStateOf(b0.toString()) }
    val av = a.toIntOrNull()
    val bv = b.toIntOrNull()
    val ok = av != null && bv != null && av in 1..20000 && bv in 1..20000
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    a, { a = it.filter(Char::isDigit).take(5) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f)
                )
                Text(sep, Modifier.padding(horizontal = 8.dp))
                OutlinedTextField(
                    b, { b = it.filter(Char::isDigit).take(5) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f)
                )
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(av!!, bv!!) }, enabled = ok) { Text("OK") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(str(R.string.cancel)) } }
    )
}

// ---------------------------------------------------------------- общие помощники (используются и экраном обоев)

internal fun decodeBitmap(ctx: Context, uri: Uri, maxSide: Int = 4096): Bitmap? = runCatching {
    ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, uri)) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val m = maxOf(info.size.width, info.size.height)
        if (m > maxSide) {
            val f = maxSide.toFloat() / m
            decoder.setTargetSize((info.size.width * f).toInt(), (info.size.height * f).toInt())
        }
    }
}.getOrNull()

private fun Bitmap.rotated(deg: Float): Bitmap =
    Bitmap.createBitmap(this, 0, 0, width, height, Matrix().apply { postRotate(deg) }, true)

private fun Bitmap.flipped(horizontal: Boolean): Bitmap =
    Bitmap.createBitmap(
        this, 0, 0, width, height,
        Matrix().apply { if (horizontal) postScale(-1f, 1f) else postScale(1f, -1f) }, true
    )

/** Уменьшение ступенями (вдвое), чтобы при сильном сжатии не было «лесенки». */
internal fun scaleSmooth(src: Bitmap, tw: Int, th: Int): Bitmap {
    var cur = src
    while (cur.width / 2 >= tw && cur.height / 2 >= th) {
        cur = Bitmap.createScaledBitmap(cur, cur.width / 2, cur.height / 2, true)
    }
    return if (cur.width == tw && cur.height == th) cur else Bitmap.createScaledBitmap(cur, tw, th, true)
}

/** Где ContentScale.Fit рисует изображение внутри контейнера. */
internal fun fitRect(bw: Int, bh: Int, cw: Float, ch: Float): Rect {
    val s = min(cw / bw, ch / bh)
    val w = bw * s
    val h = bh * s
    return Rect((cw - w) / 2f, (ch - h) / 2f, (cw + w) / 2f, (ch + h) / 2f)
}

/** Самая большая рамка нужных пропорций внутри [area], по центру. */
internal fun frameFor(r: Float?, area: Rect): Rect {
    if (r == null) return area
    var w = area.width
    var h = w / r
    if (h > area.height) { h = area.height; w = h * r }
    return Rect(area.center.x - w / 2f, area.center.y - h / 2f, area.center.x + w / 2f, area.center.y + h / 2f)
}

private fun safeClamp(v: Float, lo: Float, hi: Float): Float = if (lo > hi) (lo + hi) / 2f else v.coerceIn(lo, hi)

internal fun moveRect(r: Rect, d: Offset, bounds: Rect): Rect {
    val dx = safeClamp(d.x, bounds.left - r.left, bounds.right - r.right)
    val dy = safeClamp(d.y, bounds.top - r.top, bounds.bottom - r.bottom)
    return r.translate(dx, dy)
}

internal fun pickHandle(r: Rect, p: Offset, slop: Float): Int {
    // зоны у краёв — не больше трети рамки: в центре всегда остаётся область для перемещения, даже у маленькой рамки
    val t = min(slop, min(r.width, r.height) / 3f)
    val inX = p.x in (r.left - t)..(r.right + t)
    val inY = p.y in (r.top - t)..(r.bottom + t)
    var m = 0
    if (abs(p.x - r.left) < t && inY) m = m or EDGE_L
    if (abs(p.x - r.right) < t && inY) m = m or EDGE_R
    if (abs(p.y - r.top) < t && inX) m = m or EDGE_T
    if (abs(p.y - r.bottom) < t && inX) m = m or EDGE_B
    if (m == 0 && r.contains(p)) m = MOVE
    return m
}

private fun adjustFree(r: Rect, m: Int, d: Offset, bounds: Rect, minSide: Float): Rect {
    if (m == MOVE) return moveRect(r, d, bounds)
    var l = r.left
    var t = r.top
    var rr = r.right
    var b = r.bottom
    if (m and EDGE_L != 0) l = safeClamp(l + d.x, bounds.left, rr - minSide)
    if (m and EDGE_R != 0) rr = safeClamp(rr + d.x, l + minSide, bounds.right)
    if (m and EDGE_T != 0) t = safeClamp(t + d.y, bounds.top, b - minSide)
    if (m and EDGE_B != 0) b = safeClamp(b + d.y, t + minSide, bounds.bottom)
    return Rect(l, t, rr, b)
}

/** Размер меняется с сохранением пропорций; противоположный угол/край остаётся на месте. */
internal fun adjustLocked(r: Rect, m: Int, d: Offset, bounds: Rect, minSide: Float, ratio: Float): Rect {
    if (m == MOVE) return moveRect(r, d, bounds)
    val hasL = m and EDGE_L != 0
    val hasR = m and EDGE_R != 0
    val hasT = m and EDGE_T != 0
    val hasB = m and EDGE_B != 0
    val horiz = hasL || hasR
    val vert = hasT || hasB
    val dw = if (hasR) d.x else if (hasL) -d.x else 0f
    val dh = if (hasB) d.y else if (hasT) -d.y else 0f
    var w = when {
        horiz && vert -> if (abs(dw) >= abs(dh * ratio)) r.width + dw else (r.height + dh) * ratio
        horiz -> r.width + dw
        else -> (r.height + dh) * ratio
    }
    val ax = if (hasL) r.right else if (hasR) r.left else r.center.x
    val ay = if (hasT) r.bottom else if (hasB) r.top else r.center.y
    val maxW = if (hasL) ax - bounds.left else if (hasR) bounds.right - ax
    else 2f * min(ax - bounds.left, bounds.right - ax)
    val maxH = if (hasT) ay - bounds.top else if (hasB) bounds.bottom - ay
    else 2f * min(ay - bounds.top, bounds.bottom - ay)
    val minW = max(minSide, minSide * ratio)
    w = min(max(w, minW), min(maxW, maxH * ratio))
    val h = w / ratio
    val left = if (hasL) ax - w else if (hasR) ax else ax - w / 2f
    val top = if (hasT) ay - h else if (hasB) ay else ay - h / 2f
    return Rect(left, top, left + w, top + h)
}

/** Затемнение вне рамки, сетка из 9 квадратов, ручки по углам и краям. */
internal fun DrawScope.drawCropOverlay(r: Rect, handles: Boolean) {
    val dim = Color.Black.copy(alpha = 0.55f)
    drawRect(dim, Offset.Zero, Size(size.width, r.top))
    drawRect(dim, Offset(0f, r.bottom), Size(size.width, size.height - r.bottom))
    drawRect(dim, Offset(0f, r.top), Size(r.left, r.height))
    drawRect(dim, Offset(r.right, r.top), Size(size.width - r.right, r.height))
    val line = 1.dp.toPx()
    val grid = Color.White.copy(alpha = 0.8f)
    for (i in 1..2) {
        val x = r.left + r.width * i / 3f
        val y = r.top + r.height * i / 3f
        drawLine(grid, Offset(x, r.top), Offset(x, r.bottom), line)
        drawLine(grid, Offset(r.left, y), Offset(r.right, y), line)
    }
    drawRect(Color.White, r.topLeft, r.size, style = Stroke(2.dp.toPx()))
    if (handles) {
        val hr = 5.dp.toPx()
        listOf(
            r.topLeft, r.topRight, r.bottomLeft, r.bottomRight,
            r.topCenter, r.bottomCenter, r.centerLeft, r.centerRight
        ).forEach { drawCircle(Color.White, hr, it) }
    }
}
