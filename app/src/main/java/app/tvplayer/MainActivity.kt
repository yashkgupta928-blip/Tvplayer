package app.tvplayer

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.Coil
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.memory.MemoryCache
import kotlinx.coroutines.*

private val Bg = Color(0xFF0B0D12)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Coil.setImageLoader(ImageLoader.Builder(this).allowRgb565(true).crossfade(false)
            .memoryCache { MemoryCache.Builder(this).maxSizePercent(0.12).build() }.build())
        setContent { MaterialTheme(darkColorScheme(background = Bg, surface = Bg)) { Surface(Modifier.fillMaxSize()) { Home() } } }
    }

    private fun play(i: Item) = startActivity(Intent(this, PlayerActivity::class.java).setData(Uri.parse(i.uri)))

    @Composable
    private fun Home() {
        var items by remember { mutableStateOf(emptyList<Item>()) }
        var status by remember { mutableStateOf("") }
        var hero by remember { mutableStateOf<Item?>(null) }
        var show by remember { mutableStateOf<String?>(null) }
        var settings by remember { mutableStateOf(false) }
        var run by remember { mutableIntStateOf(0) }
        val ask = rememberLauncherForActivityResult(RequestPermission()) { run++ }
        LaunchedEffect(Unit) {
            items = withContext(Dispatchers.IO) { cached(this@MainActivity) }
            ask.launch(if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_VIDEO else Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        LaunchedEffect(run) {
            if (run == 0) return@LaunchedEffect
            status = "Scanning…"
            withContext(Dispatchers.IO) { refresh(this@MainActivity) { l, e -> items = l; status = e } }
        }
        BackHandler(show != null) { show = null }
        val movies = remember(items) { items.filter { !it.tv }.sortedBy { it.title } }
        val shows = remember(items) { items.filter { it.tv }.groupBy { it.title }.toSortedMap() }
        val focus = hero ?: items.firstOrNull()

        Box(Modifier.fillMaxSize()) {
            AsyncImage(focus?.backdrop, null, Modifier.fillMaxWidth().height(300.dp), contentScale = ContentScale.Crop, alpha = 0.45f)
            Box(Modifier.fillMaxWidth().height(300.dp).background(Brush.verticalGradient(listOf(Color.Transparent, Bg))))
            Column(Modifier.safeDrawingPadding().padding(horizontal = 40.dp, vertical = 20.dp)) {
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Text(status, Modifier.weight(1f), maxLines = 1)
                    Button({ run++ }) { Text("Refresh") }
                    OutlinedButton({ settings = true }) { Text("Settings") }
                }
                Column(Modifier.height(130.dp).fillMaxWidth(0.6f)) {
                    Text(focus?.title ?: "Your library is empty", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, maxLines = 1)
                    Text(focus?.overview ?: "Add videos or an SMB share in Settings.", maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
                val episodes = show?.let { shows[it] }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    if (episodes != null) {
                        episodes.groupBy { it.season }.toSortedMap().forEach { (s, list) ->
                            item { Shelf("Season $s", list.sortedBy { it.episode }, { "E${it.episode}  ${it.epTitle}" }, { hero = it }) { play(it) } }
                        }
                    } else {
                        if (shows.isNotEmpty()) item { Shelf("TV Shows", shows.values.map { it.first() }, { it.title }, { hero = it }) { show = it.title } }
                        if (movies.isNotEmpty()) item { Shelf("Movies", movies, { it.title }, { hero = it }) { play(it) } }
                    }
                }
            }
        }
        if (settings) Settings { settings = false; run++ }
    }

    @Composable
    private fun Shelf(name: String, list: List<Item>, label: (Item) -> String, focused: (Item) -> Unit, click: (Item) -> Unit) {
        Text(name, style = MaterialTheme.typography.titleMedium)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(6.dp)) {
            items(list, key = { it.uri }) { v ->
                var on by remember { mutableStateOf(false) }
                Column(Modifier.width(120.dp)
                    .graphicsLayer { scaleX = if (on) 1.08f else 1f; scaleY = scaleX }
                    .onFocusChanged { on = it.isFocused; if (on) focused(v) }
                    .clickable { click(v) }) {
                    AsyncImage(v.poster, v.title, Modifier.size(120.dp, 180.dp).clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF1B1F2A))
                        .border(if (on) 3.dp else 0.dp, if (on) Color.White else Color.Transparent, RoundedCornerShape(10.dp)),
                        contentScale = ContentScale.Crop)
                    Text(label(v), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }

    @Composable
    private fun Settings(done: () -> Unit) {
        val prefs = remember { getSharedPreferences("settings", MODE_PRIVATE) }
        val fields = listOf("share" to "SMB folder, e.g. 192.168.1.10/Videos", "user" to "SMB user (blank = guest)",
            "pass" to "SMB password", "key" to "TMDB key (blank = built-in)")
        val values = remember { fields.map { mutableStateOf(prefs.getString(it.first, "") ?: "") } }
        AlertDialog(onDismissRequest = done, title = { Text("Settings") },
            text = {
                LazyColumn { items(fields.size) { i ->
                    OutlinedTextField(values[i].value, { values[i].value = it }, label = { Text(fields[i].second) }, singleLine = true)
                } }
            },
            confirmButton = {
                Button({
                    prefs.edit().apply { fields.forEachIndexed { i, f -> putString(f.first, values[i].value.trim()) } }.apply()
                    done()
                }) { Text("Save") }
            })
    }
}
