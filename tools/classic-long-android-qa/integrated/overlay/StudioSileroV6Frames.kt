package com.studiosubtitle

/** Input preparation for the pinned Faster-Whisper Silero v6 16 kHz ONNX, not a detector. */
internal object StudioSileroV6Frames {
    const val frame = 512
    const val context = 64
    const val stride = frame + context

    fun visit(
        sampleCount: Long,
        read: (Long, Int) -> FloatArray,
        rowsPerBatch: Int = 256,
        checkCancelled: () -> Unit = {},
        consume: (firstFrame: Long, rows: Int, input: FloatArray) -> Unit,
    ) {
        require(sampleCount in 0..Long.MAX_VALUE / 2 && rowsPerBatch in 1..512)
        checkCancelled()
        // Pinned np.pad intentionally adds a full last frame on an aligned clip.
        val frameCount = sampleCount / frame + 1
        val history = FloatArray(context)
        var index = 0L
        while (index < frameCount) {
            checkCancelled()
            val rows = minOf(rowsPerBatch.toLong(), frameCount - index).toInt()
            val start = index * frame
            val count = minOf(sampleCount - start, rows.toLong() * frame).toInt()
            val pcm = if (count == 0) FloatArray(0) else read(start, count)
            check(pcm.size == count) { "Incomplete Silero PCM read." }
            val batch = FloatArray(rows * stride)
            for (row in 0 until rows) {
                checkCancelled()
                val base = row * stride
                val source = row * frame
                history.copyInto(batch, base)
                val final = index + row == frameCount - 1
                // Upstream assigns zero to context[-1], a view into the last audio row.
                // This also zeros up to 63 real samples if its unpadded length exceeds 448.
                val copied = minOf(if (final) frame - context else frame, maxOf(0, count - source))
                for (i in 0 until minOf(frame, maxOf(0, count - source))) {
                    val value = pcm[source + i]
                    require(value.isFinite() && value in -1f..1f) { "Expected normalized Silero PCM." }
                    if (i < copied) batch[base + context + i] = value
                }
                batch.copyInto(history, 0, base + stride - context, base + stride)
            }
            checkCancelled()
            consume(index, rows, batch)
            index += rows
        }
        checkCancelled()
    }
}
