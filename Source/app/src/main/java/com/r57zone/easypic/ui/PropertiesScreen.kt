@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.r57zone.easypic.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.r57zone.easypic.GalleryViewModel
import com.r57zone.easypic.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Свойства файла: путь, тип, размер, разрешение, дата и EXIF; если есть GPS — кнопка «Показать на карте». */
@Composable
fun PropertiesScreen(vm: GalleryViewModel, id: Long, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val item = remember(id) { vm.all.value.firstOrNull { it.id == id } }
    if (item == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val exif by produceState(ExifInfo(emptyList(), null, null), item.id) {
        value = withContext(Dispatchers.IO) { readExif(ctx, item) }
    }

    Scaffold(topBar = {
        AppCenterTopBar(title = { Text(str(R.string.properties)) }, navigationIcon = { BackIcon(onBack) })
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState())) {
            Prop(str(R.string.path), item.fullPath)
            Prop(str(R.string.file_type), item.ext)
            Prop(str(R.string.size), android.text.format.Formatter.formatFileSize(ctx, item.size))
            Prop(str(R.string.resolution), "${item.width} × ${item.height}")
            Prop(str(R.string.date_taken), formatDate(item.dateTaken))
            exif.rows.forEach { (k, v) -> Prop(k, v) }
            exif.geo?.let { (lat, lon) ->
                Prop(str(R.string.coordinates), String.format(java.util.Locale.US, "%.5f, %.5f", lat, lon))
                Button(
                    onClick = { openMap(ctx, lat, lon) },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    Icon(Icons.Default.Place, null)
                    Spacer(Modifier.width(8.dp))
                    Text(str(R.string.show_on_map))
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

/** Строка свойства: сверху подпись, под ней значение (можно выделить и скопировать). */
@Composable
private fun Prop(label: String, value: String) {
    Column(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SelectionContainer { Text(value, style = MaterialTheme.typography.bodyLarge) }
        }
        Divider(color = LocalAppColors.current.divider)
    }
}
