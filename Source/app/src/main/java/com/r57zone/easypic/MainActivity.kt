package com.r57zone.easypic

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.r57zone.easypic.ui.*

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContent { GalleryTheme { GalleryApp() } }
    }
}

@Composable
fun GalleryApp() {
    val vm: GalleryViewModel = viewModel()
    val ctx = LocalContext.current
    val media = remember {
        if (Build.VERSION.SDK_INT >= 33)
            arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
        else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }
    // ACCESS_MEDIA_LOCATION — чтобы читать GPS из EXIF и менять файлы без лишних диалогов
    val perms = remember { media + Manifest.permission.ACCESS_MEDIA_LOCATION }
    fun mediaGranted() = media.all { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED }

    var granted by remember { mutableStateOf(mediaGranted()) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        granted = mediaGranted()
        if (granted) vm.refresh()
    }
    LaunchedEffect(Unit) { if (!granted) launcher.launch(perms) }

    // «Управление медиа» (Android 12+): сразу открываем системную страницу с переключателем «Разрешить»
    // — при запуске (после доступа к медиа) и при pull-to-refresh, пока разрешение не выдано
    fun needAsk() = Build.VERSION.SDK_INT >= 31 && !MediaStore.canManageMedia(ctx)
    fun openManageMedia() {
        ctx.startActivity(Intent(Settings.ACTION_REQUEST_MANAGE_MEDIA, Uri.parse("package:${ctx.packageName}")))
    }
    LaunchedEffect(granted) { if (granted && needAsk()) openManageMedia() }
    // pull-to-refresh: нет доступа к фото — снова просим его; есть — просим «Управление медиа»
    LaunchedEffect(Unit) {
        vm.askManageMedia.collect {
            if (!mediaGranted()) launcher.launch(perms) else if (needAsk()) openManageMedia()
        }
    }

    // галерея показывается всегда (на фоне); если доступ не выдан, просто пока пусто
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Navigation(vm)
    }
}

@Composable
private fun Navigation(vm: GalleryViewModel) {
    val nav = rememberNavController()
    NavHost(nav, startDestination = "folders") {
        composable("folders") { FoldersScreen(vm, nav) }
        composable("events") { EventsScreen(vm, nav) }

        composable(
            "list/{kind}/{key}",
            arguments = listOf(
                navArgument("kind") { type = NavType.StringType },
                navArgument("key") { type = NavType.IntType })
        ) { e ->
            val kind = e.arguments!!.getString("kind")!!
            val key = e.arguments!!.getInt("key")
            MediaListScreen(vm, kind, key, onBack = { nav.popBackStack() },
                onOpenPhoto = { nav.navigate("viewer/$kind/$key/${it.id}") },
                onEdit = { nav.navigate("editor/$it") })
        }

        composable(
            "viewer/{kind}/{key}/{id}",
            arguments = listOf(
                navArgument("kind") { type = NavType.StringType },
                navArgument("key") { type = NavType.IntType },
                navArgument("id") { type = NavType.LongType })
        ) { e ->
            ViewerScreen(
                vm, e.arguments!!.getString("kind")!!, e.arguments!!.getInt("key"), e.arguments!!.getLong("id"),
                onBack = { nav.popBackStack() },
                onEdit = { nav.navigate("editor/$it") },
                onWallpaper = { id, which, mode -> nav.navigate("wallpaper/$id/$which/$mode") },
                onProperties = { nav.navigate("properties/$it") })
        }

        composable("editor/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { e ->
            val editedId = e.arguments!!.getLong("id")
            EditorScreen(
                vm, editedId, onClose = { nav.popBackStack() },
                onSaved = { finalId, folderPath ->
                    // редактор открыт из просмотра или из списка?
                    val fromViewer = nav.previousBackStackEntry?.destination?.route?.startsWith("viewer") == true
                    nav.popBackStack()                                   // закрыли редактор
                    if (fromViewer) {
                        if (finalId != editedId) {                       // сохранили копию — вместо старого просмотра открываем её
                            nav.popBackStack()
                            nav.navigate("viewer/f/${folderPath.hashCode()}/$finalId")
                        }
                    } else {                                             // из списка — показываем итоговый файл
                        nav.navigate("viewer/f/${folderPath.hashCode()}/$finalId")
                    }
                })
        }

        composable("properties/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { e ->
            PropertiesScreen(vm, e.arguments!!.getLong("id"), onBack = { nav.popBackStack() })
        }

        composable(
            "wallpaper/{id}/{which}/{mode}",
            arguments = listOf(
                navArgument("id") { type = NavType.LongType },
                navArgument("which") { type = NavType.IntType },
                navArgument("mode") { type = NavType.StringType })
        ) { e ->
            WallpaperScreen(vm, e.arguments!!.getLong("id"), e.arguments!!.getInt("which"),
                e.arguments!!.getString("mode")!!, onClose = { nav.popBackStack() })
        }

        composable("search") {
            SearchScreen(vm, onBack = { nav.popBackStack() },
                onOpenPhoto = { nav.navigate("viewer/s/0/${it.id}") })
        }

        composable("settings") {
            SettingsScreen(vm, onBack = { nav.popBackStack() },
                onFolders = { nav.navigate("settings/folders") },
                onSlideshow = { nav.navigate("settings/slideshow") },
                onPreviews = { nav.navigate("settings/previews") },
                onCache = { nav.navigate("settings/cache") },
                onViewing = { nav.navigate("settings/viewing") })
        }
        composable("settings/folders") { FoldersSettingsScreen(vm, onBack = { nav.popBackStack() }) }
        composable("settings/viewing") { ViewingSettingsScreen(vm, onBack = { nav.popBackStack() }) }
        composable("settings/cache") { CacheSettingsScreen(vm, onBack = { nav.popBackStack() }) }
        composable("settings/previews") { PreviewSettingsScreen(vm, onBack = { nav.popBackStack() }) }
        composable("settings/slideshow") { SlideshowSettingsScreen(vm, onBack = { nav.popBackStack() }) }
        composable("about") { AboutScreen(onBack = { nav.popBackStack() }) }
    }
}
