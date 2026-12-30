package app.tvplayer

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uniffi.mediacore.MediaInfo
import uniffi.mediacore.scrape

data class Video(val uri: Uri, val name: String, val info: MediaInfo? = null)

fun localVideos(c: Context): List<Video> {
    val base = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    val cols = arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME)
    val out = mutableListOf<Video>()
    c.contentResolver.query(base, cols, null, null, cols[1])?.use {
        while (it.moveToNext())
            out += Video(ContentUris.withAppendedId(base, it.getLong(0)), it.getString(1) ?: "")
    }
    return out
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme(darkColorScheme()) { Surface(Modifier.fillMaxSize()) { Library() } } }
    }

    @Composable
    private fun Library() {
        val prefs = remember { getSharedPreferences("settings", MODE_PRIVATE) }
        var key by remember { mutableStateOf(prefs.getString("key", "") ?: "") }
        var run by remember { mutableIntStateOf(0) }
        var status by remember { mutableStateOf("") }
        var videos by remember { mutableStateOf(emptyList<Video>()) }
        val ask = rememberLauncherForActivityResult(RequestPermission()) { ok ->
            if (ok) run++ else status = "Video permission is needed"
        }
        val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_VIDEO
            else Manifest.permission.READ_EXTERNAL_STORAGE

        LaunchedEffect(Unit) { ask.launch(permission) }
        LaunchedEffect(run) {
            if (run == 0) return@LaunchedEffect
            videos = withContext(Dispatchers.IO) { localVideos(this@MainActivity) }
            status = "${videos.size} videos"
            val apiKey = prefs.getString("key", "") ?: ""
            if (apiKey.isBlank()) return@LaunchedEffect
            for (i in videos.indices) {
                val v = videos[i]
                val result = withContext(Dispatchers.IO) { runCatching { scrape(apiKey, v.name) } }
                result.exceptionOrNull()?.let { status = it.message ?: "Scrape failed" }
                videos = videos.toMutableList().also { it[i] = v.copy(info = result.getOrNull()) }
            }
        }

        Column(Modifier.safeDrawingPadding().padding(24.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(key, { key = it.trim() }, Modifier.weight(1f),
                    label = { Text("TMDB API key (v3)") }, singleLine = true)
                Button({ prefs.edit().putString("key", key).apply(); ask.launch(permission) }) { Text("Scan") }
            }
            Text(status, Modifier.padding(vertical = 8.dp))
            LazyVerticalGrid(GridCells.Adaptive(140.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(videos) { v -> Poster(v) }
            }
        }
    }

    @Composable
    private fun Poster(v: Video) {
        var focused by remember { mutableStateOf(false) }
        Card(
            onClick = { startActivity(Intent(this, PlayerActivity::class.java).setData(v.uri)) },
            modifier = Modifier.onFocusChanged { focused = it.isFocused },
            border = if (focused) BorderStroke(3.dp, Color.White) else null
        ) {
            AsyncImage(v.info?.posterUrl, v.info?.title, Modifier.fillMaxWidth().aspectRatio(2f / 3f))
            Text(v.info?.title ?: v.name, Modifier.padding(8.dp), maxLines = 2)
        }
    }
}
