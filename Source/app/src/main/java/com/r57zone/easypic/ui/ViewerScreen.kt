@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.r57zone.easypic.ui

import com.r57zone.easypic.R
import android.app.Activity
import android.app.WallpaperManager
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.r57zone.easypic.GalleryViewModel
import com.r57zone.easypic.data.MediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** Вращение двумя пальцами включается, только когда пальцы провернули больше этого угла (градусов). Лёгкие повороты при щипке игнорируются. */
internal const val ROTATE_START_DEG = 35f

/** Предел «оригинала» — не больше этого числа пикселей (Android не рисует слишком большие картинки целиком). */
private const val MAX_ORIGINAL_PX = 24_000_000L

private const val BOTH = WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ViewerScreen(
    vm: GalleryViewModel, kind: String, key: Int, startId: Long,
    onBack: () -> Unit, onEdit: (Long) -> Unit, onWallpaper: (Long, Int, String) -> Unit,
    onProperties: (Long) -> Unit
) {
    val source = rememberItems(vm, kind, key)
    val items = remember(source) { source.filter { !it.isVideo } }   // видео листаем мимо
    if (items.isEmpty()) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val itemsState = rememberUpdatedState(items)
    // id текущего фото переживает уход на другие экраны (редактор, свойства) и возврат — иначе просмотрщик
    // каждый раз стартовал бы с фото, с которого его открыли
    var currentId by rememberSaveable { mutableStateOf(startId) }
    val startPage = remember { items.indexOfFirst { it.id == currentId }.coerceAtLeast(0) }
    val pager = remember { SwipePagerState(startPage) }

    val ctx = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val actions = rememberMediaActions(vm)
    var uiVisible by remember { mutableStateOf(true) }
    var zoomed by remember { mutableStateOf(false) }
    var slideshow by remember { mutableStateOf(false) }
    var renameDlg by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var picker by remember { mutableStateOf(0) }       // 1 = копировать, 2 = переместить

    // шапка (имя файла, разрешение, дата) переключается, как только новое фото заняло больше половины экрана
    val shownIndex by remember { derivedStateOf { pager.nearestPage(itemsState.value.size) } }
    val current = items[shownIndex.coerceIn(0, items.lastIndex)]
    LaunchedEffect(current.id) { currentId = current.id }

    // --- системные бары: одинарный клик скрывает/показывает всё ---
    val window = (view.context as Activity).window
    DisposableEffect(Unit) {
        val c = WindowCompat.getInsetsController(window, view)
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        val prevLight = c.isAppearanceLightNavigationBars
        c.isAppearanceLightNavigationBars = false
        // Рисуем картинку и в области выреза и статус-бара: по умолчанию, когда системные бары скрыты,
        // система «обрезает» окно вокруг выреза камеры и там остаётся чёрная полоса, куда увеличенное фото не попадает
        val prevCutout = window.attributes.layoutInDisplayCutoutMode
        window.attributes = window.attributes.also {
            it.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        onDispose {
            c.show(WindowInsetsCompat.Type.systemBars())
            c.isAppearanceLightNavigationBars = prevLight
            window.attributes = window.attributes.also { it.layoutInDisplayCutoutMode = prevCutout }
        }
    }
    LaunchedEffect(uiVisible) {
        val c = WindowCompat.getInsetsController(window, view)
        if (uiVisible) c.show(WindowInsetsCompat.Type.systemBars()) else c.hide(WindowInsetsCompat.Type.systemBars())
    }
    LaunchedEffect(pager.currentPage) { zoomed = false }
    LaunchedEffect(items.size) { if (pager.currentPage > items.lastIndex) pager.currentPage = items.lastIndex }

    // --- слайдшоу: интервал и случайный порядок берутся из настроек ---
    LaunchedEffect(slideshow) {
        if (slideshow) {
            uiVisible = false
            while (true) {
                delay(vm.slideSeconds.value * 1000L)
                val n = itemsState.value.size
                val cur = pager.currentPage
                val next = if (vm.slideRandom.value && n > 1) {
                    var r: Int
                    do { r = Random.nextInt(n) } while (r == cur)
                    r
                } else (cur + 1) % n
                pager.animateTo(next, n)
            }
        }
    }
    DisposableEffect(slideshow) {
        view.keepScreenOn = slideshow
        onDispose { view.keepScreenOn = false }
    }

    val onTap: () -> Unit = {
        if (slideshow) { slideshow = false; uiVisible = true } else uiVisible = !uiVisible
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        SwipePager(pager, items.size, swipeEnabled = !zoomed, modifier = Modifier.fillMaxSize()) { page ->
            ViewerPage(
                items[page.coerceIn(0, items.lastIndex)], page == pager.currentPage, onTap, { zoomed = it },
                edgeOffset = { pager.offset },
                onEdgeDrag = { pager.edgeDrag(it, items.size) },
                onEdgeRelease = { scope.launch { pager.edgeRelease(items.size) } }
            )
        }

        AnimatedVisibility(
            uiVisible, Modifier.align(Alignment.TopCenter), enter = fadeIn(), exit = fadeOut()
        ) {
            TopAppBar(
                // бары не заезжают под вырез камеры в ландшафте
                windowInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
                    .only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top),
                // в заголовке — имя файла; длинное сокращается: начало и точки
                title = { Text(current.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 18.sp) },
                navigationIcon = { BackIcon(onBack) },
                actions = {
                    IconButton(onClick = { onEdit(current.id) }) { Icon(Icons.Default.Edit, str(R.string.edit)) }
                    IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Default.Delete, str(R.string.delete)) }
                    IconButton(onClick = { ctx.share(listOf(current)) }) { Icon(Icons.Default.Share, str(R.string.share)) }
                    MediaMenu(
                        onSlideshow = { slideshow = true },
                        onSetAs = { flag, mode -> onWallpaper(current.id, flag, mode) },
                        onRename = { renameDlg = true },
                        onMove = { picker = 2 }, onCopy = { picker = 1 }, onProps = { onProperties(current.id) }
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Black.copy(alpha = 0.55f),
                    titleContentColor = Color.White,
                    navigationIconContentColor = Color.White, actionIconContentColor = Color.White
                )
            )
        }

        AnimatedVisibility(
            uiVisible, Modifier.align(Alignment.BottomCenter), enter = fadeIn(), exit = fadeOut()
        ) {
            Row(
                Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.55f))
                    .windowInsetsPadding(
                        WindowInsets.systemBars.union(WindowInsets.displayCutout)
                            .only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { onProperties(current.id) }) {
                    Icon(Icons.Outlined.Info, str(R.string.info), tint = Color.White)
                }
                Spacer(Modifier.width(4.dp))
                Column {
                    Text("${current.width} × ${current.height}", color = Color.White)
                    Text(formatDate(current.dateTaken), color = Color(0xFFBBBBBB), fontSize = 12.sp)
                }
            }
        }
    }

    if (picker != 0) {
        FolderPickerDialog(vm, if (picker == 1) str(R.string.copy_to) else str(R.string.move_to),
            onPick = { dest ->
                val p = picker
                picker = 0
                if (p == 1) actions.copy(listOf(current), dest) else actions.move(listOf(current), dest)
            }, onDismiss = { picker = 0 })
    }

    if (confirmDelete) {
        ConfirmDialog(
            text = str(R.string.confirm_delete_file, current.name.shortName()),
            onConfirm = { confirmDelete = false; actions.delete(listOf(current)) },
            onDismiss = { confirmDelete = false })
    }

    if (renameDlg) {
        RenameFileDialog(
            current,
            onConfirm = { name -> renameDlg = false; actions.rename(current, name) },
            onDismiss = { renameDlg = false })
    }
}

/** Страница: масштабирование щипком, двойной тап, перемещение при увеличении; GIF анимируются. */
@Composable
private fun ViewerPage(
    item: MediaItem, active: Boolean, onTap: () -> Unit, onZoomChange: (Boolean) -> Unit,
    edgeOffset: () -> Float, onEdgeDrag: (Float) -> Unit, onEdgeRelease: () -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var scale by remember { mutableStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var box by remember { mutableStateOf(IntSize.Zero) }
    val flingJob = remember { arrayOfNulls<Job>(1) }
    var rotDeg by remember { mutableStateOf(0f) }   // поворот только для просмотра (не сохраняется, на странице живёт, пока она на экране)
    val isGif = item.mime == "image/gif"
    val original = UiPrefs.originalQuality && !isGif
    val request = remember(item.id, item.dateModified, original) {
        val b = ImageRequest.Builder(ctx).data(item.uri)
        val px = item.width.toLong() * item.height
        when {
            // оригинал: без уменьшения; слишком большие снимки ужимаем до безопасного размера (точно, а не «в степень двойки»)
            original && px in 1..MAX_ORIGINAL_PX -> b.size(coil.size.Size.ORIGINAL)
            original && px > MAX_ORIGINAL_PX -> {
                val f = sqrt(MAX_ORIGINAL_PX.toDouble() / px)
                b.size((item.width * f).toInt(), (item.height * f).toInt()).precision(coil.size.Precision.EXACT)
            }
            else -> b.size(2560, 2560)
        }
        b.memoryCacheKey("v_${item.id}_${item.dateModified}_${if (original) "o" else "n"}")
            .allowHardware(!isGif)
            .build()
    }
    // Под анимированным GIF лежит его статичный первый кадр: пока GIF декодируется и стартует, чёрного экрана
    // и мерцания нет — это как двойная буферизация (кадр заменяется на тот же кадр, но уже анимированный).
    val preview = remember(item.id, item.dateModified) {
        if (isGif) {
            ImageRequest.Builder(ctx).data(item.uri).size(768, 768)
                .decoderFactory(coil.decode.BitmapFactoryDecoder.Factory())
                .memoryCacheKey("p_${item.id}_${item.dateModified}")
                .build()
        } else null
    }

    /**
     * Размер картинки на экране при масштабе 1 с учётом поворота (w, h — рамка вокруг повёрнутой картинки)
     * и коэффициент k, с которым она вписывается в экран. null — размеры неизвестны.
     */
    fun framed(): FloatArray? {
        if (item.width <= 0 || item.height <= 0 || box.width <= 0 || box.height <= 0) return null
        val bw = box.width.toFloat()
        val bh = box.height.toFloat()
        val f = min(bw / item.width, bh / item.height)
        val iw = item.width * f
        val ih = item.height * f
        val a = Math.toRadians(rotDeg.toDouble())
        val c = abs(cos(a)).toFloat()
        val sn = abs(sin(a)).toFloat()
        val w = iw * c + ih * sn
        val h = iw * sn + ih * c
        return floatArrayOf(w, h, min(bw / w, bh / h))
    }

    fun clamp(o: Offset, s: Float): Offset {
        // края картинки «цепляются» за края экрана: внутрь экрана её сдвинуть нельзя;
        // если картинка по какой-то оси меньше экрана — по этой оси она остаётся по центру
        val fr = framed()
        val mx: Float
        val my: Float
        if (fr != null) {
            mx = max(0f, (fr[0] * fr[2] * s - box.width) / 2f)
            my = max(0f, (fr[1] * fr[2] * s - box.height) / 2f)
        } else {
            mx = box.width * (s - 1f) / 2f
            my = box.height * (s - 1f) / 2f
        }
        return Offset(o.x.coerceIn(-mx, mx), o.y.coerceIn(-my, my))
    }

    /** Инерция после того, как палец отпустили при перемещении увеличенной картинки; останавливается у края. */
    fun fling(vx: Float, vy: Float) {
        flingJob[0]?.cancel()
        flingJob[0] = scope.launch {
            launch {
                androidx.compose.animation.core.AnimationState(offset.x, vx)
                    .animateDecay(androidx.compose.animation.core.exponentialDecay<Float>()) {
                        val c = clamp(Offset(value, offset.y), scale)
                        offset = Offset(c.x, offset.y)
                        if (c.x != value) cancelAnimation()
                    }
            }
            launch {
                androidx.compose.animation.core.AnimationState(offset.y, vy)
                    .animateDecay(androidx.compose.animation.core.exponentialDecay<Float>()) {
                        val c = clamp(Offset(offset.x, value), scale)
                        offset = Offset(offset.x, c.y)
                        if (c.y != value) cancelAnimation()
                    }
            }
        }
    }

    /**
     * Отпустили два пальца после осознанного поворота: фиксируем поворот, кратный 90°, в сторону вращения
     * (повернули больше порога — минимум на 90°; вернули пальцы назад под порог — остаёмся как были).
     */
    fun snapRotation(base: Float, accum: Float) {
        val steps = if (abs(accum) < ROTATE_START_DEG) 0 else {
            val n = max(1, (abs(accum) / 90f).roundToInt())
            if (accum < 0f) -n else n
        }
        scope.launch {
            androidx.compose.animation.core.animate(
                rotDeg, base + steps * 90f, animationSpec = androidx.compose.animation.core.tween(220)
            ) { value, _ -> rotDeg = value }
            offset = clamp(offset, scale)   // после поворота границы другие
        }
    }

    Box(
        Modifier.fillMaxSize().onSizeChanged { box = it }
            .pointerInput(item.id) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = {
                        if (scale > 1f) { scale = 1f; offset = Offset.Zero; onZoomChange(false) }
                        else { scale = 2.5f; offset = Offset.Zero; onZoomChange(true) }
                    }
                )
            }
            .pointerInput(item.id) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    flingJob[0]?.cancel()                          // новое касание останавливает инерцию
                    val tracker = VelocityTracker()
                    tracker.addPosition(down.uptimeMillis, down.position)
                    val baseRot = rotDeg
                    var gestureRot = 0f
                    var rotating = false   // вращение включилось (повернули больше порога)
                    var multi = false      // были два пальца (щипок/вращение) — инерции не будет
                    do {
                        val ev = awaitPointerEvent()
                        val pressedCount = ev.changes.count { it.pressed }
                        if (ev.changes.size > 1 || scale > 1f) {
                            if (pressedCount >= 2) {
                                multi = true
                                gestureRot += ev.calculateRotation()
                                // небольшие повороты при масштабировании щипком игнорируем — картинка не «пляшет»;
                                // вращение включается, только когда провернули заметно (> ROTATE_START_DEG)
                                if (!rotating && abs(gestureRot) >= ROTATE_START_DEG) rotating = true
                                if (rotating) {
                                    // вращение стартует плавно от нуля, без скачка на величину порога
                                    val sign = if (gestureRot < 0f) -1f else 1f
                                    rotDeg = baseRot + sign * (abs(gestureRot) - ROTATE_START_DEG).coerceAtLeast(0f)
                                }
                                val zoom = ev.calculateZoom()
                                val pan = ev.calculatePan()
                                val centroid = ev.calculateCentroid()
                                val newScale = (scale * zoom).coerceIn(1f, 6f)
                                if (centroid.isSpecified) {
                                    val cc = centroid - Offset(box.width / 2f, box.height / 2f)
                                    val ds = newScale / scale
                                    offset = if (newScale == 1f) Offset.Zero
                                    else clamp(cc - (cc - offset) * ds + pan, newScale)
                                }
                                scale = newScale
                                onZoomChange(newScale > 1f)
                            } else if (pressedCount == 1 && scale > 1f) {
                                // один палец, картинка увеличена: двигаем её; дошли до края — тянем соседнее фото
                                ev.changes.firstOrNull { it.pressed }?.let { tracker.addPosition(it.uptimeMillis, it.position) }
                                val pan = ev.calculatePan()
                                var dx = pan.x
                                val pagerOff = edgeOffset()
                                if (pagerOff != 0f) {
                                    // соседнее фото уже выдвинуто: палец ведёт страницу, пока она не вернётся в ноль
                                    val next = pagerOff + dx
                                    if (pagerOff * next <= 0f) { onEdgeDrag(-pagerOff); dx = next }
                                    else { onEdgeDrag(dx); dx = 0f }
                                }
                                val target = offset + Offset(dx, pan.y)
                                val clamped = clamp(target, scale)
                                offset = clamped
                                val over = target.x - clamped.x          // сколько осталось «за краем» по горизонтали
                                if (over != 0f) onEdgeDrag(over)
                            }
                            ev.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (ev.changes.any { it.pressed })
                    if (rotating) snapRotation(baseRot, gestureRot)
                    when {
                        edgeOffset() != 0f -> onEdgeRelease()                    // отпустили при перетягивании — листаем или возвращаем
                        !multi && scale > 1f -> {                                 // обычное перемещение — инерция
                            val v = tracker.calculateVelocity()
                            fling(v.x, v.y)
                        }
                    }
                }
            }
    ) {
        val layer = Modifier.fillMaxSize().graphicsLayer {
            // при повороте на 90° изображение масштабируется так, чтобы целиком помещаться в экран
            val k = framed()?.get(2) ?: 1f
            scaleX = scale * k; scaleY = scale * k
            translationX = offset.x; translationY = offset.y
            rotationZ = rotDeg
        }
        if (preview != null) {
            AsyncImage(model = preview, contentDescription = null, contentScale = ContentScale.Fit, modifier = layer)
        }
        // GIF анимируется только на текущей странице и стартует с первого кадра; соседние показывают статичный кадр
        if (!isGif || active) {
            AsyncImage(model = request, contentDescription = null, contentScale = ContentScale.Fit, modifier = layer)
        }
    }
}

/** Три точки: слайдшоу, установить как… (всплывающие меню), переименовать, переместить, копировать, свойства. */
@Composable
fun MediaMenu(
    onSlideshow: () -> Unit, onSetAs: (Int, String) -> Unit, onRename: () -> Unit,
    onMove: () -> Unit, onCopy: () -> Unit, onProps: () -> Unit
) {
    var open by remember { mutableStateOf(false) }
    var setAs by remember { mutableStateOf(false) }
    var typeFlag by remember { mutableStateOf(0) }   // экран выбран → спрашиваем, какие обои
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Default.MoreVert, str(R.string.more)) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text(str(R.string.slideshow)) }, onClick = { open = false; onSlideshow() })
            DropdownMenuItem(text = { Text(str(R.string.set_as)) }, onClick = { open = false; setAs = true })
            DropdownMenuItem(text = { Text(str(R.string.rename)) }, onClick = { open = false; onRename() })
            DropdownMenuItem(text = { Text(str(R.string.move_to)) }, onClick = { open = false; onMove() })
            DropdownMenuItem(text = { Text(str(R.string.copy_to)) }, onClick = { open = false; onCopy() })
            DropdownMenuItem(text = { Text(str(R.string.properties)) }, onClick = { open = false; onProps() })
        }
        DropdownMenu(expanded = setAs, onDismissRequest = { setAs = false }) {
            DropdownMenuItem(text = { Text(str(R.string.home_screen)) },
                onClick = { setAs = false; typeFlag = WallpaperManager.FLAG_SYSTEM })
            DropdownMenuItem(text = { Text(str(R.string.lock_screen)) },
                onClick = { setAs = false; typeFlag = WallpaperManager.FLAG_LOCK })
            DropdownMenuItem(text = { Text(str(R.string.both)) },
                onClick = { setAs = false; typeFlag = BOTH })
        }
        DropdownMenu(expanded = typeFlag != 0, onDismissRequest = { typeFlag = 0 }) {
            DropdownMenuItem(text = { Text(str(R.string.static_wallpaper)) },
                onClick = { val f = typeFlag; typeFlag = 0; onSetAs(f, "static") })
            DropdownMenuItem(text = { Text(str(R.string.scrolling_wallpaper)) },
                onClick = { val f = typeFlag; typeFlag = 0; onSetAs(f, "scroll") })
        }
    }
}
