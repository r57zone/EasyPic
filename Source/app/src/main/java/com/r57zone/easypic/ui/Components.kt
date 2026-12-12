@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.r57zone.easypic.ui

import com.r57zone.easypic.R
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.widget.ProgressBar
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.BitmapDrawable
import android.media.ExifInterface
import android.net.Uri
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.navigation.NavHostController
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.decode.DataSource
import coil.fetch.DrawableResult
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.request.ImageRequest
import coil.request.Options
import com.r57zone.easypic.GalleryViewModel
import com.r57zone.easypic.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.text.DateFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Date
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// ---------------------------------------------------------------- миниатюры

data class ThumbRequest(val item: MediaItem, val px: Int)

/** Не больше 3 одновременных декодирований; уехавшие за экран плитки отменяются, пока ждут очереди. */
private val decodeGate = Semaphore(3)

/**
 * Миниатюра: квадрат [px]×[px] (центр, лишнее обрезано), WebP 85 % в кеше на диске.
 * Размер берётся по реальному размеру плитки, поэтому без апскейла и «мыла».
 */
class ThumbFetcher(private val ctx: Context, private val data: ThumbRequest) : Fetcher {
    override suspend fun fetch(): FetchResult {
        val item = data.item
        val px = data.px
        val dir = File(ctx.cacheDir, "thumbs").apply { mkdirs() }
        val file = File(dir, "${item.id}_${item.dateModified}_$px.webp")
        val useCache = UiPrefs.cacheThumbs
        val bmp = decodeGate.withPermit {
            withContext(Dispatchers.IO) {
                (if (useCache && file.exists()) BitmapFactory.decodeFile(file.path) else null)
                    ?: create(item, px, if (useCache) file else null)
            }
        } ?: throw IllegalStateException("thumbnail failed")
        return DrawableResult(BitmapDrawable(ctx.resources, bmp), isSampled = true, dataSource = DataSource.DISK)
    }

    private fun create(item: MediaItem, px: Int, out: File?): Bitmap? = try {
        val raw: Bitmap = if (item.isVideo) {
            ctx.contentResolver.loadThumbnail(item.uri, android.util.Size(px, px), null)
        } else {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, item.uri)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val k = px.toFloat() / min(info.size.width, info.size.height)
                if (k < 1f) {
                    decoder.setTargetSize(
                        max(1, (info.size.width * k).roundToInt()),
                        max(1, (info.size.height * k).roundToInt())
                    )
                }
            }
        }
        val side = min(raw.width, raw.height)
        val square = Bitmap.createBitmap(raw, (raw.width - side) / 2, (raw.height - side) / 2, side, side)
        val result = if (side > px) Bitmap.createScaledBitmap(square, px, px, true) else square
        out?.let { f -> FileOutputStream(f).use { result.compress(Bitmap.CompressFormat.WEBP_LOSSY, 85, it) } }
        result
    } catch (e: Exception) {
        null
    }

    class Factory(private val ctx: Context) : Fetcher.Factory<ThumbRequest> {
        override fun create(data: ThumbRequest, options: Options, imageLoader: ImageLoader): Fetcher =
            ThumbFetcher(ctx, data)
    }
}

/** Размер плитки в пикселях, кратный 64 (чтобы кеш не плодил десятки размеров). */
@Composable
fun rememberTilePx(columns: Int? = null): Int {
    val cfg = LocalConfiguration.current
    val d = LocalDensity.current.density
    return remember(cfg.screenWidthDp, d, columns) {
        val cols = columns ?: max(1, cfg.screenWidthDp / 110)
        val px = (cfg.screenWidthDp.toFloat() / cols * d).toInt()
        ((px + 63) / 64) * 64
    }
}

@Composable
private fun rowThumbPx(): Int {
    val d = LocalDensity.current.density
    return remember(d) { (((60 * d).toInt() + 63) / 64) * 64 }
}

/** Квадратная миниатюра с обрезкой по центру; у видео — иконка play. */
@Composable
fun Thumb(item: MediaItem, px: Int, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val req = remember(item.id, item.dateModified, px) {
        ImageRequest.Builder(ctx)
            .data(ThumbRequest(item, px))
            .size(px)
            .memoryCacheKey("t${px}_${item.id}_${item.dateModified}")
            .build()
    }
    Box(modifier) {
        AsyncImage(req, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        if (item.isVideo) {
            Icon(
                Icons.Default.PlayCircle, null, tint = Color.White,
                modifier = Modifier.align(Alignment.Center).size(if (px > 200) 40.dp else 26.dp)
            )
        }
    }
}

@Composable
private fun Placeholder(modifier: Modifier) {
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant), Alignment.Center) {
        Icon(Icons.Default.Folder, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SelectionOverlay(modifier: Modifier = Modifier) {
    Box(modifier.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))) {
        Icon(
            Icons.Default.CheckCircle, null, tint = Color.White,
            modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).size(22.dp)
        )
    }
}

// ---------------------------------------------------------------- плитки и строки

/**
 * Плитка папки / события: квадрат, снизу плашка в одну строку.
 * Слева название (длинное — «начало…»), справа другим цветом число; фон плашки можно сделать прозрачным.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LabelTile(
    cover: MediaItem?, title: String, trailing: String?, selected: Boolean,
    onClick: () -> Unit
) {
    val px = rememberTilePx(UiPrefs.columns)
    val shadow = androidx.compose.ui.graphics.Shadow(Color.Black, androidx.compose.ui.geometry.Offset(0f, 1f), 3f)
    Box(Modifier.fillMaxWidth().aspectRatio(1f).clickable(onClick = onClick)) {
        if (cover != null) Thumb(cover, px, Modifier.fillMaxSize()) else Placeholder(Modifier.fillMaxSize())
        Row(
            Modifier.align(Alignment.BottomStart).fillMaxWidth()
                .background(LocalAppColors.current.plate.copy(alpha = UiPrefs.plateAlpha / 100f))
                .padding(horizontal = 8.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f), fontWeight = FontWeight.Medium,
                style = MaterialTheme.typography.bodyMedium.copy(shadow = shadow)
            )
            if (trailing != null) {
                Spacer(Modifier.width(8.dp))
                Text(
                    trailing, color = Color(0xFFBBBBBB), maxLines = 1,
                    style = MaterialTheme.typography.bodySmall.copy(shadow = shadow)
                )
            }
        }
        if (selected) SelectionOverlay(Modifier.fillMaxSize())
    }
}

/** Строка списка: слева квадратик, справа название и более тусклая дата; шрифты чуть крупнее. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LabelRow(
    cover: MediaItem?, title: String, subtitle: String?, selected: Boolean,
    onClick: () -> Unit
) {
    val px = rowThumbPx()
    Column {
        Row(
            Modifier.fillMaxWidth()
                .background(if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.15f) else Color.Transparent)
                .clickable(onClick = onClick)
                .padding(8.dp),   // слева/справа столько же, сколько сверху/снизу
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(60.dp)) {
                if (cover != null) Thumb(cover, px, Modifier.fillMaxSize()) else Placeholder(Modifier.fillMaxSize())
                if (selected) SelectionOverlay(Modifier.fillMaxSize())
            }
            Spacer(Modifier.width(14.dp))
            Column {
                Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 17.sp)
                if (subtitle != null) {
                    Text(
                        subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        Divider(color = LocalAppColors.current.divider)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MediaTile(item: MediaItem, selected: Boolean, onClick: () -> Unit) {
    val px = rememberTilePx(UiPrefs.fileColumns)
    Box(Modifier.fillMaxWidth().aspectRatio(1f).clickable(onClick = onClick)) {
        Thumb(item, px, Modifier.fillMaxSize())
        if (selected) SelectionOverlay(Modifier.fillMaxSize())
    }
}

@Composable
fun MediaRow(item: MediaItem, selected: Boolean, onClick: () -> Unit) =
    LabelRow(item, item.name, formatDate(item.dateModified), selected, onClick)

// ---------------------------------------------------------------- верхние панели и меню

@Composable
fun SelectionBar(
    count: Int, onClose: () -> Unit, onSelectAll: () -> Unit,
    actions: @Composable RowScope.() -> Unit,
    extra: @Composable (close: () -> Unit) -> Unit = {}
) {
    var menu by remember { mutableStateOf(false) }
    AppTopBar(
        title = { Text("$count") },
        navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.Default.Close, str(R.string.cancel)) } },
        actions = {
            actions()
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, str(R.string.more)) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    extra { menu = false }
                    DropdownMenuItem(text = { Text(str(R.string.select_all)) }, onClick = { menu = false; onSelectAll() })
                }
            }
        }
    )
}

enum class SortTarget { None, Folders, Files }

/** Три точки: Вид → сетка/список; Сортировка (папок или файлов): повторный тап по пункту меняет направление. */
@Composable
fun OverflowMenu(
    vm: GalleryViewModel, sort: SortTarget = SortTarget.None,
    extra: @Composable (close: () -> Unit) -> Unit = {}
) {
    var main by remember { mutableStateOf(false) }
    var view by remember { mutableStateOf(false) }
    var sortMenu by remember { mutableStateOf(false) }
    val grid by vm.grid.collectAsState()
    val prefs by vm.sortPrefs.collectAsState()
    Box {
        IconButton(onClick = { main = true }) { Icon(Icons.Default.MoreVert, str(R.string.menu)) }
        DropdownMenu(expanded = main, onDismissRequest = { main = false }) {
            DropdownMenuItem(text = { Text(str(R.string.view)) }, onClick = { main = false; view = true })
            if (sort != SortTarget.None) {
                DropdownMenuItem(text = { Text(str(R.string.sort)) }, onClick = { main = false; sortMenu = true })
            }
            extra { main = false }
        }
        DropdownMenu(expanded = view, onDismissRequest = { view = false }) {
            CheckItem(str(R.string.grid), grid) { vm.edit { setGrid(true) }; view = false }
            CheckItem(str(R.string.list), !grid) { vm.edit { setGrid(false) }; view = false }
        }
        DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
            if (sort == SortTarget.Folders) {
                SortItem(str(R.string.by_folder_name), prefs.folderSort == FolderSort.NAME, prefs.folderAsc) {
                    vm.clickFolderSort(FolderSort.NAME); sortMenu = false
                }
                SortItem(str(R.string.by_folder_date), prefs.folderSort == FolderSort.DATE, prefs.folderAsc) {
                    vm.clickFolderSort(FolderSort.DATE); sortMenu = false
                }
                SortItem(str(R.string.by_folder_path), prefs.folderSort == FolderSort.PATH, prefs.folderAsc) {
                    vm.clickFolderSort(FolderSort.PATH); sortMenu = false
                }
            } else {
                SortItem(str(R.string.by_file_name), prefs.fileSort == FileSort.NAME, prefs.fileAsc) {
                    vm.clickFileSort(FileSort.NAME); sortMenu = false
                }
                SortItem(str(R.string.by_file_date), prefs.fileSort == FileSort.DATE, prefs.fileAsc) {
                    vm.clickFileSort(FileSort.DATE); sortMenu = false
                }
                SortItem(str(R.string.by_date_taken), prefs.fileSort == FileSort.TAKEN, prefs.fileAsc) {
                    vm.clickFileSort(FileSort.TAKEN); sortMenu = false
                }
                SortItem(str(R.string.by_file_size), prefs.fileSort == FileSort.SIZE, prefs.fileAsc) {
                    vm.clickFileSort(FileSort.SIZE); sortMenu = false
                }
            }
        }
    }
}

/** Пункт сортировки: галочка у выбранного и стрелка направления (↑ по возрастанию, ↓ по убыванию). */
@Composable
private fun SortItem(text: String, selected: Boolean, asc: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(text) }, onClick = onClick,
        leadingIcon = { Icon(Icons.Default.Check, null, Modifier.alpha(if (selected) 1f else 0f)) },
        trailingIcon = {
            if (selected) Icon(if (asc) Icons.Default.ArrowUpward else Icons.Default.ArrowDownward, null)
        }
    )
}

@Composable
fun CheckItem(text: String, checked: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(text) }, onClick = onClick,
        leadingIcon = { Icon(Icons.Default.Check, null, Modifier.alpha(if (checked) 1f else 0f)) }
    )
}

@Composable
fun BackIcon(onClick: () -> Unit) =
    IconButton(onClick = onClick) {
        Icon(Icons.Default.ArrowBack, str(R.string.back), Modifier.graphicsLayer { scaleX = if (Lang.rtl) -1f else 1f })
    }

/** Поле поиска в заголовке (для глобального поиска и поиска внутри папки). */
@Composable
fun SearchField(value: String, onChange: (String) -> Unit, focus: FocusRequester) {
    val c = LocalAppColors.current.onTopBar
    androidx.compose.foundation.text.BasicTextField(
        value = value, onValueChange = onChange, singleLine = true,
        textStyle = androidx.compose.ui.text.TextStyle(color = c, fontSize = 18.sp),
        cursorBrush = androidx.compose.ui.graphics.SolidColor(c),
        modifier = Modifier.fillMaxWidth().focusRequester(focus)
    ) { inner ->
        Box(Modifier.padding(vertical = 8.dp), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) Text(str(R.string.search), color = c.copy(alpha = 0.6f), fontSize = 18.sp)
            inner()
        }
    }
}

/**
 * Pull-to-refresh: список немного сдвигается вниз, в освободившемся месте показывается индикатор;
 * при обновлении список остаётся сдвинутым, пока идёт загрузка.
 */
@Composable
fun PullToRefreshBox(
    isRefreshing: Boolean, onRefresh: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    content: @Composable BoxScope.() -> Unit
) {
    val density = LocalDensity.current
    val trigger = with(density) { 64.dp.toPx() }
    val hold = with(density) { 52.dp.toPx() }
    val scope = rememberCoroutineScope()
    var pull by remember { mutableStateOf(0f) }
    val job = remember { arrayOfNulls<kotlinx.coroutines.Job>(1) }
    val refreshing by rememberUpdatedState(isRefreshing)
    val refresh by rememberUpdatedState(onRefresh)
    val enabledNow by rememberUpdatedState(enabled)   // при выделении файлов pull-to-refresh выключен

    fun settle(target: Float) {
        job[0]?.cancel()
        job[0] = scope.launch {
            androidx.compose.animation.core.animate(
                pull, target, animationSpec = androidx.compose.animation.core.tween(250)
            ) { v, _ -> pull = v }
        }
    }
    LaunchedEffect(isRefreshing) {
        if (isRefreshing) { if (pull < hold) settle(hold) } else settle(0f)
    }

    val connection = remember {
        object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
            override fun onPreScroll(
                available: androidx.compose.ui.geometry.Offset,
                source: androidx.compose.ui.input.nestedscroll.NestedScrollSource
            ): androidx.compose.ui.geometry.Offset {
                if (!refreshing && available.y < 0f && pull > 0f) {
                    job[0]?.cancel()
                    val used = maxOf(available.y, -pull)
                    pull += used
                    return androidx.compose.ui.geometry.Offset(0f, used)
                }
                return androidx.compose.ui.geometry.Offset.Zero
            }

            override fun onPostScroll(
                consumed: androidx.compose.ui.geometry.Offset,
                available: androidx.compose.ui.geometry.Offset,
                source: androidx.compose.ui.input.nestedscroll.NestedScrollSource
            ): androidx.compose.ui.geometry.Offset {
                if (enabledNow && !refreshing && source == androidx.compose.ui.input.nestedscroll.NestedScrollSource.Drag && available.y > 0f) {
                    job[0]?.cancel()
                    pull = minOf(pull + available.y * 0.5f, trigger * 1.6f)
                    return androidx.compose.ui.geometry.Offset(0f, available.y)
                }
                return androidx.compose.ui.geometry.Offset.Zero
            }

            override suspend fun onPreFling(available: androidx.compose.ui.unit.Velocity): androidx.compose.ui.unit.Velocity {
                if (!refreshing && pull > 0f) {
                    if (pull >= trigger) { refresh(); settle(hold) } else settle(0f)
                    return available
                }
                return androidx.compose.ui.unit.Velocity.Zero
            }
        }
    }

    // Индикатор — тот же framework-ProgressBar, что и в app2: 48dp-вектор, ужатый до 0.65.
    // Поэтому он крутится ровно и медленно (rotation 720° за 4444 мс, linear), а дуга «дышит» (trim 1333 мс).
    val spinnerSize = 48.dp * 0.65f
    val spinnerPx = with(density) { spinnerSize.toPx() }
    val gapPx = with(density) { (spinnerSize + 6.dp).toPx() }   // 3dp над и под индикатором, как в app2
    val accent = MaterialTheme.colorScheme.primary

    Box(modifier.nestedScroll(connection)) {
        if (pull > 0.5f || isRefreshing) {
            AndroidView(
                factory = { ctx -> ProgressBar(ctx).apply { isIndeterminate = true } },
                update = { it.indeterminateTintList = ColorStateList.valueOf(accent.toArgb()) },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .size(spinnerSize)
                    .offset { androidx.compose.ui.unit.IntOffset(0, (pull / 2f - spinnerPx / 2f).roundToInt()) }
                    .alpha((pull / gapPx).coerceIn(0f, 1f))   // проявляется по мере вытягивания
            )
        }
        Box(Modifier.fillMaxSize().offset { androidx.compose.ui.unit.IntOffset(0, pull.roundToInt()) }) {
            content()
        }
    }
}

// ---------------------------------------------------------------- боковое меню

/**
 * Меню выезжает слева ПОД action bar: квадратная панель без скруглений, пункты-прямоугольники.
 * Кладётся поверх списка внутри content у Scaffold; кнопку меню в шапке экран меняет на «назад».
 */
@Composable
fun DrawerOverlay(open: Boolean, onClose: () -> Unit, current: String, nav: NavHostController) {
    androidx.activity.compose.BackHandler(enabled = open, onBack = onClose)

    fun go(route: String) {
        onClose()
        if (route == current) return
        if (route == "settings" || route == "about") nav.navigate(route)
        else nav.navigate(route) { popUpTo("folders"); launchSingleTop = true }
    }

    Box(Modifier.fillMaxSize()) {
        androidx.compose.animation.AnimatedVisibility(
            visible = open,
            enter = androidx.compose.animation.fadeIn(), exit = androidx.compose.animation.fadeOut()
        ) {
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)).clickable(
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    indication = null, onClick = onClose
                )
            )
        }
        androidx.compose.animation.AnimatedVisibility(
            visible = open, modifier = Modifier.align(Alignment.CenterStart),
            enter = androidx.compose.animation.slideInHorizontally(initialOffsetX = { -it }),
            exit = androidx.compose.animation.slideOutHorizontally(targetOffsetX = { -it })
        ) {
            Surface(
                modifier = Modifier.fillMaxHeight().fillMaxWidth(0.75f),
                shape = androidx.compose.ui.graphics.RectangleShape,
                color = MaterialTheme.colorScheme.surface, shadowElevation = 8.dp
            ) {
                Column {
                    DrawerRow(str(R.string.folders), Icons.Default.Folder, current == "folders") { go("folders") }
                    DrawerRow(str(R.string.events), Icons.Default.Event, current == "events") { go("events") }
                    DrawerRow(str(R.string.settings), Icons.Default.Settings, false) { go("settings") }
                    DrawerRow(str(R.string.about), Icons.Default.Info, false) { go("about") }
                }
            }
        }
    }
}

@Composable
private fun DrawerRow(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null)
        Spacer(Modifier.width(20.dp))
        Text(label, fontSize = 16.sp)
    }
}

// ---------------------------------------------------------------- диалоги

@Composable
fun TextInputDialog(
    title: String, initial: String, confirm: String,
    onConfirm: (String) -> Unit, onDismiss: () -> Unit
) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(text, { text = it }, singleLine = true) },
        confirmButton = { TextButton(onClick = { onConfirm(text) }, enabled = text.isNotBlank()) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(str(R.string.cancel)) } }
    )
}

/** Компактное подтверждение: одна строка текста и две кнопки. */
@Composable
fun ConfirmDialog(
    text: String, confirm: String = str(R.string.delete),
    onConfirm: () -> Unit, onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(str(R.string.cancel)) } }
    )
}

/** Выбор одного варианта (тема, язык, интервал…). Значение отдаётся сразу по тапу. */
@Composable
fun RadioDialog(
    title: String, options: List<Pair<String, String>>, selected: String,
    onSelect: (String) -> Unit, onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                options.forEach { (value, label) ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onSelect(value) }.padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = value == selected, onClick = { onSelect(value) })
                        Text(label)
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(str(R.string.cancel)) } }
    )
}

/** Стандартный выбор папки назначения: список существующих + «Новая папка». */
@Composable
fun FolderPickerDialog(
    vm: GalleryViewModel, title: String, allowNew: Boolean = true, withRoots: Boolean = false, destinations: Boolean = true,
    onPick: (String) -> Unit, onDismiss: () -> Unit
) {
    val folders by (if (destinations) vm.destFolders else vm.pickerFolders).collectAsState()
    val roots = remember(folders) { folders.map { it.path.substringBefore('/') + "/" }.distinct().sorted() }
    var newDialog by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                if (allowNew) {
                    item {
                        Row(
                            Modifier.fillMaxWidth().clickable { newDialog = true }.padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.CreateNewFolder, null)
                            Spacer(Modifier.width(12.dp))
                            Text(str(R.string.new_folder))
                        }
                    }
                }
                if (withRoots) {
                    items(roots, key = { "root_$it" }) { p ->
                        PickRow(p.trimEnd('/'), p) { onPick(p) }
                    }
                }
                items(folders, key = { it.path }) { f -> PickRow(f.name, f.path) { onPick(f.path) } }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(str(R.string.cancel)) } }
    )
    if (newDialog) {
        TextInputDialog(str(R.string.new_folder), "", str(R.string.create), { name ->
            newDialog = false
            vm.createFolder(name)?.let(onPick)
        }, { newDialog = false })
    }
}

@Composable
private fun PickRow(name: String, path: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp)) {
        Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            path, color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis
        )
    }
}

private fun openForExif(ctx: Context, uri: Uri): InputStream? {
    val cr = ctx.contentResolver
    return try {
        cr.openInputStream(MediaStore.setRequireOriginal(uri))   // с GPS, если выдан ACCESS_MEDIA_LOCATION
    } catch (e: Exception) {
        try { cr.openInputStream(uri) } catch (e2: Exception) { null }
    }
}

class ExifInfo(val rows: List<Pair<String, String>>, val camera: String?, val geo: Pair<Double, Double>?)

internal fun openMap(ctx: Context, lat: Double, lon: Double) {
    try {
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse("geo:$lat,$lon?q=$lat,$lon")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    } catch (e: Exception) {
    }
}

internal fun readExif(ctx: Context, item: MediaItem): ExifInfo {
    if (item.isVideo) return ExifInfo(emptyList(), null, null)
    val out = ArrayList<Pair<String, String>>()
    var camera: String? = null
    var geo: Pair<Double, Double>? = null
    try {
        openForExif(ctx, item.uri)?.use { ins ->
            val e = ExifInterface(ins)
            val make = e.getAttribute(ExifInterface.TAG_MAKE)?.trim().orEmpty()
            val model = e.getAttribute(ExifInterface.TAG_MODEL)?.trim().orEmpty()
            val cam = if (model.startsWith(make, ignoreCase = true)) model else "$make $model".trim()
            if (cam.isNotEmpty()) { camera = cam; out.add(str(R.string.camera) to cam) }
            e.getAttribute("LensModel")?.trim()?.takeIf { it.isNotEmpty() }
                ?.let { out.add(str(R.string.lens) to it) }
            val exp = e.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0)
            if (exp > 0) {
                val unit = str(R.string.s)
                out.add(str(R.string.shutter_speed) to if (exp < 1) "1/${(1 / exp).roundToInt()} $unit" else String.format(Lang.locale, "%.1f %s", exp, unit))
            }
            val f = e.getAttributeDouble(ExifInterface.TAG_F_NUMBER, 0.0)
            if (f > 0) out.add(str(R.string.aperture) to String.format(Lang.locale, "f/%.1f", f))
            e.getAttribute("PhotographicSensitivity")?.takeIf { it.isNotBlank() }
                ?.let { out.add("ISO" to it) }
            val fl = e.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, 0.0)
            if (fl > 0) out.add(str(R.string.focal_length) to "${fl.roundToInt()} " + str(R.string.mm))
            val flash = e.getAttributeInt(ExifInterface.TAG_FLASH, -1)
            if (flash >= 0) out.add(str(R.string.flash) to if (flash and 1 == 1) str(R.string.yes) else str(R.string.no))
            val ll = FloatArray(2)
            if (e.getLatLong(ll)) geo = ll[0].toDouble() to ll[1].toDouble()
        }
    } catch (e: Exception) {
    }
    return ExifInfo(out, camera, geo)
}

// ---------------------------------------------------------------- утилиты

fun formatDate(ms: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, Lang.locale).format(Date(ms))

fun dayTitle(day: Long): String =
    LocalDate.ofEpochDay(day).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(Lang.locale))

fun dayTitleShort(day: Long): String =
    LocalDate.ofEpochDay(day).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(Lang.locale))

fun String.shortName(max: Int = 40): String = if (length > max) take(max) + "…" else this

/** Файл_2.jpg, Файл_3.jpg … — первое свободное имя рядом с оригиналом. */
fun uniqueName(all: List<MediaItem>, item: MediaItem, newExt: String? = null): String {
    val dot = item.name.lastIndexOf('.')
    val base = if (dot > 0) item.name.substring(0, dot) else item.name
    val ext = newExt ?: if (dot > 0) item.name.substring(dot) else ""
    val m = Regex("^(.*)_(\\d+)$").find(base)
    val stem = m?.groupValues?.get(1) ?: base
    var n = (m?.groupValues?.get(2)?.toIntOrNull() ?: 1) + 1
    val used = all.filter { it.folderPath == item.folderPath }.map { it.name.lowercase() }.toSet()
    while ("${stem}_$n$ext".lowercase() in used) n++
    return "${stem}_$n$ext"
}

fun Context.share(items: List<MediaItem>) {
    if (items.isEmpty()) return
    val intent = if (items.size == 1) {
        Intent(Intent.ACTION_SEND).apply { type = items[0].mime; putExtra(Intent.EXTRA_STREAM, items[0].uri) }
    } else {
        Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "*/*"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList<Uri>(items.map { it.uri }))
        }
    }
    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    startActivity(Intent.createChooser(intent, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** Видео не открываем внутри приложения — предлагаем выбрать внешний плеер. */
fun Context.openVideoExternally(item: MediaItem) {
    val view = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(item.uri, item.mime.ifEmpty { "video/*" })
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    try {
        startActivity(Intent.createChooser(view, str(R.string.open_with)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: Exception) {
        Toast.makeText(this, str(R.string.no_app_available_to_play), Toast.LENGTH_SHORT).show()
    }
}

/** Файлы папки / события / результатов поиска в порядке сортировки (с учётом поиска внутри папки). */
@Composable
fun rememberItems(vm: GalleryViewModel, kind: String, key: Int): List<MediaItem> {
    val all by vm.all.collectAsState()
    val prefs by vm.sortPrefs.collectAsState()
    val search by vm.searchResults.collectAsState()
    val query by vm.listQuery.collectAsState()
    val rules by vm.rules.collectAsState()
    return remember(all, prefs, search, query, kind, key, rules) {
        when (kind) {
            "s" -> search
            else -> {
                val base = if (kind == "f") all.filter { it.folderPath.hashCode() == key }
                else all.filter { it.day.toInt() == key }.applyRules(rules, false)   // в событиях — только видимое, как и на экране «События»
                val q = query
                when {
                    q == null -> base                       // поиск в папке не включён
                    q.isBlank() -> emptyList()              // включён, но пусто — пустой список
                    else -> base.filter { it.name.contains(q.trim(), ignoreCase = true) }
                }.sortFiles(prefs.fileSort, prefs.fileAsc)
            }
        }
    }
}

// ---------------------------------------------------------------- выделение протяжкой, popup «Удалить», подсказки

fun androidx.compose.foundation.lazy.grid.LazyGridState.keyAt(p: androidx.compose.ui.geometry.Offset): Any? =
    layoutInfo.visibleItemsInfo.firstOrNull {
        p.x >= it.offset.x && p.x < it.offset.x + it.size.width &&
            p.y >= it.offset.y && p.y < it.offset.y + it.size.height
    }?.key

fun androidx.compose.foundation.lazy.LazyListState.keyAt(p: androidx.compose.ui.geometry.Offset): Any? =
    layoutInfo.visibleItemsInfo.firstOrNull { p.y >= it.offset && p.y < it.offset + it.size }?.key

/**
 * Выделение «протяжкой»: долгое нажатие на элементе, и не отпуская палец, ведём вверх/вниз —
 * элементы под пальцем выделяются, у края экрана список прокручивается сам.
 */
@Composable
fun Modifier.dragSelect(
    hit: (androidx.compose.ui.geometry.Offset) -> Any?,
    scrollBy: suspend (Float) -> Unit,
    onStart: (Any) -> Unit,
    onEnter: (Any) -> Unit
): Modifier {
    var dir by remember { mutableStateOf(0) }
    var last by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    val hitS by rememberUpdatedState(hit)
    val scrollS by rememberUpdatedState(scrollBy)
    val startS by rememberUpdatedState(onStart)
    val enterS by rememberUpdatedState(onEnter)
    LaunchedEffect(dir) {
        while (dir != 0) {
            scrollS(dir * 24f)
            hitS(last)?.let(enterS)
            delay(16)
        }
    }
    // Ловим жест в проходе Initial — раньше самих плиток: после долгого нажатия отпускание пальца
    // «съедается» и не превращается в обычный клик (раньше он снимал выделение единственной папки).
    return this.pointerInput(Unit) {
        val edge = 72.dp.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val slop = viewConfiguration.touchSlop
            var cancelled = false
            val finished = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                while (true) {
                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                    val ch = ev.changes.firstOrNull { it.id == down.id }
                    if (ch == null || ch.changedToUpIgnoreConsumed() || (ch.position - down.position).getDistance() > slop) {
                        cancelled = true
                        break
                    }
                }
            }
            if (finished == null && !cancelled) {        // дождались долгого нажатия
                last = down.position
                hitS(last)?.let(startS)                  // выделили элемент под пальцем (даже если палец не двигался)
                while (true) {
                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                    ch.consume()
                    if (!ch.pressed) break
                    last = ch.position
                    hitS(last)?.let(enterS)
                    dir = when {
                        last.y < edge -> -1
                        last.y > size.height - edge -> 1
                        else -> 0
                    }
                }
                dir = 0
            }
        }
    }
}

/**
 * Кнопка меню ↔ стрелка «назад»: при каждом нажатии иконка поворачивается на пол-оборота
 * по часовой стрелке (меню → стрелка, и стрелка → меню — тоже по часовой).
 */
@Composable
fun MenuArrowIcon(open: Boolean) {
    var turns by remember { mutableStateOf(if (open) 1 else 0) }   // сколько пол-оборотов сделано
    var shown by remember { mutableStateOf(open) }
    val rot = remember { androidx.compose.animation.core.Animatable(turns * 180f) }
    LaunchedEffect(open) {
        if (open != shown) {
            shown = open
            turns++
            rot.animateTo(turns * 180f, androidx.compose.animation.core.tween(320))
        }
    }
    val p by androidx.compose.animation.core.animateFloatAsState(
        if (open) 1f else 0f, androidx.compose.animation.core.tween(320), label = "menu"
    )
    Box(Modifier.size(24.dp).graphicsLayer { scaleX = if (Lang.rtl) -1f else 1f }) {
        Box(Modifier.fillMaxSize().graphicsLayer { rotationZ = rot.value }) {
            Icon(Icons.Default.Menu, str(R.string.menu), Modifier.graphicsLayer { alpha = 1f - p })
            Icon(Icons.Default.ArrowBack, str(R.string.back), Modifier.graphicsLayer { alpha = p; rotationZ = 180f })
        }
    }
}

/** Кнопка корзины: по нажатию всплывает «Удалить» — тап по нему и есть подтверждение. */
@Composable
fun DeleteButton(onDelete: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Default.Delete, str(R.string.delete)) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(str(R.string.delete)) },
                leadingIcon = { Icon(Icons.Default.Delete, null) },
                onClick = { open = false; onDelete() }
            )
        }
    }
}

/** Подсказка в верхней части области списка (под прогресс-баром), а не по центру экрана. */
@Composable
fun TopHint(text: String) {
    Box(Modifier.fillMaxSize()) {
        Text(
            text, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 24.dp, start = 16.dp, end = 16.dp)
        )
    }
}

/** Переименование файла: в поле — прежнее имя; расширение сохраняется, если его не указали. */
@Composable
fun RenameFileDialog(item: MediaItem, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    TextInputDialog(str(R.string.rename), item.name, "OK", { input ->
        val clean = sanitizeName(input)
        val ext = item.name.substringAfterLast('.', "")
        onConfirm(if (ext.isNotEmpty() && !clean.contains('.')) "$clean.$ext" else clean)
    }, onDismiss)
}
