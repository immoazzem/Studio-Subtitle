package com.studiosubtitle

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import kotlin.math.roundToLong
import kotlinx.coroutines.CancellationException

/**
 * Actual Android decode recipes: the three upstream CrispASR Whisper-family rows
 * have the same FireRed defaults and token/sentence timing. Their model files
 * differ. Do not map classic desktop 'Balanced' etc. to these.
 */
enum class NativeRecipe(val upstreamId: String, val modelLabel: String, internal val modelFiles: Set<String>) {
    WhisperTurbo("whisper-turbo-crispasr", "Whisper Large v3 Turbo", setOf(
        "ggml-large-v3-turbo.bin", "ggml-large-v3-turbo-q8_0.bin", "whisper-turbo-q8.bin",
    )),
    WhisperLarge("whisper-large-crispasr", "Whisper Large", setOf(
        "ggml-large-v2.bin", "ggml-large-v2-q8_0.bin",
        "ggml-large-v3.bin", "ggml-large-v3-q5_0.bin",
    )),
    Kotoba("kotoba-crispasr", "Kotoba Whisper v2.0", setOf(
        "ggml-kotoba-whisper-v2.0.bin", "ggml-kotoba-whisper-v2.0-q5_0.bin",
    )),
    AnimeWhisper("anime-whisper", "Anime-Whisper", setOf(
        "ggml-anime-whisper-q5_0.bin",
    )),
    ChronosAnime("chronos-anime-whisper", "ChronosJAV · Anime-Whisper", setOf("ggml-anime-whisper-q5_0.bin")),
    ChronosQwen("chronos-qwen3", "ChronosJAV · Qwen3-ASR", setOf("qwen3-asr-1.7b-q4_k.gguf"));

    val isChronos: Boolean get() = this == ChronosAnime || this == ChronosQwen
}

/** FireRed probability and duration presets from WhisperJAV v1.10.4. */
enum class NativeSensitivity(internal val threshold: Float, internal val minSpeechSec: Float, internal val minSilenceSec: Float) {
    Conservative(.5f, .25f, .25f),
    Balanced(.4f, .20f, .20f),
    Aggressive(.3f, .15f, .15f),
}

/**
 * CPU implementation of three CrispASR Whisper-family recipes and a separate
 * experimental Anime-Whisper generator. All use native FireRed DFSMN; the Anime
 * preview uses this as a fallback for ChronosJAV's default WhisperSeg/TEN.
 * Fixed analysis windows replace Python semantic scenes, so this is not parity.
 */
enum class NativeSpeechPhase { DETECT, LOAD_MODEL, RECOGNIZE, ALIGN, WHISPER_TIMING }

fun interface NativeDecodeControl {
    fun update(percent: Int): Boolean
}

object NativeAsr {
    private const val RATE = 16_000
    private const val CORE_WINDOW = 24 * RATE
    private const val CONTEXT = RATE
    private val loadNative by lazy { System.loadLibrary("studiosubtitle_jni") }
    const val VAD_FILENAME = "firered-vad.gguf"

    internal suspend fun transcribe(
        wav: File,
        model: File,
        progress: (Float?) -> Unit,
        checkCancelled: () -> Unit,
        recipe: NativeRecipe = NativeRecipe.WhisperTurbo,
        sensitivity: NativeSensitivity = NativeSensitivity.Balanced,
        onRawCues: ((List<Cue>) -> Unit)? = null,
        onPhase: ((NativeSpeechPhase, Float?) -> Unit)? = null,
        onUnit: ((NativeSpeechPhase, Int, Int) -> Unit)? = null,
        chronosDropNonverbal: Boolean = true,
        alignerModel: File? = null,
        onAlignment: ((aligned: Int, total: Int) -> Unit)? = null,
        onRecognized: ((List<Cue>) -> Unit)? = null,
        whisperSegModel: File? = null,
        whisperSegRanges: List<SampleSpan>? = null,
        timerModel: File? = null,
        onWhisperTiming: ((moved: Int, failed: Int, total: Int) -> Unit)? = null,
        canLoadWhisperTimer: () -> Boolean = { true },
    ): List<Cue> {
        require(model.name in recipe.modelFiles) { "The selected model does not belong to ${recipe.modelLabel}." }
        require(model.isFile && model.length() > 0) { "Download the ${recipe.modelLabel} model first." }
        val vadModel = File(model.parentFile, VAD_FILENAME)
        if (whisperSegModel == null) {
            require(vadModel.isFile && vadModel.length() > 0) { "Download the FireRed speech detector first." }
        } else {
            val expected = StudioModels.whisperSeg
            require(recipe.isChronos && whisperSegModel.name == expected.name &&
                whisperSegModel.isFile && whisperSegModel.length() == expected.bytes) { "Download the WhisperSeg speech detector first." }
        }
        if (alignerModel != null) {
            require(recipe.isChronos) { "Japanese alignment is supported only for ChronosJAV." }
            val expected = StudioModels.japaneseAligner
            require(alignerModel.name == expected.name && alignerModel.isFile && alignerModel.length() == expected.bytes) {
                "Download the Japanese timing model first."
            }
        }
        if (timerModel != null) {
            require(recipe.isChronos) { "Whisper timing is supported only for ChronosJAV." }
            val expected = StudioModels.whisperTimer
            require(timerModel.name == expected.name && timerModel.isFile && timerModel.length() == expected.bytes) {
                "Download the Whisper Small timing model first."
            }
        }
        val count = StudioMedia.wavSampleCount(wav)
        if (count < RATE / 5) {
            onRawCues?.invoke(emptyList())
            return emptyList()
        }
        checkCancelled()
        loadNative

        progress(null)
        onPhase?.invoke(NativeSpeechPhase.DETECT, null)
        require(whisperSegRanges == null || whisperSegModel != null)
        val whisperSegments = whisperSegModel?.let { detector ->
            ChronosWhisperSeg.detectRanges(wav, detector, count, whisperSegRanges ?: listOf(SampleSpan(0, count)),
                recipe, sensitivity, checkCancelled) { index, total, fraction ->
                onUnit?.invoke(NativeSpeechPhase.DETECT, index, total)
                progress(fraction?.times(0.2f))
                onPhase?.invoke(NativeSpeechPhase.DETECT, fraction)
            }
        }
        val raw = mutableListOf<SampleSpan>()
        val chronosProb = if (whisperSegments == null && recipe.isChronos)
            FloatArray(((count - 400).coerceAtLeast(0) / 160 + 1).toInt()) else null
        if (whisperSegments == null) {
            val detectorControl = NativeDecodeControl {
                try { checkCancelled(); false } catch (_: CancellationException) { true }
            }
            val vad = openVad(vadModel.absolutePath)
            try {
                var from = 0L
                val windows = ((count - 1) / CORE_WINDOW + 1).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                while (from < count) {
                    onUnit?.invoke(NativeSpeechPhase.DETECT, (from / CORE_WINDOW).toInt() + 1, windows)
                    checkCancelled()
                    val until = minOf(from + CORE_WINDOW, count)
                    val contextFrom = maxOf(0L, from - CONTEXT)
                    val contextUntil = minOf(count, until + CONTEXT)
                    val audio = StudioMedia.readWavWindow(wav, contextFrom, (contextUntil - contextFrom).toInt())
                    if (chronosProb != null) {
                        // Core ranges do not overlap; only the model's input does.
                        val windowProb = chronosVadProbabilities(vad, audio, detectorControl)
                            ?: throw CancellationException("Speech detection stopped.")
                        checkCancelled()
                        val offset = ((from - contextFrom) / 160).toInt()
                        val first = (from / 160).toInt()
                        val n = minOf(((until - from + 159) / 160).toInt(), chronosProb.size - first, windowProb.size - offset)
                        if (n > 0) windowProb.copyInto(chronosProb, first, offset, offset + n)
                    } else {
                        val found = detectWithSettings(vad, audio, sensitivity.threshold, sensitivity.minSpeechSec,
                            sensitivity.minSilenceSec, detectorControl) ?: throw CancellationException("Speech detection stopped.")
                        checkCancelled()
                        var i = 0
                        while (i + 1 < found.size) {
                            val a = found[i++]
                            val b = found[i++]
                            if (!a.isFinite() || !b.isFinite()) continue
                            val start = maxOf(from, contextFrom + (a * RATE).roundToLong())
                            val end = minOf(until, contextFrom + (b * RATE).roundToLong())
                            if (end > start) raw += SampleSpan(start, end)
                        }
                    }
                    from = until
                    progress((0.2 * from / count).toFloat())
                    onPhase?.invoke(NativeSpeechPhase.DETECT, from.toFloat() / count)
                }
            } finally {
                closeVad(vad)
            }

        }

        val isAnime = recipe == NativeRecipe.AnimeWhisper || recipe == NativeRecipe.ChronosAnime
        val isQwen = recipe == NativeRecipe.ChronosQwen
        val groups = whisperSegments?.map { it.audio } ?: if (chronosProb != null) ChronosVad.groups(chronosProb, count,
            if (isQwen) ChronosVad.Generator.QWEN else ChronosVad.Generator.ANIME,
            when (sensitivity) {
                NativeSensitivity.Conservative -> ChronosVad.Sensitivity.CONSERVATIVE
                NativeSensitivity.Balanced -> ChronosVad.Sensitivity.BALANCED
                NativeSensitivity.Aggressive -> ChronosVad.Sensitivity.AGGRESSIVE
            }) else makeSpeechGroups(raw, count, if (isAnime) animeFireRedGrouping(sensitivity) else TURBO_GROUPING)
        if (groups.isEmpty()) {
            onRawCues?.invoke(emptyList())
            progress(1f)
            return emptyList()
        }
        checkCancelled()
        onPhase?.invoke(NativeSpeechPhase.LOAD_MODEL, null)
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 6)
        val session = when {
            isAnime -> openAnime(model.absolutePath)
            isQwen -> openChronosQwen(model.absolutePath, threads)
            else -> openWhisper(model.absolutePath, threads)
        }
        val cues = mutableListOf<Cue>()
        val timerSpans = if (timerModel != null) mutableListOf<SampleSpan>() else null
        val rawCues = if (onRawCues != null || onRecognized != null) mutableListOf<Cue>() else null
        try {
            onPhase?.invoke(NativeSpeechPhase.RECOGNIZE, null)
            for ((i, group) in groups.withIndex()) {
                checkCancelled()
                onUnit?.invoke(NativeSpeechPhase.RECOGNIZE, i + 1, groups.size)
                val audio = StudioMedia.readWavWindow(wav, group.start, (group.end - group.start).toInt())
                val rawBefore = rawCues?.size ?: 0
                val cueBefore = cues.size
                val displayStartMs = (whisperSegments?.get(i)?.displayStart ?: group.start) / 16
                if (isAnime) {
                    // ChronosJAV prepends silence for the text model only. Do not
                    // include these 200 ms in the cue's audio timeline.
                    val input = FloatArray(audio.size + RATE / 5)
                    audio.copyInto(input, RATE / 5)
                    val bytes = decodeAnime(session, input, threads, NativeDecodeControl { percent ->
                        try { checkCancelled() } catch (_: CancellationException) { return@NativeDecodeControl true }
                        if (percent in 1..99) onPhase?.invoke(NativeSpeechPhase.RECOGNIZE, (i + percent / 100f) / groups.size)
                        false
                    })
                    checkCancelled()
                    val text = bytes.toString(Charsets.UTF_8)
                    if (text.isNotBlank() && group.end / 16 > group.start / 16) {
                        rawCues?.add(Cue(group.start / 16, group.end / 16, text))
                    }
                    val cleaned = if (recipe.isChronos) cleanChronosAnime(text, chronosDropNonverbal) else text
                    animeCue(cleaned, if (displayStartMs < group.end / 16) displayStartMs else group.start / 16, group.end / 16)?.let(cues::add)
                } else if (isQwen) {
                    val text = decodeChronosQwen(session, audio).toString(Charsets.UTF_8)
                    checkCancelled()
                    if (text.isNotBlank() && group.end / 16 > group.start / 16)
                        rawCues?.add(Cue(group.start / 16, group.end / 16, text))
                    if (!chronosDropNonverbal || !shouldDropChronosNonverbal(text))
                        animeCue(text, group.start / 16, group.end / 16)?.let(cues::add)
                } else {
                    val bytes = decode(session, audio, NativeDecodeControl {
                        try { checkCancelled(); false } catch (_: CancellationException) { true }
                    })
                    // A native abort returns no cue payload. Re-throw the job cancellation
                    // before parsing it, and let the session/verified-input finally blocks close.
                    checkCancelled()
                    cues += nativeCues(bytes, group.start / 16, group.end / 16, rawCues)
                }
                if (cues.size > cueBefore) timerSpans?.add(group)
                if (rawCues != null && rawCues.size > rawBefore) {
                    onRecognized?.invoke(rawCues.subList(rawBefore, rawCues.size).toList())
                }
                progress(.2f + (if (alignerModel == null && timerModel == null) .8f else .6f) * (i + 1) / groups.size)
                onPhase?.invoke(NativeSpeechPhase.RECOGNIZE, (i + 1f) / groups.size)
            }
        } finally {
            when {
                isAnime -> closeAnime(session)
                isQwen -> closeChronosQwen(session)
                else -> closeWhisper(session)
            }
        }
        if (rawCues != null) onRawCues?.invoke(rawCues)
        // ASR is already closed: avoid keeping both model working sets in RAM.
        val combined = alignerModel != null && timerModel != null
        val alignedFrames = if (combined) HashMap<Int, List<ChronosAlignedText.Unit>>() else null
        var alignmentBudget = 120_000 // Bound retained per-character metadata while models load sequentially.
        if (alignerModel != null && cues.isNotEmpty()) {
            var aligned = 0
            onPhase?.invoke(NativeSpeechPhase.ALIGN, null)
            try {
                for (i in cues.indices) {
                    checkCancelled()
                    val raw = cues[i]
                    onUnit?.invoke(NativeSpeechPhase.ALIGN, i + 1, cues.size)
                    if (alignedFrames == null) {
                        // Preserve the existing standalone forced-alignment route.
                        val audio = StudioMedia.readWavWindow(wav, raw.startMs * 16, ((raw.endMs - raw.startMs) * 16).toInt())
                        val payload = nativeAlignJapanese(alignerModel.absolutePath, audio, raw.text.toByteArray(Charsets.UTF_8), threads)
                        checkCancelled()
                        if (payload != null) {
                            val timed = ChronosAlignment.apply(raw, payload)
                            if (timed.aligned) { cues[i] = timed.cue; aligned++ }
                        }
                    } else {
                        val span = checkNotNull(timerSpans)[i]
                        val size = span.end - span.start
                        if (alignmentBudget > 0 && size in (RATE / 5L)..(RATE * 30L)) {
                            val audio = StudioMedia.readWavWindow(wav, span.start, size.toInt())
                            val payload = try {
                                nativeAlignJapanese(alignerModel.absolutePath, audio, raw.text.toByteArray(Charsets.UTF_8), threads)
                            } catch (_: IllegalStateException) { null }
                            checkCancelled()
                            if (payload != null) {
                                val units = ChronosAlignment.prepareCombined(raw, span, payload)
                                if (units.isNotEmpty() && units.size <= alignmentBudget) {
                                    alignedFrames[i] = units
                                    alignmentBudget -= units.size
                                    aligned++
                                }
                            }
                        }
                    }
                    val fraction = (i + 1f) / cues.size
                    progress(.8f + .2f * fraction)
                    onPhase?.invoke(NativeSpeechPhase.ALIGN, fraction)
                }
            } finally {
                nativeClearJapaneseAlignerCache()
            }
            onAlignment?.invoke(aligned, cues.size)
        }
        if (timerModel != null && timerSpans != null && cues.isNotEmpty()) {
            checkCancelled()
            onPhase?.invoke(NativeSpeechPhase.WHISPER_TIMING, null)
            check(timerSpans.size == cues.size) { "Whisper timing lost a speech-group mapping." }
            var moved = 0
            var failed = 0
            val result = if (combined) ArrayList<Cue>(cues.size) else null
            val timer = try {
                if (canLoadWhisperTimer()) openWhisperTimer(timerModel.absolutePath) else 0L
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: IllegalStateException) {
                0L
            }
            if (timer != 0L) {
                try {
                    for (i in cues.indices) {
                        checkCancelled()
                        onUnit?.invoke(NativeSpeechPhase.WHISPER_TIMING, i + 1, cues.size)
                        val span = timerSpans[i]
                        val payload = try {
                            val size = span.end - span.start
                            when {
                                size < RATE / 5L -> null // Upstream skips frames too short for DTW.
                                size > RATE * 30L -> { failed++; null }
                                else -> {
                                    val audio = StudioMedia.readWavWindow(wav, span.start, size.toInt())
                                    decodeWhisperTimer(timer, audio, threads, NativeDecodeControl {
                                        try { checkCancelled(); false } catch (_: CancellationException) { true }
                                    })
                                }
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: IllegalStateException) {
                            failed++
                            null
                        }
                        checkCancelled()
                        val cue = cues[i]
                        if (result != null) {
                            val timed = ChronosCombinedTiming.apply(cue, span, alignedFrames?.remove(i).orEmpty(),
                                payload, chronosDropNonverbal)
                            result.addAll(timed)
                            if (timed.size != 1 || timed.first().startMs != cue.startMs) moved++
                        } else {
                            val timed = ChronosWhisperTiming.apply(cue, span, payload)
                            if (cue.startMs != timed.startMs) { cues[i] = timed; moved++ }
                        }
                        val fraction = (i + 1f) / cues.size
                        progress(.8f + .2f * fraction)
                        onPhase?.invoke(NativeSpeechPhase.WHISPER_TIMING, fraction)
                    }
                } finally {
                    closeWhisperTimer(timer)
                }
            } else {
                failed = cues.size
                if (result != null) for (i in cues.indices) {
                    checkCancelled()
                    result.addAll(ChronosCombinedTiming.apply(cues[i], timerSpans[i],
                        alignedFrames?.remove(i).orEmpty(), null, chronosDropNonverbal))
                }
            }
            onWhisperTiming?.invoke(moved, failed, cues.size)
            if (result != null) { cues.clear(); cues.addAll(result) }
        }
        progress(1f)
        // Keep ChronosJAV groups with regrouping off. Default timing stays VAD-only.
        return if (whisperSegRanges != null) StudioSemanticCueOverlap.resolve(cues).cues
            else if (recipe.isChronos) cues else {
                val cleaned = crispOrdinaryDisplayContent(recipe, cues, checkCancelled)
                cleanupCues(crispOrdinaryNonverbal(recipe, cleaned, checkCancelled))
            }
    }

    private external fun nativeAlignJapanese(path: String, pcm: FloatArray, transcriptUtf8: ByteArray, threads: Int): ByteArray?
    private external fun nativeClearJapaneseAlignerCache()
    private external fun openWhisperTimer(path: String): Long
    private external fun closeWhisperTimer(handle: Long)
    private external fun decodeWhisperTimer(handle: Long, audio: FloatArray, threads: Int, control: NativeDecodeControl?): ByteArray
    private external fun openWhisper(path: String, threads: Int): Long
    private external fun closeWhisper(handle: Long)
    private external fun decode(handle: Long, audio: FloatArray, control: NativeDecodeControl): ByteArray
    private external fun openAnime(path: String): Long
    private external fun closeAnime(handle: Long)
    private external fun decodeAnime(handle: Long, audio: FloatArray, threads: Int, control: NativeDecodeControl?): ByteArray
    private external fun openChronosQwen(path: String, threads: Int): Long
    private external fun decodeChronosQwen(handle: Long, audio: FloatArray): ByteArray
    private external fun closeChronosQwen(handle: Long)
    // A native interruption is null. A successful window, including silence, returns an array.
    private external fun chronosVadProbabilities(handle: Long, audio: FloatArray, control: NativeDecodeControl): FloatArray?
    private external fun openVad(path: String): Long
    private external fun closeVad(handle: Long)
    private external fun detectWithSettings(
        handle: Long, audio: FloatArray, threshold: Float, minSpeechSec: Float, minSilenceSec: Float,
        control: NativeDecodeControl,
    ): FloatArray?
}

internal data class SampleSpan(val start: Long, val end: Long)

/** Sample units at 16 kHz. */
internal data class SpeechGrouping(val maxGroup: Long, val gap: Long, val startPad: Long, val endPad: Long)
private val TURBO_GROUPING = SpeechGrouping(48000L, 4800L, 1600L, 1600L)

/** Upstream anime_whisper_group_defaults("firered-vad", sensitivity), not the WhisperSeg values. */
internal fun animeFireRedGrouping(sensitivity: NativeSensitivity): SpeechGrouping = when (sensitivity) {
    NativeSensitivity.Conservative -> SpeechGrouping(112000L, 16000L, 800L, 4000L)
    NativeSensitivity.Balanced -> SpeechGrouping(96000L, 16000L, 800L, 2400L)
    NativeSensitivity.Aggressive -> SpeechGrouping(80000L, 16000L, 800L, 1600L)
}

/** ChronosJAV vad_only: assign the generator's text to its VAD group, not guessed token times. */
internal fun animeCue(text: String, startMs: Long, endMs: Long): Cue? =
    if (endMs <= startMs || text.isBlank()) null else Cue(startMs, endMs, text.trim())

internal fun makeSpeechGroups(
    spans: List<SampleSpan>, total: Long, grouping: SpeechGrouping = TURBO_GROUPING,
): List<SampleSpan> {
    if (spans.isEmpty()) return emptyList()
    val sorted = spans.sortedBy { it.start }
    val joined = mutableListOf<SampleSpan>()
    for (span in sorted) {
        val a = span.start.coerceIn(0L, total)
        val b = span.end.coerceIn(a, total)
        if (b <= a) continue
        val last = joined.lastOrNull()
        if (last != null && a <= last.end) joined[joined.lastIndex] = SampleSpan(last.start, maxOf(last.end, b))
        else joined += SampleSpan(a, b)
    }
    val output = mutableListOf<SampleSpan>()
    val maxGroup = grouping.maxGroup
    val minGroup = 3200L
    for ((i, span) in joined.withIndex()) {
        val first = maxOf(0L, span.start - grouping.startPad, joined.getOrNull(i - 1)?.let { (it.end + span.start) / 2 } ?: 0L)
        val last = minOf(total, span.end + grouping.endPad, joined.getOrNull(i + 1)?.let { (span.end + it.start) / 2 } ?: total)
        var start = first
        while (start < last) {
            var end = minOf(last, start + maxGroup)
            if (last - end in 1L until minGroup) end = last - minGroup
            val prior = output.lastOrNull()
            if (prior != null && start - prior.end <= grouping.gap && end - prior.start <= maxGroup) {
                output[output.lastIndex] = SampleSpan(prior.start, end)
            } else if (end - start >= minGroup) {
                output += SampleSpan(start, end)
            }
            start = end
        }
    }
    return output
}

private data class Record(val start: Long, val end: Long, val text: ByteArray)

private fun ByteBuffer.record(): Record {
    val start = long
    val end = long
    val size = int
    require(size >= 0 && size <= remaining()) { "Invalid transcription payload." }
    return Record(start, end, ByteArray(size).also { get(it) })
}

/** JNI transports bytes, not strings. Native BPE can split one Japanese glyph across tokens. */
private fun unpackTokens(records: List<Record>): List<CrispTimedText> {
    val decoder = Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPLACE).onUnmappableCharacter(CodingErrorAction.REPLACE)
    val result = mutableListOf<CrispTimedText>()
    var carry = byteArrayOf()
    var holdFrom = 0L
    for (r in records) {
        val input = ByteBuffer.wrap(carry + r.text)
        val chars = CharBuffer.allocate(input.remaining() + 1)
        decoder.decode(input, chars, false)
        chars.flip()
        if (chars.hasRemaining()) result += CrispTimedText(if (carry.isEmpty()) r.start else holdFrom, r.end, chars.toString())
        val priorCarry = carry.isNotEmpty()
        carry = ByteArray(input.remaining()).also { input.get(it) }
        if (carry.isNotEmpty() && (!priorCarry || chars.hasRemaining())) holdFrom = r.end
    }
    if (carry.isNotEmpty()) result += CrispTimedText(holdFrom, holdFrom, carry.toString(Charsets.UTF_8))
    return result
}

internal fun nativeCues(blob: ByteArray, groupStartMs: Long, groupEndMs: Long, rawCues: MutableList<Cue>? = null): List<Cue> {
    val b = ByteBuffer.wrap(blob).order(ByteOrder.LITTLE_ENDIAN)
    val duration = groupEndMs - groupStartMs
    if (duration <= 0) return emptyList()
    val assembler = StudioCrispSpokenLines(groupStartMs, groupEndMs)
    val n = b.int
    require(n in 0..(b.remaining() / 24)) { "Invalid segment count." }
    repeat(n) {
        val segment = b.record()
        val tokenCount = b.int
        require(tokenCount in 0..(b.remaining() / 20)) { "Invalid token count." }
        val tokens = List(tokenCount) { b.record() }
        val original = segment.text.toString(Charsets.UTF_8)
        if (rawCues != null && original.isNotBlank()) {
            val start = (segment.start.coerceIn(0L, duration / 10) * 10).coerceAtMost(duration - 1)
            val end = if (segment.end > segment.start) {
                (segment.end.coerceIn(0L, duration / 10) * 10).coerceIn(start + 1, duration)
            } else duration
            rawCues += Cue(groupStartMs + start, groupStartMs + end, original)
        }
        assembler.addSegment(CrispTimedText(segment.start, segment.end, original), unpackTokens(tokens))
    }
    require(!b.hasRemaining()) { "Trailing bytes in transcription payload." }
    return assembler.cues()
}

/** Post-stitch duplicate stage only; never rewrite the early raw segment or live-preview records. */
internal fun crispSequentialDuplicates(recipe: NativeRecipe, input: List<Cue>): List<Cue> = when (recipe) {
    NativeRecipe.WhisperTurbo, NativeRecipe.WhisperLarge, NativeRecipe.Kotoba ->
        ClassicCleanupStages.mergeSequentialDuplicates(input, Cue::startMs, Cue::endMs, Cue::text) { first, last ->
            first.copy(endMs = last.endMs)
        }
    NativeRecipe.AnimeWhisper, NativeRecipe.ChronosAnime, NativeRecipe.ChronosQwen -> input
}

/**
 * WhisperJAV crispasr/cleanup.py applies repetition to already-merged display cues, not the
 * recognizer segments. If nothing matched, the original cue and text survive verbatim. No
 * strict hallucination lists, Classic timing gates or standalone interjection filters here.
 */
internal fun crispOrdinaryDisplayContent(recipe: NativeRecipe, input: List<Cue>,
                                        checkpoint: () -> Unit = {}): List<Cue> = when (recipe) {
    NativeRecipe.WhisperTurbo, NativeRecipe.WhisperLarge, NativeRecipe.Kotoba ->
        crispSequentialDuplicates(recipe, input).mapNotNull { cue ->
            checkpoint()
            val result = ClassicCuratedRepetition.cleanOrdinary(cue.text, checkpoint)
            when {
                result.changes.isEmpty() -> cue
                !ClassicCleanupStages.hasLinguisticContent(result.text) -> null
                else -> cue.copy(text = result.text)
            }
        }
    NativeRecipe.AnimeWhisper, NativeRecipe.ChronosAnime, NativeRecipe.ChronosQwen -> input
}

/** Pinned strict NonverbalLineFilter, after repetition. Match the whole completed cue, never
 * a prefix, a sentence within it, or a live/model record. The existing Chronos predicate uses
 * the same ten tokens and literal punctuation set; its recipe-specific switch remains separate. */
internal fun crispOrdinaryNonverbal(recipe: NativeRecipe, input: List<Cue>,
                                    checkpoint: () -> Unit = {}): List<Cue> = when (recipe) {
    NativeRecipe.WhisperTurbo, NativeRecipe.WhisperLarge, NativeRecipe.Kotoba -> input.filterNot { cue ->
        checkpoint()
        shouldDropChronosNonverbal(cue.text)
    }
    NativeRecipe.AnimeWhisper, NativeRecipe.ChronosAnime, NativeRecipe.ChronosQwen -> input
}

/** Legacy symbol and overlap handling, also used by the separate Anime preview. */
private fun cleanupCues(input: List<Cue>): List<Cue> {
    val output = mutableListOf<Cue>()
    val noise = Regex("""^[\s\p{P}\p{S}]+$""")
    for (cue in input.sortedWith(compareBy<Cue> { it.startMs }.thenByDescending { it.endMs })) {
        if (cue.text.isBlank() || noise.matches(cue.text)) continue
        val last = output.lastOrNull()
        if (last != null && cue.startMs < last.endMs && cue.text == last.text) {
            output[output.lastIndex] = last.copy(endMs = maxOf(cue.endMs, last.endMs))
        } else if (last != null && cue.startMs < last.endMs && cue.endMs > last.endMs) {
            output += cue.copy(startMs = last.endMs)
        } else if (last == null || cue.startMs >= last.endMs) {
            output += cue
        } else if (cue.text != last.text) {
            // No safe retiming window for a fully nested independent line. Keep
            // the text rather than silently dropping it.
            output[output.lastIndex] = last.copy(text = last.text + "\n" + cue.text)
        }
    }
    return output
}
