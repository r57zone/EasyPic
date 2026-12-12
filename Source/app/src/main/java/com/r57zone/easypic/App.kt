package com.r57zone.easypic

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.ImageDecoderDecoder
import coil.memory.MemoryCache
import com.r57zone.easypic.data.SettingsStore
import com.r57zone.easypic.ui.ThumbFetcher
import com.r57zone.easypic.ui.Lang
import com.r57zone.easypic.ui.UiPrefs
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.io.File

class App : Application(), ImageLoaderFactory {
    override fun onCreate() {
        super.onCreate()
        Lang.init(this)
        // тема и язык читаются сразу, чтобы первый кадр был уже в нужной теме/языке
        val s = SettingsStore(this)
        runBlocking {
            val t = s.theme.first()
            UiPrefs.theme = if (t == "light" || t == "dark") t else null
            UiPrefs.lang = s.language.first()
            UiPrefs.plateAlpha = s.plateAlpha.first()
            UiPrefs.columns = s.columns.first()
            UiPrefs.fileColumns = s.fileColumns.first()
            UiPrefs.cacheThumbs = s.cacheThumbs.first()
            UiPrefs.originalQuality = s.originalQuality.first()
        }
        // кеш миниатюр не растёт бесконечно: больше 300 МБ — удаляем самые старые
        Thread {
            val files = File(cacheDir, "thumbs").listFiles() ?: return@Thread
            var total = files.sumOf { it.length() }
            if (total > 300L * 1024 * 1024) {
                for (f in files.sortedBy { it.lastModified() }) {
                    if (total <= 200L * 1024 * 1024) break
                    total -= f.length()
                    f.delete()
                }
            }
        }.start()
    }

    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .components {
            add(ThumbFetcher.Factory(this@App))
            add(ImageDecoderDecoder.Factory())     // анимированные GIF / WebP
        }
        .memoryCache { MemoryCache.Builder(this).maxSizePercent(0.30).build() }
        .crossfade(false)
        .build()
}
