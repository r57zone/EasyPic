@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.r57zone.easypic.ui

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

/** Настройки интерфейса; читаются при старте (App.onCreate) и меняются из настроек. */
object UiPrefs {
    /** "light" / "dark"; null — как в системе (пока пользователь не выбрал). */
    var theme: String? by mutableStateOf(null)
    /** "auto" / "en" / "ru" */
    var lang: String by mutableStateOf("auto")
    /** Непрозрачность фона подписей на плитках папок, %. */
    var plateAlpha: Int by mutableStateOf(70)
    /** Сколько превью папок в ряду (2–4); у файлов в папке на одно больше. */
    var columns: Int by mutableStateOf(2)
    /** Сколько превью в ряду внутри папки (2–6). */
    var fileColumns: Int by mutableStateOf(3)
    /** Кешировать превью на диске (быстрее при повторных открытиях). */
    var cacheThumbs: Boolean by mutableStateOf(true)
    /** Открывать фото в просмотрщике без уменьшения (по умолчанию выключено). */
    var originalQuality: Boolean by mutableStateOf(false)
}

@Immutable
class AppColors(
    val topBar: Color, val onTopBar: Color,
    val plate: Color,     // плашка под обложкой папки
    val divider: Color    // разделитель в режиме списка
)

private val DarkApp = AppColors(
    topBar = Color(0xFF20232A), onTopBar = Color(0xFFE6E8EB),
    plate = Color(0xFF252A2E), divider = Color(0xFF39404A)
)
private val LightApp = AppColors(
    topBar = Color(0xFF455A64), onTopBar = Color.White,
    plate = Color(0xFF263238), divider = Color(0xFFCFD8DC)
)

val LocalAppColors = staticCompositionLocalOf { LightApp }

private val DarkScheme = darkColorScheme(
    primary = Color(0xFF6FA8DC), onPrimary = Color(0xFF0F1E2B),
    background = Color(0xFF2B3036), onBackground = Color(0xFFE3E6EA),
    surface = Color(0xFF252A2E), onSurface = Color(0xFFE3E6EA),
    surfaceVariant = Color(0xFF39404A), onSurfaceVariant = Color(0xFF9AA4B0),
    surfaceTint = Color(0xFF252A2E), outline = Color(0xFF8A94A0),
    secondaryContainer = Color(0xFF39404A), onSecondaryContainer = Color(0xFFE3E6EA)
)
private val LightScheme = lightColorScheme(
    primary = Color(0xFF1565C0), onPrimary = Color.White,
    background = Color.White, onBackground = Color(0xFF212121),
    surface = Color.White, onSurface = Color(0xFF212121),
    surfaceVariant = Color(0xFFECEFF1), onSurfaceVariant = Color(0xFF616161),
    surfaceTint = Color.White, outline = Color(0xFF78909C),
    secondaryContainer = Color(0xFFCFD8DC), onSecondaryContainer = Color(0xFF263238)
)

@Composable
fun GalleryTheme(content: @Composable () -> Unit) {
    val dark = UiPrefs.theme?.let { it == "dark" } ?: isSystemInDarkTheme()
    val view = LocalView.current
    SideEffect {
        val c = WindowCompat.getInsetsController((view.context as Activity).window, view)
        c.isAppearanceLightStatusBars = false           // action bar тёмный в обеих темах
        c.isAppearanceLightNavigationBars = !dark
    }
    CompositionLocalProvider(
        LocalAppColors provides (if (dark) DarkApp else LightApp),
        androidx.compose.ui.platform.LocalLayoutDirection provides
            (if (Lang.rtl) androidx.compose.ui.unit.LayoutDirection.Rtl else androidx.compose.ui.unit.LayoutDirection.Ltr)
    ) {
        MaterialTheme(colorScheme = if (dark) DarkScheme else LightScheme, content = content)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun barColors(): TopAppBarColors {
    val c = LocalAppColors.current
    return TopAppBarDefaults.topAppBarColors(
        containerColor = c.topBar, scrolledContainerColor = c.topBar,
        navigationIconContentColor = c.onTopBar, titleContentColor = c.onTopBar,
        actionIconContentColor = c.onTopBar
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppTopBar(
    title: @Composable () -> Unit,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {}
) = TopAppBar(title = title, navigationIcon = navigationIcon, actions = actions, colors = barColors()
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppCenterTopBar(
    title: @Composable () -> Unit,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {}
) = CenterAlignedTopAppBar(
    title = { Box(Modifier.padding(horizontal = 8.dp)) { title() } }, navigationIcon = navigationIcon, actions = actions, colors = barColors())
