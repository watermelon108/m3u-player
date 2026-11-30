package com.m3u.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

enum class Tag(val label: String) {
    NONE("No tag"),
    PLAN("Plan to watch"),
    WATCHING("Watching"),
    COMPLETED("Completed")
}

data class Item(
    val id: String,
    val sourceId: String,
    val title: String,
    val url: String,
    val hls: Boolean = false,
    val tag: Tag = Tag.NONE,
    val favourite: Boolean = false,
    val liked: Boolean = false
)

data class Source(
    val id: String,
    val name: String,
    val url: String,
    val items: List<Item>
)

fun isHlsUrl(url: String): Boolean =
    url.substringBefore('?').lowercase().endsWith(".m3u8")

fun extOf(url: String): String {
    val name = url.substringBefore('?').substringAfterLast('/')
    val ext = name.substringAfterLast('.', "").lowercase()
    return if (ext in setOf("mp4", "mkv", "ts", "avi", "webm", "mp3", "m4a")) ".$ext" else ".mp4"
}

fun safeName(s: String): String =
    s.replace(Regex("""[\\/:*?"<>|]"""), "_").trim().take(120).ifEmpty { "file" }

fun nameFrom(url: String): String =
    url.substringBefore('?').substringAfterLast('/').ifBlank { "Playlist" }

fun toJson(list: List<Source>): String {
    val arr = JSONArray()
    for (s in list) {
        val items = JSONArray()
        for (i in s.items) {
            items.put(
                JSONObject()
                    .put("id", i.id)
                    .put("title", i.title)
                    .put("url", i.url)
                    .put("hls", i.hls)
                    .put("tag", i.tag.name)
                    .put("fav", i.favourite)
                    .put("like", i.liked)
            )
        }
        arr.put(
            JSONObject()
                .put("id", s.id)
                .put("name", s.name)
                .put("url", s.url)
                .put("items", items)
        )
    }
    return arr.toString()
}

fun fromJson(text: String): List<Source> {
    val arr = JSONArray(text)
    return List(arr.length()) { k ->
        val o = arr.getJSONObject(k)
        val sid = o.getString("id")
        val its = o.getJSONArray("items")
        Source(
            id = sid,
            name = o.getString("name"),
            url = o.getString("url"),
            items = List(its.length()) { j ->
                val i = its.getJSONObject(j)
                Item(
                    id = i.getString("id"),
                    sourceId = sid,
                    title = i.getString("title"),
                    url = i.getString("url"),
                    hls = i.optBoolean("hls", false),
                    tag = Tag.valueOf(i.getString("tag")),
                    favourite = i.getBoolean("fav"),
                    liked = i.getBoolean("like")
                )
            }
        )
    }
}

class Store(private val context: Context) {
    private val file = File(context.filesDir, "library.json")
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var parallel: Int
        get() = prefs.getInt("parallel", 4)
        set(v) {
            prefs.edit().putInt("parallel", v.coerceIn(1, 8)).apply()
        }

    fun downloadDir(): File {
        val base = context.getExternalFilesDir(null) ?: context.filesDir
        return File(base, "M3U Downloads").apply { mkdirs() }
    }

    fun loadSources(): List<Source> {
        if (!file.exists()) return emptyList()
        return try {
            fromJson(file.readText())
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun saveSources(list: List<Source>) {
        file.writeText(toJson(list))
    }
}
