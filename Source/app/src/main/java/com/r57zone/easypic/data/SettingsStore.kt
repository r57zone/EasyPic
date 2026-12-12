package com.r57zone.easypic.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "settings")

/** По умолчанию показываем только Pictures и DCIM (Камера); список можно менять в настройках. */
val DEFAULT_INCLUDE = setOf("Pictures/", "DCIM/")

class SettingsStore(private val ctx: Context) {
    private val hiddenK = stringSetPreferencesKey("hidden")
    private val includeK = stringSetPreferencesKey("include")
    private val createdK = stringSetPreferencesKey("created")
    private val gridK = booleanPreferencesKey("grid")
    private val folderSortK = stringPreferencesKey("folder_sort")
    private val folderAscK = booleanPreferencesKey("folder_asc")
    private val fileSortK = stringPreferencesKey("file_sort")
    private val fileAscK = booleanPreferencesKey("file_asc")
    private val cacheK = booleanPreferencesKey("cache_thumbs")
    private val originalK = booleanPreferencesKey("original_quality")
    private val themeK = stringPreferencesKey("theme")      // auto / light / dark
    private val langK = stringPreferencesKey("lang")        // auto / en / ru
    private val slideSecK = intPreferencesKey("slide_sec")
    private val slideRandK = booleanPreferencesKey("slide_random")
    private val colsK = intPreferencesKey("columns")           // превью в ряду (2..4)
    private val fileColsK = intPreferencesKey("file_columns")     // превью в ряду внутри папки
    private val plateK = intPreferencesKey("plate_alpha")      // непрозрачность фона подписей, %

    val rules: Flow<Rules> = ctx.dataStore.data.map {
        Rules(
            it[hiddenK] ?: emptySet(),
            it[includeK] ?: DEFAULT_INCLUDE,
            it[createdK] ?: emptySet()
        )
    }
    val grid: Flow<Boolean> = ctx.dataStore.data.map { it[gridK] ?: true }
    val sortPrefs: Flow<SortPrefs> = ctx.dataStore.data.map { p ->
        SortPrefs(
            FolderSort.values().firstOrNull { it.name == p[folderSortK] } ?: FolderSort.DATE,
            p[folderAscK] ?: false,
            FileSort.values().firstOrNull { it.name == p[fileSortK] } ?: FileSort.DATE,
            p[fileAscK] ?: false
        )
    }
    val cacheThumbs: Flow<Boolean> = ctx.dataStore.data.map { it[cacheK] ?: true }
    val originalQuality: Flow<Boolean> = ctx.dataStore.data.map { it[originalK] ?: false }
    val theme: Flow<String?> = ctx.dataStore.data.map { it[themeK] }
    val language: Flow<String> = ctx.dataStore.data.map { it[langK] ?: "auto" }
    val slideSeconds: Flow<Int> = ctx.dataStore.data.map { it[slideSecK] ?: 3 }
    val slideRandom: Flow<Boolean> = ctx.dataStore.data.map { it[slideRandK] ?: false }
    val columns: Flow<Int> = ctx.dataStore.data.map { it[colsK] ?: 2 }
    val fileColumns: Flow<Int> = ctx.dataStore.data.map { it[fileColsK] ?: 3 }
    val plateAlpha: Flow<Int> = ctx.dataStore.data.map { it[plateK] ?: 70 }

    suspend fun setGrid(v: Boolean) { ctx.dataStore.edit { it[gridK] = v } }
    suspend fun setFolderSort(m: FolderSort, asc: Boolean) {
        ctx.dataStore.edit { it[folderSortK] = m.name; it[folderAscK] = asc }
    }
    suspend fun setFileSort(m: FileSort, asc: Boolean) {
        ctx.dataStore.edit { it[fileSortK] = m.name; it[fileAscK] = asc }
    }
    suspend fun setCacheThumbs(v: Boolean) { ctx.dataStore.edit { it[cacheK] = v } }
    suspend fun setOriginalQuality(v: Boolean) { ctx.dataStore.edit { it[originalK] = v } }
    suspend fun setTheme(v: String) { ctx.dataStore.edit { it[themeK] = v } }
    suspend fun setLanguage(v: String) { ctx.dataStore.edit { it[langK] = v } }
    suspend fun setSlideSeconds(v: Int) { ctx.dataStore.edit { it[slideSecK] = v } }
    suspend fun setSlideRandom(v: Boolean) { ctx.dataStore.edit { it[slideRandK] = v } }
    suspend fun setColumns(v: Int) { ctx.dataStore.edit { it[colsK] = v } }
    suspend fun setFileColumns(v: Int) { ctx.dataStore.edit { it[fileColsK] = v } }
    suspend fun setPlateAlpha(v: Int) { ctx.dataStore.edit { it[plateK] = v } }

    private suspend fun change(key: Preferences.Key<Set<String>>, default: Set<String>, f: (Set<String>) -> Set<String>) {
        ctx.dataStore.edit { it[key] = f(it[key] ?: default) }
    }

    suspend fun hide(p: Collection<String>) = change(hiddenK, emptySet()) { it + p }
    suspend fun unhide(p: Collection<String>) = change(hiddenK, emptySet()) { it - p.toSet() }
    suspend fun addInclude(p: String) = change(includeK, DEFAULT_INCLUDE) { it + p }
    suspend fun removeInclude(p: String) = change(includeK, DEFAULT_INCLUDE) { it - p }
    suspend fun addCreated(p: String) = change(createdK, emptySet()) { it + p }

    /** Папка удалена — забываем её во всех списках. */
    suspend fun forget(paths: Collection<String>) {
        val s = paths.toSet()
        ctx.dataStore.edit { pr ->
            for (k in listOf(hiddenK, createdK)) pr[k] = (pr[k] ?: emptySet()) - s
            pr[includeK] = (pr[includeK] ?: DEFAULT_INCLUDE) - s
        }
    }

    /** Пакетное обновление путей (переименование/перенос папки вместе с вложенными) и забывание удалённых. */
    suspend fun applyPathMap(renames: Map<String, String>, forgetPaths: Collection<String>) {
        for ((old, new) in renames) rename(old, new)
        if (forgetPaths.isNotEmpty()) forget(forgetPaths)
    }

    /** Папка переименована — переносим её во всех списках. */
    suspend fun rename(old: String, newPath: String) {
        ctx.dataStore.edit { pr ->
            for (k in listOf(hiddenK, createdK)) {
                val cur = pr[k] ?: emptySet()
                if (old in cur) pr[k] = cur - old + newPath
            }
            val inc = pr[includeK] ?: DEFAULT_INCLUDE
            if (old in inc) pr[includeK] = inc - old + newPath
        }
    }
}
