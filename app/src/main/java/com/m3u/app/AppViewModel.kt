package com.m3u.app

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

data class DownloadTask(
    val id: String,
    val title: String,
    val progress: Float = 0f,
    val status: String = "Queue mein",
    val done: Boolean = false
)

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val store = Store(app)
    private val saveLock = Mutex()
    private val stop = AtomicBoolean(false)

    private val _sources = MutableStateFlow(store.loadSources())
    val sources: StateFlow<List<Source>> = _sources.asStateFlow()

    private val _checking = MutableStateFlow(false)
    val checking: StateFlow<Boolean> = _checking.asStateFlow()

    private val _message = MutableStateFlow("")
    val message: StateFlow<String> = _message.asStateFlow()

    private val _downloads = MutableStateFlow<List<DownloadTask>>(emptyList())
    val downloads: StateFlow<List<DownloadTask>> = _downloads.asStateFlow()

    private val _parallel = MutableStateFlow(store.parallel)
    val parallel: StateFlow<Int> = _parallel.asStateFlow()

    fun downloadFolder(): String = store.downloadDir().absolutePath

    fun setParallel(v: Int) {
        store.parallel = v
        _parallel.value = store.parallel
    }

    private fun persist() {
        viewModelScope.launch(Dispatchers.IO) {
            saveLock.withLock { store.saveSources(_sources.value) }
        }
    }

    fun addSource(input: String) {
        val url = input.trim()
        if (url.isEmpty()) return
        _checking.value = true
        _message.value = "Link check ho raha hai..."
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val id = UUID.randomUUID().toString()
                val kind = Net.detect(url)
                val name = nameFrom(url)
                val items: List<Item> = when (kind) {
                    Kind.PLAYLIST -> {
                        val text = Net.readText(url)
                        if (Net.isHlsText(text)) {
                            listOf(Item("$id-0", id, name, url, hls = true))
                        } else {
                            val entries = Net.parseM3u(text, url)
                            if (entries.isEmpty()) throw IOException("Playlist mein koi entry nahi mili")
                            entries.mapIndexed { i, (t, u) ->
                                Item("$id-$i", id, t, u, hls = isHlsUrl(u))
                            }
                        }
                    }
                    Kind.HLS -> listOf(Item("$id-0", id, name, url, hls = true))
                    Kind.VIDEO -> listOf(Item("$id-0", id, name, url, hls = false))
                    Kind.UNKNOWN -> throw IOException("Link pehchana nahi gaya. Browser mein check karo")
                }
                _sources.update { it + Source(id, name, url, items) }
                persist()
                _message.value = "Added: $name (${items.size} items)"
            } catch (e: Exception) {
                _message.value = "Error: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                _checking.value = false
            }
        }
    }

    fun removeSource(id: String) {
        _sources.update { list -> list.filterNot { it.id == id } }
        persist()
    }

    fun updateItem(item: Item) {
        _sources.update { list ->
            list.map { s ->
                if (s.id != item.sourceId) s
                else s.copy(items = s.items.map { if (it.id == item.id) item else it })
            }
        }
        persist()
    }

    fun clearAll() {
        _sources.value = emptyList()
        persist()
    }

    fun download(items: List<Item>) {
        if (items.isEmpty()) {
            _message.value = "Pehle koi item select karo"
            return
        }
        stop.set(false)
        val tasks = items.map { DownloadTask(UUID.randomUUID().toString(), it.title) }
        _downloads.update { it + tasks }

        viewModelScope.launch(Dispatchers.IO) {
            val folder = store.downloadDir()
            val threads = _parallel.value
            for ((i, item) in items.withIndex()) {
                val taskId = tasks[i].id
                if (stop.get()) {
                    setTask(taskId, status = "Ruka diya", done = true)
                    continue
                }
                setTask(taskId, status = "Download ho raha hai")
                val ext = if (item.hls) ".ts" else extOf(item.url)
                val dest = File(folder, safeName(item.title) + ext)
                try {
                    val report = throttled(taskId)
                    if (item.hls) {
                        Downloader.hls(item.url, dest, threads, stop) { d, t ->
                            report(d.toFloat() / t)
                        }
                    } else {
                        Downloader.direct(item.url, dest, threads, stop) { d, t ->
                            report(if (t > 0) d.toFloat() / t else 0f)
                        }
                    }
                    setTask(taskId, status = "Saved: ${dest.name}", progress = 1f, done = true)
                } catch (e: Exception) {
                    setTask(taskId, status = "Fail: ${e.message ?: "unknown"}", done = true)
                }
            }
        }
    }

    fun stopDownloads() {
        stop.set(true)
    }

    fun clearFinished() {
        _downloads.update { list -> list.filterNot { it.done } }
    }

    private fun setTask(
        id: String,
        status: String? = null,
        progress: Float? = null,
        done: Boolean? = null
    ) {
        _downloads.update { list ->
            list.map { t ->
                if (t.id != id) t else t.copy(
                    status = status ?: t.status,
                    progress = progress ?: t.progress,
                    done = done ?: t.done
                )
            }
        }
    }

    // Progress update har 250 ms par, taaki UI hang na ho.
    private fun throttled(id: String): (Float) -> Unit {
        val last = AtomicLong(0L)
        return { p: Float ->
            val now = System.currentTimeMillis()
            if (p >= 1f || now - last.get() > 250) {
                last.set(now)
                setTask(id, progress = p)
            }
        }
    }
}
