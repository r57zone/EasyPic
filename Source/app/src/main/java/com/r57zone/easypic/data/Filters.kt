package com.r57zone.easypic.data

/** Папки со звуком: картинки/видео в них — обложки подкастов, альбомов и т.п., а не фото. */
private val AUDIO_ROOTS = setOf("Podcasts", "Music", "Alarms", "Notifications", "Ringtones", "Audiobooks", "Recordings")

/**
 * Список «включённых» не пуст — показываем только его папки (кроме явно указанных, ничего не добавляется).
 * Пустой список = все папки, кроме аудио-папок (подкасты, музыка, рингтоны…).
 */
fun Rules.allows(path: String): Boolean =
    if (include.isEmpty()) path.substringBefore('/') !in AUDIO_ROOTS else include.any { path.startsWith(it) }

/** hidden: false — только видимые, true — только скрытые, null — и те и другие. */
fun List<MediaItem>.applyRules(r: Rules, hidden: Boolean?): List<MediaItem> =
    filter { r.allows(it.folderPath) && (hidden == null || (it.folderPath in r.hidden) == hidden) }

fun folderName(path: String): String = path.trimEnd('/').substringAfterLast('/').ifEmpty { "/" }

fun sanitizeName(s: String): String = s.trim().replace(Regex("[\\\\/:*?\"<>|]"), "_")

fun List<MediaItem>.sortFiles(mode: FileSort, asc: Boolean): List<MediaItem> {
    val sorted = when (mode) {
        FileSort.NAME -> sortedBy { it.name.lowercase() }
        FileSort.DATE -> sortedBy { it.dateModified }
        FileSort.TAKEN -> sortedBy { it.dateTaken }
        FileSort.SIZE -> sortedBy { it.size }
    }
    return if (asc) sorted else sorted.reversed()
}

/** hidden = null → и скрытые, и видимые (для диалога выбора папки). */
fun buildFolders(items: List<MediaItem>, r: Rules, hidden: Boolean?, sort: SortPrefs): List<Folder> {
    // обложка папки — первый файл при сортировке внутри папки: сменили сортировку — обложки пересчитываются
    val real = items.groupBy { it.folderPath }.map { (p, l) ->
        Folder(p, folderName(p), l.sortFiles(sort.fileSort, sort.fileAsc).firstOrNull(), l.size, l.maxOf { it.dateModified })
    }
    val known = real.map { it.path }.toSet()
    val empty = r.created.filter { it !in known }.map { Folder(it, folderName(it), null, 0, 0L) }
    val list = (real + empty).filter {
        r.allows(it.path) && (hidden == null || (it.path in r.hidden) == hidden)
    }
    val sorted = when (sort.folderSort) {
        FolderSort.NAME -> list.sortedBy { it.name.lowercase() }
        FolderSort.DATE -> list.sortedBy { it.modified }
        FolderSort.PATH -> list.sortedBy { it.path.lowercase() }
    }
    return if (sort.folderAsc) sorted else sorted.reversed()
}

fun buildEvents(items: List<MediaItem>): List<DayEvent> =
    items.groupBy { it.day }
        .map { (d, l) -> DayEvent(d, l.maxByOrNull { it.dateTaken }!!, l.size) }
        .sortedByDescending { it.day }

/** Куда Android разрешает копировать/переносить медиафайлы (стандартные папки). */
fun isWritableRoot(path: String): Boolean =
    path.substringBefore('/') in setOf("DCIM", "Pictures", "Movies", "Download", "Documents")

/** Родительская папка: "Pictures/A/" → "Pictures/", "A/" → "". */
fun parentPath(path: String): String {
    val t = path.trimEnd('/')
    val i = t.lastIndexOf('/')
    return if (i < 0) "" else t.substring(0, i + 1)
}
