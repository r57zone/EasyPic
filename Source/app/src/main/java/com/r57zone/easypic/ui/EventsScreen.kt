@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.r57zone.easypic.ui

import com.r57zone.easypic.R
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.r57zone.easypic.GalleryViewModel
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EventsScreen(vm: GalleryViewModel, nav: NavHostController) {
    val events by vm.events.collectAsState()
    val grid by vm.grid.collectAsState()
    val refreshing by vm.refreshing.collectAsState()
    var menuOpen by remember { mutableStateOf(false) }

    run {
        Scaffold(topBar = {
            AppCenterTopBar(
                title = { Text(if (menuOpen) str(R.string.gallery) else str(R.string.events)) },
                navigationIcon = { IconButton(onClick = { menuOpen = !menuOpen }) { MenuArrowIcon(menuOpen) } },
                actions = {
                    IconButton(onClick = { nav.navigate("search") }) { Icon(Icons.Default.Search, str(R.string.search)) }
                    OverflowMenu(vm)
                }
            )
        }) { pad ->
            Box(Modifier.padding(pad).fillMaxSize()) {
            PullToRefreshBox(
                isRefreshing = refreshing, onRefresh = { vm.refresh(pull = true) },
                modifier = Modifier.fillMaxSize()
            ) {
                when {
                    events.isEmpty() -> Box(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                        contentAlignment = Alignment.Center
                    ) { Text(str(R.string.no_events)) }

                    grid -> LazyVerticalGrid(
                        GridCells.Fixed(UiPrefs.columns), Modifier.fillMaxSize(), contentPadding = PaddingValues(2.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        items(events, key = { it.day }) { e ->
                            LabelTile(e.cover, dayTitle(e.day), "${e.count}", false,
                                onClick = { nav.navigate("list/e/${e.id}") })
                        }
                    }

                    else -> LazyColumn(Modifier.fillMaxSize()) {
                        items(events, key = { it.day }) { e ->
                            LabelRow(e.cover, dayTitle(e.day), str(R.string.files, e.count), false,
                                onClick = { nav.navigate("list/e/${e.id}") })
                        }
                    }
                }
            }
            DrawerOverlay(menuOpen, { menuOpen = false }, "events", nav)
            }
        }
    }
}
