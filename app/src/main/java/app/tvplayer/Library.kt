package app.tvplayer

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import jcifs.smb.SmbFile
import org.json.JSONArray
import org.json.JSONObject
import uniffi.mediacore.parseName
import uniffi.mediacore.scrape
import java.io.File

data class Item(val uri: String, val name: String, val folder: String, val title: String, val tv: Boolean,
    val season: Int, val episode: Int, val overview: String = "", val poster: String = "",
    val backdrop: String = "", val epTitle: String = "", val found: Boolean = false)

private fun item(uri: String, name: String, folder: String): Item {
    val p = parseName(name, folder)
    return Item(uri, name, folder, p.title.ifBlank { name }, p.isTv, p.season.toInt(), p.episode.toInt())
}

@Suppress("DEPRECATION")
private fun local(c: Context): List<Item> {
    val base = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    val cols = arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME, MediaStore.Video.Media.DATA)
    val out = mutableListOf<Item>()
    c.contentResolver.query(base, cols, null, null, null)?.use {
        while (it.moveToNext()) out += item(ContentUris.withAppendedId(base, it.getLong(0)).toString(),
            it.getString(1) ?: "", (it.getString(2) ?: "").substringBeforeLast('/').removePrefix("/storage/emulated/0"))
    }
    return out
}

fun cached(c: Context): List<Item> = runCatching {
    val a = JSONArray(File(c.filesDir, "library.json").readText())
    List(a.length()) { i ->
        val o = a.getJSONObject(i)
        item(o.getString("u"), o.getString("n"), o.getString("d")).let {
            if (!o.has("t")) it else it.copy(title = o.getString("t"), overview = o.getString("o"), poster = o.getString("p"),
                backdrop = o.getString("b"), epTitle = o.getString("e"), found = true)
        }
    }
}.getOrDefault(emptyList())

private fun save(c: Context, list: List<Item>) {
    val a = JSONArray()
    list.forEach {
        val o = JSONObject().put("u", it.uri).put("n", it.name).put("d", it.folder)
        if (it.found) o.put("t", it.title).put("o", it.overview).put("p", it.poster).put("b", it.backdrop).put("e", it.epTitle)
        a.put(o)
    }
    File(c.filesDir, "library.json").writeText(a.toString())
}

/** Blocking: call on Dispatchers.IO. */
fun refresh(c: Context, update: (List<Item>, String) -> Unit) {
    val prefs = c.getSharedPreferences("settings", Context.MODE_PRIVATE)
    var error = ""
    val list = runCatching { local(c) }.getOrDefault(emptyList()).toMutableList()
    val share = prefs.getString("share", "") ?: ""
    if (share.isNotBlank()) runCatching {
        val root = "smb://" + share.removePrefix("smb://").replace('\\', '/').trim('/') + "/"
        Smb.scan(SmbFile(root, Smb.context(prefs)), 0) {
            list += item(Uri.encode(it.canonicalPath, ":/"), it.name, it.parent.removePrefix("smb://").substringAfter('/'))
        }
    }.onFailure { error = "SMB: ${it.message}" }
    val old = cached(c).filter { it.found }.associateBy { it.uri }
    for (i in list.indices) old[list[i].uri]?.let { list[i] = it }
    update(list.toList(), error)
    val key = prefs.getString("key", "").orEmpty().ifBlank { BuildConfig.TMDB_KEY }
    if (key.isBlank()) return update(list.toList(), "Add a TMDB key in Settings")
    for (i in list.indices) {
        val v = list[i]
        if (v.found) continue
        val result = runCatching { scrape(key, v.name, v.folder) }
        result.exceptionOrNull()?.let { error = it.message ?: "Scrape failed" }
        val m = result.getOrNull() ?: continue
        list[i] = v.copy(title = m.title, overview = m.overview, poster = m.posterUrl ?: "",
            backdrop = m.backdropUrl ?: "", epTitle = m.episodeTitle, found = true)
        if (i % 8 == 0) update(list.toList(), error)
    }
    save(c, list)
    update(list, error)
}
