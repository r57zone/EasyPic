@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.r57zone.easypic.ui

import com.r57zone.easypic.R
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.r57zone.easypic.GalleryViewModel
import com.r57zone.easypic.data.MediaItem

/**
 * Глобальный поиск. Режим берётся с главного экрана:
 * «Видимые» → ищем по видимым; «Скрытые» → по видимым и скрытым.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(vm: GalleryViewModel, onBack: () -> Unit, onOpenPhoto: (MediaItem) -> Unit) {
    val ctx = LocalContext.current
    val query by vm.searchQuery.collectAsState()
    val results by vm.searchResults.collectAsState()
    val searching by vm.searching.collectAsState()
    val grid by vm.grid.collectAsState()
    val showHidden by vm.showHidden.collectAsState()
    val focus = remember { FocusRequester() }

    LaunchedEffect(Unit) { focus.requestFocus() }

    fun close() { vm.setQuery(""); onBack() }
    BackHandler { close() }

    fun open(item: MediaItem) { if (item.isVideo) ctx.openVideoExternally(item) else onOpenPhoto(item) }

    Scaffold(topBar = {
        AppTopBar(
            title = { SearchField(query, vm::setQuery, focus) },
            navigationIcon = { BackIcon(::close) },
            actions = {
                OverflowMenu(vm) { close ->
                    DropdownMenuItem(
                        text = { Text(if (showHidden) str(R.string.visible) else str(R.string.hidden)) },
                        onClick = { vm.showHidden.value = !showHidden; close() })
                }
            }
        )
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            // прогресс-бар под action bar: идёт поиск → затем вывод
            Box(Modifier.fillMaxWidth().height(4.dp)) {
                if (searching) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            when {
                query.isBlank() -> TopHint(str(R.string.enter_a_search_query))
                !searching && results.isEmpty() -> TopHint(str(R.string.nothing_found))

                grid -> LazyVerticalGrid(
                    GridCells.Fixed(UiPrefs.fileColumns), Modifier.fillMaxSize(), contentPadding = PaddingValues(2.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    items(results, key = { it.id }) { m ->
                        MediaTile(m, false, onClick = { open(m) })
                    }
                }

                else -> LazyColumn(Modifier.fillMaxSize()) {
                    items(results, key = { it.id }) { m ->
                        MediaRow(m, false, onClick = { open(m) })
                    }
                }
            }
        }
    }
}
