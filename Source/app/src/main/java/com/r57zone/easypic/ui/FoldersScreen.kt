@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.r57zone.easypic.ui

import com.r57zone.easypic.R
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import android.widget.Toast
import androidx.navigation.NavHostController
import com.r57zone.easypic.GalleryViewModel
import com.r57zone.easypic.data.MediaItem
import com.r57zone.easypic.data.parentPath
import com.r57zone.easypic.data.sanitizeName
import kotlinx.coroutines.launch

private enum class Dlg { None, Rename, Copy, Move, Create, AddHidden, Delete }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FoldersScreen(vm: GalleryViewModel, nav: NavHostController) {
    val folders by vm.folders.collectAsState()
    val grid by vm.grid.collectAsState()
    val refreshing by vm.refreshing.collectAsState()
    val showHidden by vm.showHidden.collectAsState()
    val all by vm.all.collectAsState()
    val actions = rememberMediaActions(vm)
    var menuOpen by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var dlg by remember { mutableStateOf(Dlg.None) }
    val gridState = rememberLazyGridState()
    val listState = rememberLazyListState()

    BackHandler(enabled = selected.isNotEmpty()) { selected = emptySet() }

    fun toggle(path: String) { selected = if (path in selected) selected - path else selected + path }
    fun open(path: String, id: Int) { if (selected.isNotEmpty()) toggle(path) else nav.navigate("list/f/$id") }
    fun selectedItems() = all.filter { it.folderPath in selected }

    val rules by vm.rules.collectAsState()
    val ctx = LocalContext.current
    // все известные пути папок: с файлами и созданные вручную
    val allPaths = remember(all, rules) { all.map { it.folderPath }.toSet() + rules.created }

    /** Выбранные папки без тех, что лежат внутри других выбранных. */
    fun roots() = selected.filter { s -> selected.none { o -> o != s && s.startsWith(o) } }
    fun hasNested() = roots().any { r -> allPaths.any { it != r && it.startsWith(r) } }
    fun warnLeft(failed: List<String>) {
        Toast.makeText(ctx, str(R.string.empty_dir_left, failed.joinToString { it.trimEnd('/') }), Toast.LENGTH_LONG).show()
    }

    /** Удалить выбранные папки вместе со всеми вложенными и всем содержимым. */
    fun deleteAll() {
        val roots = roots()
        val paths = allPaths.filter { q -> roots.any { q.startsWith(it) } }
        val items = all.filter { it.folderPath in paths }
        val finish: () -> Unit = { vm.edit { forget(paths) }; vm.cleanDirs(paths, ::warnLeft); selected = emptySet() }
        if (items.isEmpty()) finish() else actions.delete(items) { finish() }
    }

    /** Удалить только выбранные папки; вложенные переезжают на уровень выше (A/B/ → родитель/B/). */
    fun deleteKeepNested() {
        val roots = roots()
        val own = all.filter { it.folderPath in roots }
        val nested = all.filter { f -> roots.any { r -> f.folderPath != r && f.folderPath.startsWith(r) } }
        fun moved(path: String): String {
            val r = roots.first { path.startsWith(it) }
            return parentPath(r) + path.removePrefix(r)
        }
        val renames = allPaths.filter { q -> roots.any { r -> q != r && q.startsWith(r) } }.associateWith { moved(it) }
        val finish: () -> Unit = {
            vm.applyPathMap(renames, roots)
            vm.cleanDirs(roots + renames.keys, ::warnLeft)
            selected = emptySet()
        }
        val deleteOwn: () -> Unit = { if (own.isEmpty()) finish() else actions.delete(own) { finish() } }
        if (nested.isEmpty()) deleteOwn() else actions.moveMapped(nested, { moved(it.folderPath) }) { deleteOwn() }
    }

    run {
        Scaffold(topBar = {
            if (selected.isEmpty()) {
                AppCenterTopBar(
                    title = { Text(if (menuOpen) str(R.string.gallery) else if (showHidden) str(R.string.hidden_folders) else str(R.string.folders)) },
                    navigationIcon = { IconButton(onClick = { menuOpen = !menuOpen }) { MenuArrowIcon(menuOpen) } },
                    actions = {
                        IconButton(onClick = { nav.navigate("search") }) { Icon(Icons.Default.Search, str(R.string.search)) }
                        OverflowMenu(vm, SortTarget.Folders) { close ->
                            DropdownMenuItem(
                                text = { Text(if (showHidden) str(R.string.visible) else str(R.string.hidden)) },
                                onClick = { vm.showHidden.value = !showHidden; close() })
                            DropdownMenuItem(
                                text = { Text(str(R.string.create_folder)) },
                                onClick = { close(); dlg = if (showHidden) Dlg.AddHidden else Dlg.Create })
                        }
                    }
                )
            } else {
                SelectionBar(
                    count = selected.size, onClose = { selected = emptySet() },
                    onSelectAll = { selected = folders.map { it.path }.toSet() },
                    actions = {
                        IconButton(onClick = { dlg = Dlg.Copy }) { Icon(Icons.Default.ContentCopy, str(R.string.copy)) }
                        IconButton(onClick = { dlg = Dlg.Move }) { Icon(Icons.Default.DriveFileMove, str(R.string.move)) }
                        IconButton(onClick = { dlg = Dlg.Delete }) { Icon(Icons.Default.Delete, str(R.string.delete)) }
                    },
                    extra = { close ->
                        if (selected.size == 1) {
                            DropdownMenuItem(text = { Text(str(R.string.rename)) }, onClick = { close(); dlg = Dlg.Rename })
                        }
                        DropdownMenuItem(
                            text = { Text(if (showHidden) str(R.string.unhide) else str(R.string.hide)) },
                            onClick = {
                                close()
                                val sel = selected
                                if (showHidden) vm.edit { unhide(sel) } else vm.edit { hide(sel) }
                                selected = emptySet()
                            })
                    }
                )
            }
        }) { pad ->
            Box(Modifier.padding(pad).fillMaxSize()) {
            PullToRefreshBox(
                isRefreshing = refreshing, onRefresh = { vm.refresh(pull = true) },
                modifier = Modifier.fillMaxSize(), enabled = selected.isEmpty()
            ) {
                when {
                    folders.isEmpty() -> Box(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                        contentAlignment = Alignment.Center
                    ) { Text(if (showHidden) str(R.string.no_hidden_folders) else str(R.string.no_folders)) }

                    grid -> LazyVerticalGrid(
                        GridCells.Fixed(UiPrefs.columns),
                        Modifier.fillMaxSize().dragSelect(
                            hit = { gridState.keyAt(it) }, scrollBy = { gridState.scrollBy(it) },
                            onStart = { k -> (k as? String)?.let { selected = selected + it } },
                            onEnter = { k -> (k as? String)?.let { if (it !in selected) selected = selected + it } }
                        ),
                        state = gridState, contentPadding = PaddingValues(2.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        items(folders, key = { it.path }) { f ->
                            LabelTile(f.cover, f.name, "${f.count}", f.path in selected,
                                onClick = { open(f.path, f.id) })
                        }
                    }

                    else -> LazyColumn(
                        Modifier.fillMaxSize().dragSelect(
                            hit = { listState.keyAt(it) }, scrollBy = { listState.scrollBy(it) },
                            onStart = { k -> (k as? String)?.let { selected = selected + it } },
                            onEnter = { k -> (k as? String)?.let { if (it !in selected) selected = selected + it } }
                        ),
                        state = listState
                    ) {
                        items(folders, key = { it.path }) { f ->
                            LabelRow(f.cover, f.name,
                                // нижняя строка: количество файлов и дата
                                buildString {
                                    append(str(R.string.files, f.count))
                                    if (f.modified > 0) append(" • ").append(formatDate(f.modified))
                                }, f.path in selected,
                                onClick = { open(f.path, f.id) })
                        }
                    }
                }
            }
            DrawerOverlay(menuOpen, { menuOpen = false }, "folders", nav)
            }
        }
    }

    when (dlg) {
        Dlg.Create -> TextInputDialog(str(R.string.new_folder), "", str(R.string.create),
            { vm.createFolder(it); dlg = Dlg.None }, { dlg = Dlg.None })

        Dlg.AddHidden -> FolderPickerDialog(vm, str(R.string.hide_a_folder), allowNew = false, destinations = false,
            onPick = { p -> vm.edit { hide(listOf(p)) }; dlg = Dlg.None }, onDismiss = { dlg = Dlg.None })

        Dlg.Rename -> {
            val old = selected.firstOrNull() ?: ""
            TextInputDialog(str(R.string.rename), old.trimEnd('/').substringAfterLast('/'), "OK", { name ->
                dlg = Dlg.None
                val clean = sanitizeName(name)
                val newPath = parentPath(old) + clean + "/"
                if (clean.isNotEmpty() && newPath != old) {
                    // переименование = перенос файлов папки И всех вложенных папок на новый путь, затем уборка старых
                    val affected = allPaths.filter { it.startsWith(old) }
                    val items = all.filter { it.folderPath.startsWith(old) }
                    val renames = affected.associateWith { newPath + it.removePrefix(old) }
                    val finish: () -> Unit = { vm.applyPathMap(renames); vm.cleanDirs(affected, ::warnLeft); selected = emptySet() }
                    if (items.isEmpty()) finish()
                    else actions.moveMapped(items, { newPath + it.folderPath.removePrefix(old) }) { finish() }
                }
            }, { dlg = Dlg.None })
        }

        Dlg.Copy -> FolderPickerDialog(vm, str(R.string.copy_to),
            onPick = { dest -> dlg = Dlg.None; actions.copy(selectedItems(), dest) { selected = emptySet() } },
            onDismiss = { dlg = Dlg.None })

        Dlg.Move -> FolderPickerDialog(vm, str(R.string.move_to),
            onPick = { dest -> dlg = Dlg.None; actions.move(selectedItems(), dest) { selected = emptySet() } },
            onDismiss = { dlg = Dlg.None })


        Dlg.Delete -> {
            val names = folders.filter { it.path in selected }.map { it.name }
            if (hasNested()) {
                // есть вложенные папки: спрашиваем, удалять ли их тоже
                AlertDialog(
                    onDismissRequest = { dlg = Dlg.None },
                    text = { Text(str(R.string.delete_nested_question)) },
                    confirmButton = {
                        Column(horizontalAlignment = Alignment.End) {
                            TextButton(onClick = { dlg = Dlg.None; deleteAll() }) { Text(str(R.string.delete_all)) }
                            TextButton(onClick = { dlg = Dlg.None; deleteKeepNested() }) { Text(str(R.string.keep_nested)) }
                            TextButton(onClick = { dlg = Dlg.None }) { Text(str(R.string.cancel)) }
                        }
                    }
                )
            } else {
                ConfirmDialog(
                    text = if (names.size == 1)
                        str(R.string.confirm_delete_folder, names[0].shortName())
                    else str(R.string.confirm_delete_folders, names.size),
                    onConfirm = { dlg = Dlg.None; deleteAll() }, onDismiss = { dlg = Dlg.None })
            }
        }

        Dlg.None -> {}
    }
}
