package com.r57zone.easypic.data

import android.app.WallpaperManager
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Environment
import java.io.File
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MediaRepository(private val ctx: Context) {
    private val cr: ContentResolver get() = ctx.contentResolver

    suspend fun loadAll(): List<MediaItem> = withContext(Dispatchers.IO) {
        val out = ArrayList<MediaItem>()
        val proj = arrayOf(
            MediaStore.MediaColumns._ID,                // 0
            MediaStore.MediaColumns.DISPLAY_NAME,       // 1
            MediaStore.MediaColumns.RELATIVE_PATH,      // 2
            MediaStore.MediaColumns.MIME_TYPE,          // 3
            MediaStore.MediaColumns.SIZE,               // 4
            MediaStore.MediaColumns.WIDTH,              // 5
            MediaStore.MediaColumns.HEIGHT,             // 6
            MediaStore.MediaColumns.DATE_TAKEN,         // 7
            MediaStore.MediaColumns.DATE_MODIFIED,      // 8
            MediaStore.Files.FileColumns.MEDIA_TYPE,    // 9
            MediaStore.MediaColumns.ORIENTATION         // 10
        )
        val sel = "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (?, ?)"
        val args = arrayOf(
            MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
            MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString()
        )
        cr.query(
            MediaStore.Files.getContentUri("external"), proj, sel, args,
            "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
        )?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val video = c.getInt(9) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
                val base = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                val modified = c.getLong(8) * 1000
                val taken = c.getLong(7).takeIf { it > 0 } ?: modified
                // MediaStore хранит размеры «как в файле»; у фото с EXIF-поворотом 90/270° меняем местами
                val rot = c.getInt(10)
                val swap = !video && (rot == 90 || rot == 270)
                val w = c.getInt(5)
                val h = c.getInt(6)
                out.add(
                    MediaItem(
                        id, ContentUris.withAppendedId(base, id),
                        c.getString(1) ?: "", c.getString(2) ?: "", c.getString(3) ?: "",
                        c.getLong(4), if (swap) h else w, if (swap) w else h, taken, modified, video
                    )
                )
            }
        }
        out
    }

    /**
     * Удаляет опустевшие папки, самые глубокие первыми. Возвращает те, что пусты, но удалить не удалось
     * (на Android 11+ система может запретить — тогда пустая папка остаётся).
     */
    suspend fun deleteEmptyDirs(paths: Collection<String>): List<String> = withContext(Dispatchers.IO) {
        val failed = ArrayList<String>()
        for (p in paths.distinct().sortedByDescending { it.length }) {
            try {
                val dir = File(Environment.getExternalStorageDirectory(), p)
                if (!dir.isDirectory) continue
                File(dir, ".nomedia").delete()
                val left = dir.list()
                if (left != null && left.isEmpty()) {
                    val gone = dir.delete()
                    if (!gone && dir.exists()) failed.add(p)
                }
            } catch (e: Exception) {
                failed.add(p)
            }
        }
        failed
    }

    /** Создаёт папку на диске (если Android позволит); в списке она и так появится как «созданная». */
    suspend fun createDir(path: String): Boolean = withContext(Dispatchers.IO) {
        try { File(Environment.getExternalStorageDirectory(), path).mkdirs() } catch (e: Exception) { false }
    }

    /** Последняя ошибка копирования/переноса — показывается в тосте, чтобы понимать причину. */
    var lastError: String? = null

    /** Images/Video принимают только свои папки (DCIM, Pictures / DCIM, Movies); для остальных — общая коллекция Files. */
    private fun collectionFor(item: MediaItem, dest: String): android.net.Uri {
        val root = dest.substringBefore('/')
        val vol = MediaStore.VOLUME_EXTERNAL_PRIMARY
        return when {
            item.isVideo && root in setOf("DCIM", "Movies") -> MediaStore.Video.Media.getContentUri(vol)
            !item.isVideo && root in setOf("DCIM", "Pictures") -> MediaStore.Images.Media.getContentUri(vol)
            else -> MediaStore.Files.getContentUri(vol)
        }
    }

    /** Переименование файла. Нужен createWriteRequest. */
    suspend fun rename(item: MediaItem, newName: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val v = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, newName) }
            cr.update(item.uri, v, null, null) > 0
        } catch (e: Exception) {
            lastError = e.javaClass.simpleName + ": " + e.message
            false
        }
    }

    /** Копирование в папку [dest] (RELATIVE_PATH). Возвращает число успешных. */
    suspend fun copy(items: List<MediaItem>, dest: String): Int = withContext(Dispatchers.IO) {
        var ok = 0
        for (item in items) {
            try {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, item.name)
                    put(MediaStore.MediaColumns.MIME_TYPE, item.mime)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, dest)
                    put(MediaStore.MediaColumns.DATE_TAKEN, item.dateTaken)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val target = cr.insert(collectionFor(item, dest), values) ?: continue
                cr.openInputStream(item.uri)?.use { input ->
                    cr.openOutputStream(target)?.use { output -> input.copyTo(output) }
                }
                val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                cr.update(target, done, null, null)
                ok++
            } catch (e: Exception) {
                lastError = e.javaClass.simpleName + ": " + e.message
            }
        }
        ok
    }

    /** Перемещение в одну папку. Нужен предварительный createWriteRequest. */
    suspend fun move(items: List<MediaItem>, dest: String): Int = moveMapped(items) { dest }

    /** Перемещение, где у каждого файла своя папка назначения (для вложенных папок). */
    suspend fun moveMapped(items: List<MediaItem>, destFor: (MediaItem) -> String): Int = withContext(Dispatchers.IO) {
        var ok = 0
        for (item in items) {
            try {
                val v = ContentValues().apply { put(MediaStore.MediaColumns.RELATIVE_PATH, destFor(item)) }
                if (cr.update(item.uri, v, null, null) > 0) ok++
            } catch (e: Exception) {
                lastError = e.javaClass.simpleName + ": " + e.message
            }
        }
        ok
    }

    private fun formatFor(mime: String): Pair<Bitmap.CompressFormat, Int> = when (mime) {
        "image/png" -> Bitmap.CompressFormat.PNG to 100
        "image/webp" -> Bitmap.CompressFormat.WEBP_LOSSY to 95
        else -> Bitmap.CompressFormat.JPEG to 95
    }

    /** Перезапись файла отредактированным изображением. Нужен createWriteRequest. */
    suspend fun overwrite(item: MediaItem, bmp: Bitmap): Boolean = withContext(Dispatchers.IO) {
        try {
            val (fmt, q) = formatFor(item.mime)
            cr.openOutputStream(item.uri, "wt")?.use { bmp.compress(fmt, q, it) } ?: false
        } catch (e: Exception) {
            false
        }
    }

    /** Сохранение рядом с оригиналом под новым именем (подтверждение системы не нужно). */
    suspend fun saveNew(item: MediaItem, bmp: Bitmap, name: String, mime: String = item.mime): Long? = withContext(Dispatchers.IO) {
        try {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, item.folderPath)
                put(MediaStore.MediaColumns.DATE_TAKEN, item.dateTaken)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val target = cr.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
                ?: return@withContext null
            val (fmt, q) = formatFor(mime)
            val ok = cr.openOutputStream(target)?.use { bmp.compress(fmt, q, it) } ?: false
            val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            cr.update(target, done, null, null)
            if (ok) ContentUris.parseId(target) else null
        } catch (e: Exception) {
            null
        }
    }

    /** Статичные обои: уже вырезанная область. */
    suspend fun setWallpaperBitmap(bmp: Bitmap, which: Int): Boolean = withContext(Dispatchers.IO) {
        try {
            WallpaperManager.getInstance(ctx).setBitmap(bmp, Rect(0, 0, bmp.width, bmp.height), true, which)
            true
        } catch (e: Exception) {
            false
        }
    }

    /** «Карусель»: ставим картинку целиком, широкий рабочий стол прокручивается лаунчером. */
    suspend fun setWallpaper(item: MediaItem, which: Int): Boolean = withContext(Dispatchers.IO) {
        try {
            cr.openInputStream(item.uri)?.use {
                WallpaperManager.getInstance(ctx).setStream(it, null, true, which)
            }
            true
        } catch (e: Exception) {
            false
        }
    }
}
