@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.r57zone.easypic.ui

import com.r57zone.easypic.R
import android.app.Activity
import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewModelScope
import com.r57zone.easypic.GalleryViewModel
import com.r57zone.easypic.data.MediaItem
import kotlinx.coroutines.launch

/**
 * Операции над файлами. Удаление/перемещение/перезапись чужих медиафайлов на Android 11+
 * требуют системного подтверждения (createDeleteRequest / createWriteRequest).
 */
class MediaActions(
    private val ctx: Context,
    private val vm: GalleryViewModel,
    private val launch: (IntentSender, () -> Unit) -> Unit
) {
    private val cr = ctx.contentResolver

    private fun toast(done: Int, total: Int) {
        var msg = if (done == total) str(R.string.done) else str(R.string.done_of, done, total)
        val err = vm.repo.lastError
        if (done < total && err != null) msg += "\n" + err.take(120)   // причина, если что-то не получилось
        vm.repo.lastError = null
        Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
    }

    fun withWriteAccess(uris: List<Uri>, block: () -> Unit) {
        if (uris.isEmpty()) return
        launch(MediaStore.createWriteRequest(cr, uris).intentSender, block)
    }

    fun delete(items: List<MediaItem>, onDone: () -> Unit = {}) {
        if (items.isEmpty()) return
        launch(MediaStore.createDeleteRequest(cr, items.map { it.uri }).intentSender) {
            vm.refresh(); onDone()
        }
    }

    fun move(items: List<MediaItem>, dest: String, onDone: () -> Unit = {}) {
        val todo = items.filter { it.folderPath != dest }
        if (todo.isEmpty()) { onDone(); return }
        withWriteAccess(todo.map { it.uri }) {
            vm.viewModelScope.launch {
                toast(vm.repo.move(todo, dest), todo.size)
                vm.refresh(); onDone()
            }
        }
    }

    fun rename(item: MediaItem, newName: String, onDone: () -> Unit = {}) {
        withWriteAccess(listOf(item.uri)) {
            vm.viewModelScope.launch {
                val ok = vm.repo.rename(item, newName)
                Toast.makeText(ctx, if (ok) str(R.string.done) else str(R.string.failed), Toast.LENGTH_SHORT).show()
                vm.refresh(); onDone()
            }
        }
    }

    /** Перенос, где у каждого файла своя папка назначения. */
    fun moveMapped(items: List<MediaItem>, destFor: (MediaItem) -> String, onDone: () -> Unit = {}) {
        val todo = items.filter { destFor(it) != it.folderPath }
        if (todo.isEmpty()) { onDone(); return }
        withWriteAccess(todo.map { it.uri }) {
            vm.viewModelScope.launch {
                toast(vm.repo.moveMapped(todo, destFor), todo.size)
                vm.refresh(); onDone()
            }
        }
    }

    fun copy(items: List<MediaItem>, dest: String, onDone: () -> Unit = {}) {
        if (items.isEmpty()) return
        vm.viewModelScope.launch {
            toast(vm.repo.copy(items, dest), items.size)
            vm.refresh(); onDone()
        }
    }
}

@Composable
fun rememberMediaActions(vm: GalleryViewModel): MediaActions {
    val ctx = LocalContext.current
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        val cb = pending
        pending = null
        if (r.resultCode == Activity.RESULT_OK) cb?.invoke()
    }
    return remember(vm) {
        MediaActions(ctx, vm) { sender, onOk ->
            pending = onOk
            launcher.launch(IntentSenderRequest.Builder(sender).build())
        }
    }
}
