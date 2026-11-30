package com.m3u.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

object Downloader {
    private const val BUF = 64 * 1024
    private const val MIN_MULTI = 8L * 1024 * 1024

    private class Probe(val size: Long, val ranged: Boolean)

    // Server se pata karta hai: file ka size, aur kya parts mein download chal sakta hai.
    private fun probe(url: String): Probe {
        val c = Net.open(url)
        try {
            c.setRequestProperty("Range", "bytes=0-0")
            val code = c.responseCode
            if (code == 206) {
                val total = c.getHeaderField("Content-Range")
                    ?.substringAfterLast('/')
                    ?.toLongOrNull() ?: -1L
                return Probe(total, total > 0)
            }
            if (code in 200..299) return Probe(c.contentLengthLong, false)
            throw IOException("Server error: HTTP $code")
        } finally {
            c.disconnect()
        }
    }

    // Direct file (MKV, MP4, TS). Badi file ko kai connections se tukdon mein laata hai.
    suspend fun direct(
        url: String,
        dest: File,
        parts: Int,
        stop: AtomicBoolean,
        onProgress: (Long, Long) -> Unit
    ) {
        withContext(Dispatchers.IO) {
            val p = probe(url)
            if (p.ranged && p.size > MIN_MULTI && parts > 1) {
                try {
                    multi(url, dest, p.size, parts, stop, onProgress)
                } catch (e: IOException) {
                    if (stop.get()) throw e
                    single(url, dest, stop, onProgress) // parts fail hue to normal download
                }
            } else {
                single(url, dest, stop, onProgress)
            }
        }
    }

    private suspend fun multi(
        url: String,
        dest: File,
        size: Long,
        parts: Int,
        stop: AtomicBoolean,
        onProgress: (Long, Long) -> Unit
    ) {
        RandomAccessFile(dest, "rw").use { it.setLength(size) }
        val done = AtomicLong(0L)
        val chunk = size / parts
        coroutineScope {
            (0 until parts).map { i ->
                val start = i * chunk
                val end = if (i == parts - 1) size - 1 else start + chunk - 1
                async(Dispatchers.IO) {
                    part(url, dest, start, end, stop, done, size, onProgress)
                }
            }.awaitAll()
        }
    }

    private fun part(
        url: String,
        dest: File,
        start: Long,
        end: Long,
        stop: AtomicBoolean,
        done: AtomicLong,
        total: Long,
        onProgress: (Long, Long) -> Unit
    ) {
        val c = Net.open(url, 30_000)
        try {
            c.setRequestProperty("Range", "bytes=$start-$end")
            Net.checkOk(c)
            if (c.responseCode != 206) throw IOException("Server parts support nahi karta")
            c.inputStream.use { ins ->
                RandomAccessFile(dest, "rw").use { raf ->
                    raf.seek(start)
                    val buf = ByteArray(BUF)
                    while (true) {
                        if (stop.get()) throw IOException("Ruka diya gaya")
                        val n = ins.read(buf)
                        if (n < 0) break
                        raf.write(buf, 0, n)
                        onProgress(done.addAndGet(n.toLong()), total)
                    }
                }
            }
        } finally {
            c.disconnect()
        }
    }

    private fun single(
        url: String,
        dest: File,
        stop: AtomicBoolean,
        onProgress: (Long, Long) -> Unit
    ) {
        val c = Net.open(url, 30_000)
        try {
            Net.checkOk(c)
            val total = c.contentLengthLong
            c.inputStream.use { ins ->
                FileOutputStream(dest).use { out ->
                    val buf = ByteArray(BUF)
                    var done = 0L
                    while (true) {
                        if (stop.get()) throw IOException("Ruka diya gaya")
                        val n = ins.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        onProgress(done, total)
                    }
                }
            }
        } finally {
            c.disconnect()
        }
    }

    // HLS (.m3u8): segments ko batch mein parallel download karke order se jodta hai.
    suspend fun hls(
        url: String,
        dest: File,
        parallel: Int,
        stop: AtomicBoolean,
        onProgress: (Int, Int) -> Unit
    ) {
        withContext(Dispatchers.IO) {
            val segs = Net.hlsSegments(url)
            FileOutputStream(dest).use { out ->
                var i = 0
                while (i < segs.size) {
                    if (stop.get()) throw IOException("Ruka diya gaya")
                    val batch = segs.subList(i, minOf(i + parallel, segs.size))
                    val datas = coroutineScope {
                        batch.map { s -> async(Dispatchers.IO) { fetchBytes(s) } }.awaitAll()
                    }
                    for (d in datas) out.write(d)
                    i += batch.size
                    onProgress(i, segs.size)
                }
            }
        }
    }

    private fun fetchBytes(url: String): ByteArray {
        val c = Net.open(url, 30_000)
        try {
            Net.checkOk(c)
            return c.inputStream.use { it.readBytes() }
        } finally {
            c.disconnect()
        }
    }
}
