package com.m3u.app

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

enum class Kind { PLAYLIST, HLS, VIDEO, UNKNOWN }

object Net {
    private const val UA =
        "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36"

    fun open(url: String, timeoutMs: Int = 20_000): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = timeoutMs
        c.readTimeout = timeoutMs
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", UA)
        return c
    }

    fun checkOk(c: HttpURLConnection) {
        val code = c.responseCode
        if (code !in 200..299) throw IOException("Server error: HTTP $code")
    }

    fun join(base: String, rel: String): String =
        try {
            URL(URL(base), rel).toString()
        } catch (e: Exception) {
            rel
        }

    fun isHlsText(text: String): Boolean =
        text.contains("#EXT-X-TARGETDURATION") || text.contains("#EXT-X-STREAM-INF")

    // Link ke shuruaat ke 4 KB padh kar pata lagata hai ki ye kya hai.
    fun detect(url: String): Kind {
        val c = open(url)
        try {
            checkOk(c)
            val ctype = (c.contentType ?: "").lowercase()
            val head = c.inputStream.use { ins ->
                val buf = ByteArray(4096)
                var total = 0
                while (total < buf.size) {
                    val n = ins.read(buf, total, buf.size - total)
                    if (n < 0) break
                    total += n
                }
                buf.copyOf(total)
            }
            fun b(i: Int): Int = if (i < head.size) head[i].toInt() and 0xFF else -1
            val text = String(head, Charsets.UTF_8)
            return when {
                text.trimStart().startsWith("#EXTM3U") ->
                    if (isHlsText(text)) Kind.HLS else Kind.PLAYLIST
                b(0) == 0x1A && b(1) == 0x45 && b(2) == 0xDF && b(3) == 0xA3 -> Kind.VIDEO // MKV
                b(4) == 'f'.code && b(5) == 't'.code && b(6) == 'y'.code && b(7) == 'p'.code -> Kind.VIDEO // MP4
                b(0) == 0x47 && b(188) == 0x47 -> Kind.VIDEO // TS
                ctype.startsWith("video/") || ctype.startsWith("audio/") -> Kind.VIDEO
                text.contains("#EXTINF") -> Kind.PLAYLIST
                else -> Kind.UNKNOWN
            }
        } finally {
            c.disconnect()
        }
    }

    fun readText(url: String, maxBytes: Int = 50 * 1024 * 1024): String {
        val c = open(url, 30_000)
        try {
            checkOk(c)
            val out = ByteArrayOutputStream()
            c.inputStream.use { ins ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = ins.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > maxBytes) throw IOException("Playlist bahut badi hai")
                }
            }
            return out.toString(Charsets.UTF_8.name()).removePrefix("\uFEFF")
        } finally {
            c.disconnect()
        }
    }

    fun parseM3u(text: String, base: String): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        var title: String? = null
        for (raw in text.lines()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("#EXTINF")) {
                title = line.substringAfter(',', "").trim().ifEmpty { null }
            } else if (!line.startsWith("#")) {
                out.add(Pair(title ?: nameFrom(line), join(base, line)))
                title = null
            }
        }
        return out
    }

    private fun lines(text: String): List<String> =
        text.lines().map { it.trim() }.filter { it.isNotEmpty() }

    // HLS ke segment links. Master playlist ho to pehli quality leta hai.
    fun hlsSegments(url: String): List<String> {
        val text = readText(url)
        if (text.contains("#EXT-X-STREAM-INF")) {
            val first = lines(text).firstOrNull { !it.startsWith("#") }
                ?: throw IOException("Master playlist mein quality link nahi mila")
            return hlsSegments(join(url, first))
        }
        if (text.contains("#EXT-X-KEY") && !text.contains("METHOD=NONE")) {
            throw IOException("Encrypted HLS ka download support nahi hai (play kar sakte ho)")
        }
        val segs = lines(text).filter { !it.startsWith("#") }.map { join(url, it) }
        if (segs.isEmpty()) throw IOException("Playlist mein segment nahi mila")
        return segs
    }
}
