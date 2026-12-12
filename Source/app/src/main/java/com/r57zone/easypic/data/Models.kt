package com.r57zone.easypic.data

import android.net.Uri
import android.os.Environment
import androidx.compose.runtime.Immutable
import java.time.Instant
import java.time.ZoneId

enum class FolderSort { NAME, DATE, PATH }
enum class FileSort { NAME, DATE, TAKEN, SIZE }

/** asc = по возрастанию (А→Я, старые → новые, маленькие → большие). Для папок и для файлов внутри папки — свои. */
@Immutable
data class SortPrefs(
    val folderSort: FolderSort = FolderSort.DATE, val folderAsc: Boolean = false,
    val fileSort: FileSort = FileSort.DATE, val fileAsc: Boolean = false
)

@Immutable
data class MediaItem(
    val id: Long,
    val uri: Uri,
    val name: String,
    val folderPath: String,   // RELATIVE_PATH, например "Pictures/Camera/"
    val mime: String,
    val size: Long,
    val width: Int,
    val height: Int,
    val dateTaken: Long,      // мс
    val dateModified: Long,   // мс
    val isVideo: Boolean
) {
    val fullPath: String
        get() = Environment.getExternalStorageDirectory().path + "/" + folderPath + name
    val ext: String get() = name.substringAfterLast('.', "").lowercase()
    /** День съёмки (epochDay) — для экрана «События». */
    val day: Long = Instant.ofEpochMilli(dateTaken).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay()
}

@Immutable
data class Folder(
    val path: String,
    val name: String,
    val cover: MediaItem?,
    val count: Int,
    val modified: Long
) {
    val id: Int get() = path.hashCode()
}

@Immutable
data class DayEvent(val day: Long, val cover: MediaItem, val count: Int) {
    val id: Int get() = day.toInt()
}

/** hidden/include/created — всё по относительным путям папок. */
@Immutable
data class Rules(
    val hidden: Set<String> = emptySet(),
    val include: Set<String> = emptySet(),
    val created: Set<String> = emptySet()
)
