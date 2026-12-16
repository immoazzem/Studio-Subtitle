package com.studiosubtitle

import java.io.File
import kotlin.math.sqrt


/**
 * Bounded global grouping for WhisperJAV Semantic 18d29a5. Consumes its
 * extracted rows, not PCM. Ward NN-chain, stable height order, strict cut.
 */
internal object StudioSemanticWard {
    const val MAX_POINTS = 3000
    private const val STEP = 15
    private const val WIDTH = 15

    data class Groups(val labels: IntArray, val boundaries: DoubleArray)

    fun group(rows: Array<DoubleArray>, times: DoubleArray, duration: Double, threshold: Double = 22.0,
              checkCancelled: () -> Unit = {}, cacheDir: File? = null): Groups {
        require(rows.isNotEmpty() && rows.all { it.size == times.size })
        require(duration >= 0 && duration.isFinite() && threshold >= 0 && threshold.isFinite())
        val n = if (times.isEmpty()) 0 else (times.size - 1) / STEP + 1
        require(n <= if (cacheDir == null) MAX_POINTS else WardTileCache.MAX_POINTS) {
            "This audio exceeds the exact Semantic limit. Split it or choose fixed windows."
        }
        require(times.indices.all { times[it].isFinite() && (it == 0 || times[it] >= times[it - 1]) })
        if (n <= 1) return Groups(IntArray(n), doubleArrayOf(0.0, duration))
        val data = Array(rows.size) { DoubleArray(n) }
        val scratch = DoubleArray(WIDTH)
        for ((d, row) in rows.withIndex()) {
            checkCancelled()
            require(row.all { it.isFinite() })
            for (p in 0 until n) {
                for (j in 0 until WIDTH) {
                    val idx = Math.floorMod((p * STEP + j - WIDTH / 2).toLong(), 2L * row.size)
                    scratch[j] = row[(if (idx < row.size) idx else 2L * row.size - 1 - idx).toInt()]
                }
                scratch.sort()
                data[d][p] = scratch[WIDTH / 2]
            }
            val mean = data[d].average()
            // Corrected two-pass variance matches the unweighted scaler.
            var sum = 0.0
            var deviationSum = 0.0
            for (x in data[d]) {
                val k = x - mean
                sum += k * k
                deviationSum += k
            }
            val variance = ((sum - deviationSum * deviationSum / n) / n).coerceAtLeast(0.0)
            val eps = Math.ulp(1.0)
            val drift = n * mean * eps
            val scale = if (variance <= n * eps * variance + drift * drift) 1.0 else sqrt(variance)
            for (p in 0 until n) data[d][p] = (data[d][p] - mean) / scale
        }
        val labels = if (n <= MAX_POINTS) ward(data, threshold, checkCancelled)
            else WardTileCache.open(checkNotNull(cacheDir), n, 32, checkCancelled).use { cache ->
                ward(data, threshold, checkCancelled, cache)
            }
        val cuts = mutableListOf(0.0)
        for (p in 1 until n) if (labels[p] != labels[p - 1]) cuts += times[p * STEP]
        cuts += duration
        return Groups(labels, cuts.toDoubleArray())
    }

    private data class Merge(val x: Int, val y: Int, val height: Double)

    // Input has standardized channels in rows. Kept internal for hard tie tests.
    internal fun ward(data: Array<DoubleArray>, threshold: Double, checkCancelled: () -> Unit = {},
                      cache: WardTileCache? = null): IntArray {
        val n = data.first().size
        require(n in 0..(if (cache != null) WardTileCache.MAX_POINTS else MAX_POINTS) && data.all { it.size == n })
        if (n < 2) return IntArray(n)
        val entries = n * (n - 1) / 2
        require(cache == null || cache.size == n)
        val dist = if (cache == null) DoubleArray(entries) else null
        fun index(a: Int, b: Int): Int {
            val i = minOf(a, b)
            val j = maxOf(a, b)
            return n * i - i * (i + 1) / 2 + j - i - 1
        }
        fun get(a: Int, b: Int): Double =
            if (cache == null) dist!![index(a,b)] else cache.get(a,b)
        fun set(a: Int, b: Int, value: Double) {
            if (cache == null) dist!![index(a,b)] = value else cache.put(a,b,value)
        }
        for (x in 0 until n - 1) {
            if (x % 16 == 0) checkCancelled()
            for (y in x + 1 until n) {
                var square = 0.0
                for (d in data.indices) {
                    val delta = data[d][x] - data[d][y]
                    square += delta * delta
                }
                set(x, y, sqrt(square))
            }
        }
        val size = IntArray(n) { 1 }
        val chain = IntArray(n)
        var len = 0
        val merges = ArrayList<Merge>(n - 1)
        repeat(n - 1) {
            checkCancelled()
            if (len == 0) chain[len++] = size.indexOfFirst { it > 0 }
            var x: Int
            var y: Int
            var height: Double
            while (true) {
                x = chain[len - 1]
                y = if (len > 1) chain[len - 2] else -1
                height = if (y >= 0) get(x, y) else Double.POSITIVE_INFINITY
                // Keeping the previous chain member on equal distances and
                // otherwise scanning live slots in order prevents tie cycles.
                for (i in 0 until n) {
                    if (i == x || size[i] == 0) continue
                    val candidate = get(x, i)
                    if (candidate < height) { height = candidate; y = i }
                }
                check(y >= 0 && height.isFinite()) { "Nonfinite Ward distance" }
                if (len > 1 && y == chain[len - 2]) break
                check(len < n)
                chain[len++] = y
            }
            len -= 2
            if (x > y) { val k = x; x = y; y = k }
            merges += Merge(x, y, height)
            val sx = size[x]
            val sy = size[y]
            size[x] = 0
            size[y] += sx
            for (i in 0 until n) {
                val si = size[i]
                if (si == 0 || i == y) continue
                val a = get(x, i)
                val b = get(y, i)
                val t = 1.0 / (sx + sy + si)
                set(y, i, sqrt(((si + sx) * t * a * a + (si + sy) * t * b * b -
                    si * t * height * height).coerceAtLeast(0.0)))
            }
        }
        // Stable sorting replays disjoint NN-chain discoveries at the same height
        // in discovery order. Merge a partition only below the distance cut.
        val parent = IntArray(n) { it }
        fun find(k: Int): Int {
            var a = k
            while (parent[a] != a) {
                parent[a] = parent[parent[a]]
                a = parent[a]
            }
            return a
        }
        for (merge in merges.sortedBy { it.height }) {
            if (merge.height >= threshold) break
            val a = find(merge.x); val b = find(merge.y)
            if (a != b) parent[maxOf(a, b)] = minOf(a, b)
        }
        return IntArray(n) { find(it) }
    }
}
