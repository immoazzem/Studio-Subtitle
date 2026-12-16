package com.studiosubtitle

import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardOpenOption

/** Private scratch store for exact Ward distances: 32x32 float64 tiles, no mapped pages. */
internal class WardTileCache private constructor(
    val size: Int, private val file: File, private val channel: FileChannel,
    capBytes: Int, private val cancel: () -> Unit,
) : Closeable {
    companion object {
        private const val SIDE = 32
        private const val PAGE = SIDE * SIDE * 8
        const val MAX_POINTS = 15_000
        fun requiredBytes(count: Int): Long {
            require(count in 2..MAX_POINTS) { "Too many points for exact paged Ward." }
            val n = (count + SIDE - 1) / SIDE
            return n.toLong() * (n + 1) / 2 * PAGE
        }

        fun requireSpace(dir: File, count: Int) {
            require(dir.isDirectory)
            check(dir.usableSpace >= requiredBytes(count) + (256L shl 20)) {
                "Not enough space for exact Semantic scenes. Free up storage or use fixed windows."
            }
        }

        fun open(dir: File, count: Int, cacheMiB: Int, cancel: () -> Unit = {}): WardTileCache {
            require(cacheMiB in 1..48)
            requireSpace(dir, count)
            val required = requiredBytes(count)
            cancel()
            val file = Files.createTempFile(dir.toPath(), "studio-ward-", ".scratch").toFile()
            var handle: FileChannel? = null
            try {
                val ch = FileChannel.open(file.toPath(), StandardOpenOption.READ, StandardOpenOption.WRITE)
                handle = ch
                val zero = ByteBuffer.allocate(1024 * 1024)
                var at = 0L
                val begin = System.nanoTime()
                while (at < required) {
                    cancel()
                    zero.clear()
                    zero.limit(minOf(zero.capacity().toLong(), required - at).toInt())
                    while (zero.hasRemaining()) {
                        val nBytes = ch.write(zero, at)
                        check(nBytes > 0)
                        at += nBytes
                    }
                }
                ch.force(false)
                return WardTileCache(count, file, ch, cacheMiB shl 20, cancel).apply {
                    preallocNs = System.nanoTime() - begin
                }
            } catch (t: Throwable) {
                try { handle?.close() } finally { Files.deleteIfExists(file.toPath()) }
                throw t
            }
        }
    }

    private val width = (size + SIDE - 1) / SIDE
    private val keyCount = width * (width + 1) / 2
    val fileBytes = keyCount.toLong() * PAGE
    private val limit = minOf(keyCount, capBytes / PAGE)
    val cacheBytes = limit * PAGE
    private val buffers = Array(limit) { ByteBuffer.allocate(PAGE).order(ByteOrder.LITTLE_ENDIAN) }
    private val zeroPage = ByteArray(PAGE)
    private val slots = IntArray(keyCount) { -1 }
    private val keys = IntArray(limit) { -1 }
    private val dirty = BooleanArray(limit)
    private val stored = BooleanArray(keyCount)
    private val prev = IntArray(limit) { -1 }
    private val next = IntArray(limit) { -1 }
    private var head = -1
    private var tail = -1
    private var used = 0
    var preallocNs = 0L; private set
    var readNs = 0L; private set
    var writeNs = 0L; private set
    var readBytes = 0L; private set
    var writeBytes = 0L; private set

    private fun tile(x: Int, y: Int): Int {
        val a = x / SIDE
        return a * width - a * (a - 1) / 2 + y / SIDE - a
    }

    private fun bringForward(k: Int) {
        if (k == head) return
        if (prev[k] >= 0) next[prev[k]] = next[k]
        if (next[k] >= 0) prev[next[k]] = prev[k]
        if (tail == k) tail = prev[k]
        prev[k] = -1
        next[k] = head
        if (head >= 0) prev[head] = k
        head = k
        if (tail == -1) tail = k
    }

    private fun index(key: Int): Int {
        val existing = slots[key]
        if (existing >= 0) { bringForward(existing); return existing }
        cancel()
        val k = if (used < limit) used++ else tail
        val page = buffers[k]
        val previous = keys[k]
        if (previous >= 0) {
            if (dirty[k]) {
                page.clear()
                var pos = previous.toLong() * PAGE
                val t = System.nanoTime()
                while (page.hasRemaining()) {
                    val n = channel.write(page, pos)
                    check(n > 0) { "Short write to exact Ward scratch." }
                    pos += n
                }
                writeNs += System.nanoTime() - t
                writeBytes += PAGE
                stored[previous] = true
            }
            slots[previous] = -1
        }
        page.clear()
        if (stored[key]) {
            var pos = key.toLong() * PAGE
            val t = System.nanoTime()
            while (page.hasRemaining()) {
                val n = channel.read(page, pos)
                check(n > 0) { "Short read from exact Ward scratch." }
                pos += n
            }
            readNs += System.nanoTime() - t
            readBytes += PAGE
        } else page.put(zeroPage)
        keys[k] = key
        slots[key] = k
        dirty[k] = false
        bringForward(k)
        return k
    }

    fun get(a: Int, b: Int): Double {
        val x = minOf(a,b); val y = maxOf(a,b)
        return buffers[index(tile(x,y))].getDouble(8 * ((x % SIDE) * SIDE + y % SIDE))
    }
    fun put(a: Int, b: Int, value: Double) {
        val x = minOf(a,b); val y = maxOf(a,b)
        val k = index(tile(x,y))
        buffers[k].putDouble(8 * ((x % SIDE) * SIDE + y % SIDE), value)
        dirty[k] = true
    }
    override fun close() {
        try { channel.close() } finally { Files.deleteIfExists(file.toPath()) }
    }
}
