package com.iacreationart.vibe

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.media3.common.util.UnstableApi
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.iacreationart.vibe.player.LibraryViewModel
import com.iacreationart.vibe.player.PlayerViewModel
import com.iacreationart.vibe.ui.components.MiniPlayerBar
import com.iacreationart.vibe.ui.screens.LibraryScreen
import com.iacreationart.vibe.ui.screens.NowPlayingScreen
import com.iacreationart.vibe.ui.screens.SongListScreen
import com.iacreationart.vibe.ui.theme.VibeMusicTheme
import com.iacreationart.vibe.ui.theme.accentColor

@UnstableApi
class MainActivity : ComponentActivity() {

    private val libraryViewModel: LibraryViewModel by viewModels()
    private val playerViewModel: PlayerViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ThemeState.load(this)
        enableEdgeToEdge()
        setContent {
            AppRoot()
        }
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_VIEW) {
            val uri: Uri = intent.data ?: return
            playerViewModel.playExternal(this, uri)
        }
    }

    @Composable
    private fun AppRoot() {
        val darkTheme = when (ThemeState.mode) {
            ThemeMode.DARK -> true
            ThemeMode.LIGHT -> false
            ThemeMode.SYSTEM -> isSystemInDarkTheme()
        }
        VibeMusicTheme(
            darkTheme = darkTheme,
            amoled = ThemeState.amoled,
            accent = if (ThemeState.dynamicAccent) null else accentColor(ThemeState.accentIndex),
        ) {
            val context = LocalContext.current
            var granted by remember {
                mutableStateOf(hasAudioPermission(context))
            }

            val storagePermission = if (Build.VERSION.SDK_INT >= 33) {
                Manifest.permission.READ_MEDIA_AUDIO
            } else {
                Manifest.permission.READ_EXTERNAL_STORAGE
            }

            val permissionLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission(),
            ) { ok ->
                granted = ok
            }

            LaunchedEffect(libraryViewModel.songs) {
                if (libraryViewModel.songs.isNotEmpty()) {
                    playerViewModel.restorePersistedQueue(libraryViewModel.songs)
                }
            }

            LaunchedEffect(granted) {
                if (granted) {
                    libraryViewModel.refresh()
                    libraryViewModel.loadPlaylists()
                    if (Build.VERSION.SDK_INT >= 33 &&
                        ContextCompat.checkSelfPermission(
                            this@MainActivity,
                            Manifest.permission.POST_NOTIFICATIONS,
                        ) != PackageManager.PERMISSION_GRANTED
                    ) {
                        notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
            }

            if (!granted) {
                PermissionScreen(
                    onRequest = { permissionLauncher.launch(storagePermission) },
                )
            } else {
                MainScaffold()
            }
        }
    }

    private val notificationLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { }

    @Composable
    private fun MainScaffold() {
        val navController = rememberNavController()
        val backStackEntry by navController.currentBackStackEntryAsState()
        val route = backStackEntry?.destination?.route
        val currentSong = playerViewModel.currentSong

        Scaffold(
            bottomBar = {
                if (route != "nowplaying" && currentSong != null) {
                    MiniPlayerBar(
                        song = currentSong,
                        isPlaying = playerViewModel.isPlaying,
                        progress = if (playerViewModel.durationMs > 0) {
                            playerViewModel.positionMs.toFloat() / playerViewModel.durationMs
                        } else {
                            0f
                        },
                        onToggle = { playerViewModel.toggle() },
                        onNext = { playerViewModel.next() },
                        onClick = { navController.navigate("nowplaying") },
                    )
                }
            },
        ) { padding ->
            Box(Modifier.padding(padding)) {
                NavHost(
                    navController = navController,
                    startDestination = "library",
                    enterTransition = { fadeIn(tween(220)) },
                    exitTransition = { fadeOut(tween(220)) },
                    popEnterTransition = { fadeIn(tween(220)) },
                    popExitTransition = { fadeOut(tween(220)) },
                ) {
                    composable("library") {
                        LibraryScreen(
                            library = libraryViewModel,
                            player = playerViewModel,
                            onOpenList = { navController.navigate("songlist") },
                            onOpenNowPlaying = { navController.navigate("nowplaying") },
                        )
                    }
                    composable("songlist") {
                        SongListScreen(
                            library = libraryViewModel,
                            player = playerViewModel,
                            onBack = { navController.popBackStack() },
                        )
                    }
                    composable(
                        "nowplaying",
                        enterTransition = {
                            slideInVertically(tween(300)) { it } + fadeIn(tween(300))
                        },
                        popExitTransition = {
                            slideOutVertically(tween(300)) { it } + fadeOut(tween(300))
                        },
                    ) {
                        NowPlayingScreen(
                            player = playerViewModel,
                            onBack = { navController.popBackStack() },
                        )
                    }
                }
            }
        }
    }
}

private fun hasAudioPermission(context: android.content.Context): Boolean {
    val permission = if (Build.VERSION.SDK_INT >= 33) {
        Manifest.permission.READ_MEDIA_AUDIO
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }
    return ContextCompat.checkSelfPermission(context, permission) ==
        PackageManager.PERMISSION_GRANTED
}

@Composable
private fun PermissionScreen(onRequest: () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = Icons.Rounded.MusicNote,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(64.dp),
            )
            Spacer(Modifier.height(16.dp))
            Text(
                text = stringResource(R.string.permission_title),
                style = MaterialTheme.typography.titleLarge,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.permission_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(24.dp))
            Button(onClick = onRequest) {
                Text(stringResource(R.string.permission_action))
            }
        }
    }
}
