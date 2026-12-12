package com.r57zone.easypic

import android.app.Application
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.r57zone.easypic.data.*
import com.r57zone.easypic.ui.UiPrefs
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

/** Минимальная длительность pull-to-refresh: как MIN_SHOW_MS */
private const val PULL_REFRESH_MIN_MS = 400L

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class GalleryViewModel(app: Application) : AndroidViewModel(app) {
    val repo = MediaRepository(app)
    val settings = SettingsStore(app)

    val all = MutableStateFlow<List<MediaItem>>(emptyList())
    val refreshing = MutableStateFlow(false)
    /** false — «Видимые», true — «Скрытые». От режима зависит и глобальный поиск. */
    val showHidden = MutableStateFlow(false)
    /** Pull-to-refresh просит приложение ещё раз предложить «Управление медиа», если оно не выдано. */
    val askManageMedia = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    val rules = settings.rules.stateIn(viewModelScope, SharingStarted.Eagerly, Rules(include = DEFAULT_INCLUDE))
    val grid = settings.grid.stateIn(viewModelScope, SharingStarted.Eagerly, true)
    val sortPrefs = settings.sortPrefs.stateIn(viewModelScope, SharingStarted.Eagerly, SortPrefs())
    val slideSeconds = settings.slideSeconds.stateIn(viewModelScope, SharingStarted.Eagerly, 3)
    val slideRandom = settings.slideRandom.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val folders = combine(all, rules, showHidden, sortPrefs) { items, r, h, s -> buildFolders(items, r, h, s) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Все папки (для диалога «Копировать/переместить в…» и настроек). */
    val pickerFolders = combine(all, rules) { items, r ->
        buildFolders(items, Rules(created = r.created), null, SortPrefs(FolderSort.NAME, true))
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Куда можно копировать/переносить: стандартные папки Android, разрешённые правилами. */
    val destFolders = combine(all, rules) { items, r ->
        buildFolders(items, r, null, SortPrefs(FolderSort.NAME, true)).filter { isWritableRoot(it.path) }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val events = combine(all, rules) { items, r -> buildEvents(items.applyRules(r, false)) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    // ---- глобальный поиск ----
    val searchQuery = MutableStateFlow("")
    val searching = MutableStateFlow(false)

    private class SArgs(val items: List<MediaItem>, val r: Rules, val hidden: Boolean, val q: String)

    /** «Видимые» → ищем среди видимых; «Скрытые» → среди видимых и скрытых. */
    val searchResults: StateFlow<List<MediaItem>> =
        combine(all, rules, showHidden, searchQuery.debounce(250)) { a, r, h, q -> SArgs(a, r, h, q) }
            .mapLatest { s ->
                searching.value = true
                // пустой запрос — пустой список (не грузим тысячи превью), результаты появляются по мере ввода
                val res = if (s.q.isBlank()) emptyList() else withContext(Dispatchers.Default) {
                    s.items.applyRules(s.r, if (s.hidden) null else false)
                        .filter { it.name.contains(s.q, ignoreCase = true) }
                }
                searching.value = false
                res
            }
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    fun setQuery(q: String) {
        searchQuery.value = q
        searching.value = q.isNotBlank()
    }

    /** Поиск внутри открытой папки / события. */
    /** null — поиск в папке не включён; "" — включён, но ничего не введено (список пуст). */
    val listQuery = MutableStateFlow<String?>(null)

    // ---- данные ----
    fun refresh(pull: Boolean = false) {
        viewModelScope.launch {
            val t0 = SystemClock.uptimeMillis()
            if (pull) { refreshing.value = true; askManageMedia.tryEmit(Unit) }
            val data = repo.loadAll()
            if (pull) {
                // индикатор должен успеть появиться и провернуться, а не мигнуть (как MIN_SHOW_MS в app2)
                val left = PULL_REFRESH_MIN_MS - (SystemClock.uptimeMillis() - t0)
                if (left > 0) delay(left)
            }
            all.value = data
            refreshing.value = false
        }
    }

    /** Перечитать медиа и дождаться результата (нужно, чтобы сразу открыть только что сохранённый файл). */
    suspend fun refreshNow() { all.value = repo.loadAll() }

    fun edit(block: suspend SettingsStore.() -> Unit) {
        viewModelScope.launch { settings.block() }
    }

    fun setTheme(v: String) {
        UiPrefs.theme = if (v == "light" || v == "dark") v else null   // auto = как в системе
        edit { setTheme(v) }
    }
    fun setLanguage(v: String) { UiPrefs.lang = v; edit { setLanguage(v) } }
    /** Тап по пункту сортировки: новый пункт — направление по умолчанию, тот же пункт — направление меняется. */
    fun clickFolderSort(m: FolderSort) {
        val s = sortPrefs.value
        val asc = if (s.folderSort == m) !s.folderAsc else m != FolderSort.DATE
        edit { setFolderSort(m, asc) }
    }

    fun clickFileSort(m: FileSort) {
        val s = sortPrefs.value
        val asc = if (s.fileSort == m) !s.fileAsc else m == FileSort.NAME
        edit { setFileSort(m, asc) }
    }

    fun setCacheThumbs(v: Boolean) { UiPrefs.cacheThumbs = v; edit { setCacheThumbs(v) } }
    fun setOriginalQuality(v: Boolean) { UiPrefs.originalQuality = v; edit { setOriginalQuality(v) } }
    /** После переименования/удаления папки на диске остаётся пустая — пробуем убрать; если нельзя — сообщаем. */
    fun cleanDirs(paths: Collection<String>, onFailed: (List<String>) -> Unit = {}) {
        viewModelScope.launch {
            val failed = repo.deleteEmptyDirs(paths)
            if (failed.isNotEmpty()) onFailed(failed)
        }
    }

    fun applyPathMap(renames: Map<String, String>, forgetPaths: Collection<String> = emptyList()) {
        edit { applyPathMap(renames, forgetPaths) }
    }


    fun setFileColumns(v: Int) { UiPrefs.fileColumns = v; edit { setFileColumns(v) } }
    fun setColumns(v: Int) { UiPrefs.columns = v; edit { setColumns(v) } }
    fun setPlateAlpha(v: Int) { UiPrefs.plateAlpha = v; edit { setPlateAlpha(v) } }

    fun createFolder(name: String, parent: String = "Pictures/"): String? {
        val clean = sanitizeName(name)
        if (clean.isEmpty()) return null
        val path = "$parent$clean/"
        edit { addCreated(path) }
        viewModelScope.launch { repo.createDir(path) }   // по возможности создаём папку и на диске
        return path
    }

    private var observerJob: Job? = null
    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            observerJob?.cancel()
            observerJob = viewModelScope.launch { delay(600); refresh() }
        }
    }

    init {
        val cr = app.contentResolver
        cr.registerContentObserver(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, observer)
        cr.registerContentObserver(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, observer)
        refresh()
    }

    override fun onCleared() {
        getApplication<Application>().contentResolver.unregisterContentObserver(observer)
    }
}
