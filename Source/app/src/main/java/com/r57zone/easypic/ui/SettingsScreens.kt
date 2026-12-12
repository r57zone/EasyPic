@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.r57zone.easypic.ui

import com.r57zone.easypic.R
import android.content.Intent
import android.text.format.Formatter
import android.widget.Toast
import coil.imageLoader
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.Settings
import androidx.annotation.RequiresApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.r57zone.easypic.GalleryViewModel

@Composable
private fun SettingsRow(icon: ImageVector, title: String, sub: String?, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (sub != null) {
                Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Строка настройки с переключателем. */
@Composable
private fun SettingsSwitchRow(icon: ImageVector, title: String, sub: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (sub != null) {
                Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
fun SettingsScreen(
    vm: GalleryViewModel, onBack: () -> Unit, onFolders: () -> Unit, onSlideshow: () -> Unit, onPreviews: () -> Unit, onCache: () -> Unit, onViewing: () -> Unit
) {
    var dialog by remember { mutableStateOf(0) }   // 1 = тема, 2 = язык
    val theme = UiPrefs.theme ?: "auto"
    val lang = UiPrefs.lang

    val themes = listOf("auto" to str(R.string.auto), "dark" to str(R.string.dark), "light" to str(R.string.light))
    val langs = listOf("auto" to str(R.string.auto)) + LANGUAGES.map { it.code to it.nativeName }

    Scaffold(topBar = {
        AppCenterTopBar(title = { Text(str(R.string.settings)) }, navigationIcon = { BackIcon(onBack) })
    }) { pad ->
        Column(Modifier.padding(pad).verticalScroll(rememberScrollState())) {
            // порядок по значимости: что показывать → превью → как открываются фото → слайдшоу → оформление → технический кеш
            SettingsRow(Icons.Default.Folder, str(R.string.folders), str(R.string.included_and_hidden_folders), onFolders)
            SettingsRow(Icons.Default.GridView, str(R.string.previews), str(R.string.per_row_caption_background), onPreviews)
            SettingsRow(Icons.Default.Visibility, str(R.string.viewing), str(R.string.viewing_hint), onViewing)
            SettingsRow(Icons.Default.Slideshow, str(R.string.slideshow), str(R.string.interval_random_order), onSlideshow)
            SettingsRow(Icons.Default.Palette, str(R.string.theme), themes.first { it.first == theme }.second) { dialog = 1 }
            SettingsRow(Icons.Default.Language, str(R.string.language), langs.first { it.first == lang }.second) { dialog = 2 }
            SettingsRow(Icons.Default.Storage, str(R.string.cache), str(R.string.previews_clear_cache), onCache)
        }
    }

    when (dialog) {
        1 -> RadioDialog(str(R.string.theme), themes, theme,
            onSelect = { vm.setTheme(it); dialog = 0 }, onDismiss = { dialog = 0 })
        2 -> RadioDialog(str(R.string.language), langs, lang,
            onSelect = { vm.setLanguage(it); dialog = 0 }, onDismiss = { dialog = 0 })
    }
}

/** Превью: сколько в ряду на главном экране и в папке, и прозрачность фона подписей. */
@Composable
fun PreviewSettingsScreen(vm: GalleryViewModel, onBack: () -> Unit) {
    var dialog by remember { mutableStateOf(0) }   // 1 = главный экран, 2 = в папке, 3 = фон подписей
    val cols = UiPrefs.columns
    val fileCols = UiPrefs.fileColumns
    val alpha = UiPrefs.plateAlpha
    val colOptions = listOf(2, 3, 4).map { it.toString() to str(R.string.per_row, it) }
    val fileOptions = listOf(2, 3, 4, 5, 6).map { it.toString() to str(R.string.per_row, it) }
    val alphas = listOf("100" to str(R.string.opaque), "70" to "70%", "50" to "50%", "30" to "30%")

    Scaffold(topBar = {
        AppCenterTopBar(title = { Text(str(R.string.previews)) }, navigationIcon = { BackIcon(onBack) })
    }) { pad ->
        Column(Modifier.padding(pad)) {
            SettingsRow(Icons.Default.GridView, str(R.string.previews_per_row_main_screen), str(R.string.per_row, cols)) { dialog = 1 }
            SettingsRow(Icons.Default.GridView, str(R.string.previews_per_row_in_folder), str(R.string.per_row, fileCols)) { dialog = 2 }
            SettingsRow(
                Icons.Default.Opacity, str(R.string.caption_background),
                if (alpha == 100) str(R.string.opaque) else "$alpha%"
            ) { dialog = 3 }
        }
    }

    when (dialog) {
        1 -> RadioDialog(str(R.string.previews_per_row_main_screen), colOptions, cols.toString(),
            onSelect = { vm.setColumns(it.toInt()); dialog = 0 }, onDismiss = { dialog = 0 })
        2 -> RadioDialog(str(R.string.previews_per_row_in_folder), fileOptions, fileCols.toString(),
            onSelect = { vm.setFileColumns(it.toInt()); dialog = 0 }, onDismiss = { dialog = 0 })
        3 -> RadioDialog(str(R.string.caption_background), alphas, alpha.toString(),
            onSelect = { vm.setPlateAlpha(it.toInt()); dialog = 0 }, onDismiss = { dialog = 0 })
    }
}

/** Кеш: включить/выключить кеширование превью на диске, посмотреть размер и очистить. */
@Composable
fun CacheSettingsScreen(vm: GalleryViewModel, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tick by remember { mutableStateOf(0) }
    val size by produceState(0L, tick) {
        value = withContext(Dispatchers.IO) {
            (File(ctx.cacheDir, "thumbs").listFiles() ?: emptyArray()).sumOf { it.length() }
        }
    }

    Scaffold(topBar = {
        AppCenterTopBar(title = { Text(str(R.string.cache)) }, navigationIcon = { BackIcon(onBack) })
    }) { pad ->
        Column(Modifier.padding(pad)) {
            Row(
                Modifier.fillMaxWidth().clickable { vm.setCacheThumbs(!UiPrefs.cacheThumbs) }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.Speed, null)
                Spacer(Modifier.width(16.dp))
                Text(str(R.string.cache_previews_for_speed), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                Switch(checked = UiPrefs.cacheThumbs, onCheckedChange = { vm.setCacheThumbs(it) })
            }
            SettingsRow(Icons.Default.DeleteSweep, str(R.string.clear_cache), str(R.string.cache_size, Formatter.formatFileSize(ctx, size))) {
                scope.launch {
                    withContext(Dispatchers.IO) { File(ctx.cacheDir, "thumbs").listFiles()?.forEach { it.delete() } }
                    ctx.imageLoader.memoryCache?.clear()
                    tick++
                    Toast.makeText(ctx, str(R.string.done), Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}

/** Включить папки: если список не пуст — показываются только они (и вложенные). Скрытые: можно вернуть. */
@Composable
fun FoldersSettingsScreen(vm: GalleryViewModel, onBack: () -> Unit) {
    val rules by vm.rules.collectAsState()
    var picker by remember { mutableStateOf(-1) }   // 0 = включить, 1 = скрыть

    Scaffold(topBar = {
        AppCenterTopBar(title = { Text(str(R.string.folders)) }, navigationIcon = { BackIcon(onBack) })
    }) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize()) {
            pathSection(
                str(R.string.include_folders), str(R.string.only_these_folders_are_shown),
                rules.include, { picker = 0 }, { p -> vm.edit { removeInclude(p) } })
            pathSection(
                str(R.string.hidden_folders), str(R.string.tap_to_restore_a_folder),
                rules.hidden, { picker = 1 }, { p -> vm.edit { unhide(listOf(p)) } })
        }
    }

    if (picker >= 0) {
        FolderPickerDialog(vm, str(R.string.choose_a_folder), allowNew = false, withRoots = picker == 0, destinations = false,
            onPick = { path ->
                if (picker == 0) vm.edit { addInclude(path) } else vm.edit { hide(listOf(path)) }
                picker = -1
            }, onDismiss = { picker = -1 })
    }
}

private fun LazyListScope.pathSection(
    title: String, hint: String, paths: Set<String>, onAdd: () -> Unit, onRemove: (String) -> Unit
) {
    item(key = "h_$title") {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    items(paths.sorted(), key = { "$title|$it" }) { p ->
        Row(Modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(p, Modifier.weight(1f))
            IconButton(onClick = { onRemove(p) }) { Icon(Icons.Default.Close, str(R.string.remove)) }
        }
    }
    item(key = "a_$title") {
        TextButton(onClick = onAdd, modifier = Modifier.padding(horizontal = 8.dp)) {
            Icon(Icons.Default.Add, null)
            Spacer(Modifier.width(8.dp))
            Text(str(R.string.add))
        }
    }
}

/** Слайдшоу: интервал и случайный порядок. */
@Composable
fun SlideshowSettingsScreen(vm: GalleryViewModel, onBack: () -> Unit) {
    val seconds by vm.slideSeconds.collectAsState()
    val random by vm.slideRandom.collectAsState()
    var dialog by remember { mutableStateOf(false) }
    val options = listOf(1, 2, 3, 5, 7, 10, 15, 30).map { it.toString() to str(R.string.sec, it) }

    Scaffold(topBar = {
        AppCenterTopBar(title = { Text(str(R.string.slideshow)) }, navigationIcon = { BackIcon(onBack) })
    }) { pad ->
        Column(Modifier.padding(pad)) {
            SettingsRow(Icons.Default.Timer, str(R.string.slideshow_interval), str(R.string.sec, seconds)) { dialog = true }
            Row(
                Modifier.fillMaxWidth().clickable { vm.edit { setSlideRandom(!random) } }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.Shuffle, null)
                Spacer(Modifier.width(16.dp))
                Text(str(R.string.random_order), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                Switch(checked = random, onCheckedChange = { vm.edit { setSlideRandom(it) } })
            }
        }
    }

    if (dialog) {
        RadioDialog(str(R.string.slideshow_interval), options, seconds.toString(),
            onSelect = { vm.edit { setSlideSeconds(it.toInt()) }; dialog = false }, onDismiss = { dialog = false })
    }
}

@Composable
fun AboutScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val uri = LocalUriHandler.current
    val icon = remember {
        ctx.packageManager.getApplicationIcon(ctx.packageName).toBitmap(256, 256).asImageBitmap()
    }
    val ru = Lang.code == "ru"
    val links = buildList {
        add("Github" to "https://github.com/r57zone/easypic")
        add("Telegram" to if (ru) "https://t.me/r57zone" else "https://t.me/r57zone_en")
        if (ru) add("VK" to "https://vk.ru/r57zone")
        if (!ru) add("X" to "https://x.com/r57zone")   // для русского языка X не показываем
        add(str(R.string.support_the_project) to "https://dalink.to/r57zone")
        add(str(R.string.more_projects) to "https://github.com/r57zone")
    }

    Scaffold(topBar = {
        AppCenterTopBar(title = { Text(str(R.string.about)) }, navigationIcon = { BackIcon(onBack) })
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState())) {
            // без отдельной «плашки»: фон общий
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Image(icon, null, Modifier.size(80.dp).clip(RoundedCornerShape(18.dp)))
                Spacer(Modifier.height(14.dp))
                Text("EasyPic", style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
                Spacer(Modifier.height(8.dp))
                Text(str(R.string.version) + " 1.0", textAlign = TextAlign.Center)
                Text(
                    str(R.string.about_date), textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Divider(color = LocalAppColors.current.divider)
            links.forEach { (name, url) ->
                Column(
                    Modifier.fillMaxWidth().clickable { uri.openUri(url) }.padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    Text(name, style = MaterialTheme.typography.bodyLarge)
                    Text(
                        url, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary,
                        textDecoration = TextDecoration.Underline
                    )
                }
                Divider(color = LocalAppColors.current.divider)
            }
        }
    }
}

/** Просмотр: параметры открытия фото в просмотрщике. */
@Composable
fun ViewingSettingsScreen(vm: GalleryViewModel, onBack: () -> Unit) {
    Scaffold(topBar = {
        AppCenterTopBar(title = { Text(str(R.string.viewing)) }, navigationIcon = { BackIcon(onBack) })
    }) { pad ->
        Column(Modifier.padding(pad)) {
            SettingsSwitchRow(
                Icons.Default.HighQuality, str(R.string.original_quality), str(R.string.original_quality_hint),
                UiPrefs.originalQuality
            ) { vm.setOriginalQuality(it) }
        }
    }
}
