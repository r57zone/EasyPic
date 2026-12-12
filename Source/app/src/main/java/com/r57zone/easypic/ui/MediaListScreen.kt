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
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.r57zone.easypic.GalleryViewModel
import com.r57zone.easypic.data.MediaItem
import com.r57zone.easypic.data.folderName

/** Содержимое папки (kind = "f") или события (kind = "e"), с поиском по имени внутри. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaListScreen(
    vm: GalleryViewModel, kind: String, key: Int,
    onBack: () -> Unit, onOpenPhoto: (MediaItem) -> Unit, onEdit: (Long) -> Unit
) {
    val ctx = LocalContext.current
    val items = rememberItems(vm, kind, key)
    val grid by vm.grid.collectAsState()
    val refreshing by vm.refreshing.collectAsState()
    val query by vm.listQuery.collectAsState()
    val actions = rememberMediaActions(vm)
    var selected by remember { mutableStateOf(setOf<Long>()) }
    var dlg by remember { mutableStateOf(0) }   // 1 = копировать, 2 = переместить
    var renameItem by remember { mutableStateOf<MediaItem?>(null) }
    val gridState = rememberLazyGridState()
    val listState = rememberLazyListState()
    var searchMode by rememberSaveable { mutableStateOf(false) }
    val focus = remember { FocusRequester() }

    // название берём из всех файлов папки, а не из отфильтрованных
    val all by vm.all.collectAsState()
    val title = if (kind == "f") all.firstOrNull { it.folderPath.hashCode() == key }?.let { folderName(it.folderPath) } ?: str(R.string.folder)
    else dayTitleShort(key.toLong())
    val chosen = items.filter { it.id in selected }

    fun closeSearch() { vm.listQuery.value = null; searchMode = false }
    fun leave() { vm.listQuery.value = null; onBack() }

    BackHandler(enabled = selected.isNotEmpty()) { selected = emptySet() }
    BackHandler(enabled = selected.isEmpty() && searchMode) { closeSearch() }
    LaunchedEffect(searchMode) { if (searchMode) focus.requestFocus() }

    fun toggle(id: Long) { selected = if (id in selected) selected - id else selected + id }
    fun open(item: MediaItem) {
        when {
            selected.isNotEmpty() -> toggle(item.id)
            item.isVideo -> ctx.openVideoExternally(item)   // видео — во внешнем плеере
            else -> onOpenPhoto(item)
        }
    }

    Scaffold(topBar = {
        when {
            selected.isNotEmpty() -> SelectionBar(
                count = selected.size, onClose = { selected = emptySet() },
                onSelectAll = { selected = items.map { it.id }.toSet() },
                actions = {
                    IconButton(onClick = { ctx.share(chosen) }) { Icon(Icons.Default.Share, str(R.string.share)) }
                    IconButton(onClick = { dlg = 1 }) { Icon(Icons.Default.ContentCopy, str(R.string.copy)) }
                    IconButton(onClick = { dlg = 2 }) { Icon(Icons.Default.DriveFileMove, str(R.string.move)) }
                    IconButton(onClick = { dlg = 3 }) { Icon(Icons.Default.Delete, str(R.string.delete)) }
                },
                extra = { close ->
                    // один выделенный файл (не видео) — можно открыть в редакторе
                    chosen.firstOrNull()?.takeIf { selected.size == 1 && !it.isVideo }?.let { target ->
                        DropdownMenuItem(
                            text = { Text(str(R.string.edit)) },
                            onClick = { close(); selected = emptySet(); onEdit(target.id) })
                    }
                    if (selected.size == 1) {
                        DropdownMenuItem(
                            text = { Text(str(R.string.rename)) },
                            onClick = { close(); renameItem = chosen.firstOrNull() })
                    }
                }
            )

            searchMode -> AppTopBar(
                title = { SearchField(query ?: "", { vm.listQuery.value = it }, focus) },
                navigationIcon = { BackIcon(::closeSearch) },
                actions = { OverflowMenu(vm) }
            )

            else -> AppCenterTopBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { BackIcon(::leave) },
                actions = {
                    IconButton(onClick = { vm.listQuery.value = ""; searchMode = true }) { Icon(Icons.Default.Search, str(R.string.search)) }
                    OverflowMenu(vm, SortTarget.Files)
                }
            )
        }
    }) { pad ->
        PullToRefreshBox(
            isRefreshing = refreshing, onRefresh = { vm.refresh(pull = true) },
            modifier = Modifier.padding(pad).fillMaxSize(), enabled = selected.isEmpty()
        ) {
            when {
                items.isEmpty() && searchMode ->
                    TopHint(if (query.isNullOrBlank()) str(R.string.enter_a_search_query) else str(R.string.nothing_found))

                items.isEmpty() -> Box(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                    contentAlignment = Alignment.Center
                ) { Text(str(R.string.folder_is_empty)) }

                grid -> LazyVerticalGrid(
                    GridCells.Fixed(UiPrefs.fileColumns),
                    Modifier.fillMaxSize().dragSelect(
                        hit = { gridState.keyAt(it) }, scrollBy = { gridState.scrollBy(it) },
                        onStart = { k -> (k as? Long)?.let { selected = selected + it } },
                        onEnter = { k -> (k as? Long)?.let { if (it !in selected) selected = selected + it } }
                    ),
                    state = gridState, contentPadding = PaddingValues(2.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    items(items, key = { it.id }) { m ->
                        MediaTile(m, m.id in selected, onClick = { open(m) })
                    }
                }

                else -> LazyColumn(
                    Modifier.fillMaxSize().dragSelect(
                        hit = { listState.keyAt(it) }, scrollBy = { listState.scrollBy(it) },
                        onStart = { k -> (k as? Long)?.let { selected = selected + it } },
                        onEnter = { k -> (k as? Long)?.let { if (it !in selected) selected = selected + it } }
                    ),
                    state = listState
                ) {
                    items(items, key = { it.id }) { m ->
                        MediaRow(m, m.id in selected, onClick = { open(m) })
                    }
                }
            }
        }
    }

    when (dlg) {
        1, 2 -> FolderPickerDialog(vm, if (dlg == 1) str(R.string.copy_to) else str(R.string.move_to),
            onPick = { dest ->
                val d = dlg
                dlg = 0
                if (d == 1) actions.copy(chosen, dest) { selected = emptySet() }
                else actions.move(chosen, dest) { selected = emptySet() }
            }, onDismiss = { dlg = 0 })

        3 -> ConfirmDialog(
            text = if (chosen.size == 1) str(R.string.confirm_delete_file, chosen[0].name.shortName())
            else str(R.string.confirm_delete_files, chosen.size),
            onConfirm = { dlg = 0; actions.delete(chosen) { selected = emptySet() } },
            onDismiss = { dlg = 0 })
    }

    renameItem?.let { target ->
        RenameFileDialog(
            target,
            onConfirm = { name -> renameItem = null; actions.rename(target, name) { selected = emptySet() } },
            onDismiss = { renameItem = null })
    }
}
