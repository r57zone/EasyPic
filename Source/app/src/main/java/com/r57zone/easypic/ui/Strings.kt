package com.r57zone.easypic.ui

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import androidx.annotation.StringRes
import java.util.Locale

class LangInfo(val code: String, val nativeName: String)

/** Языки интерфейса (названия — на своём языке). Выбор «Авто» берёт язык системы. */
val LANGUAGES = listOf(
    LangInfo("en", "English"),
    LangInfo("ru", "Русский"),
    LangInfo("zh-CN", "简体中文"),
    LangInfo("zh-TW", "繁體中文"),
    LangInfo("es", "Español"),
    LangInfo("pt-BR", "Português (Brasil)"),
    LangInfo("fr", "Français"),
    LangInfo("de", "Deutsch"),
    LangInfo("ja", "日本語"),
    LangInfo("ar", "العربية"),
    LangInfo("it", "Italiano"),
    LangInfo("ko", "한국어"),
    LangInfo("tr", "Türkçe")
)

/**
 * Язык интерфейса. Строки лежат в обычных ресурсах Android: res/values/strings.xml (English, по умолчанию),
 * res/values-ru/, values-zh-rCN/, values-es/ … Здесь — только выбор языка и ресурсы нужной локали,
 * чтобы язык в приложении можно было менять независимо от языка системы.
 */
object Lang {
    private val supported = LANGUAGES.map { it.code }.toSet()
    private lateinit var appContext: Context
    private var cachedCode: String? = null
    private var cachedRes: Resources? = null

    fun init(context: Context) { appContext = context.applicationContext }

    /** Текущий код языка. Читает Compose-состояние, поэтому интерфейс обновляется сразу после смены. */
    val code: String get() = resolve(UiPrefs.lang)
    val rtl: Boolean get() = code == "ar"
    val locale: Locale get() = Locale.forLanguageTag(code)

    fun resources(): Resources {
        val c = code
        val cached = cachedRes
        if (cached != null && c == cachedCode) return cached
        val cfg = Configuration(appContext.resources.configuration)
        cfg.setLocale(Locale.forLanguageTag(c))
        val res = appContext.createConfigurationContext(cfg).resources
        cachedCode = c
        cachedRes = res
        return res
    }

    private fun resolve(pref: String): String {
        if (pref != "auto") return if (pref in supported) pref else "en"
        val l = Locale.getDefault()
        return when (l.language) {
            "zh" -> if (l.script == "Hant" || l.country in setOf("TW", "HK", "MO")) "zh-TW" else "zh-CN"
            "pt" -> "pt-BR"
            else -> if (l.language in supported) l.language else "en"
        }
    }
}

/** Строка из ресурсов на выбранном языке: str(R.string.folders), str(R.string.folders) или str(R.string.done_of, 1, 2). */
fun str(@StringRes id: Int): String = Lang.resources().getString(id)

fun str(@StringRes id: Int, vararg args: Any): String = Lang.resources().getString(id, *args)
