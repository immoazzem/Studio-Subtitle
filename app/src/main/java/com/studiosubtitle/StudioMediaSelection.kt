package com.studiosubtitle

import java.security.MessageDigest
import java.util.concurrent.CancellationException

/** QA candidate selection/history policy. Does not migrate, merge or delete records. */
internal object StudioMediaSelection {
    data class Ref(val id: String, val uri: String, val track: Int, val mode: String, val key: String)
    data class Selection(val ref: Ref, val warning: String?)
    data class Access(val liveAllowed: Boolean, val warning: String?)
    data class ReadProgress(val label: String, val fraction: Float?)

    private val hex = Regex("[0-9a-f]{64}")
    private const val archiveNotice = "The original media could not be verified; live playback and transcription are disabled. Your saved subtitles, raw/English tracks and recovery audio remain available."
    private const val separatedNotice = "Older project kept separately because its source cannot be verified. Open it from Recent projects to access its saved tracks and recovery audio."

    fun id(key: String, track: Int, mode: String): String =
        MessageDigest.getInstance("SHA-256").digest((key + ":" + track + ":" + mode).toByteArray())
            .joinToString("") { "%02x".format(it) }

    /** Null means a legacy weak ID or malformed key. Never reinterpret it as strong. */
    fun kind(uri: String, key: String): StudioMediaIdentity.Kind? {
        val strongPrefix = "studio-media-v2:sha256-full|" + uri.length + ":" + uri + "|"
        if (key.startsWith(strongPrefix)) {
            val pieces = key.removePrefix(strongPrefix).split('|')
            return StudioMediaIdentity.Kind.STRONG_FULL.takeIf {
                pieces.size == 2 && (pieces[0].toLongOrNull() ?: -1L) >= 0L && hex.matches(pieces[1])
            }
        }
        if (!key.startsWith(uri + "|")) return null
        val parts = key.removePrefix(uri + "|").split('|')
        return StudioMediaIdentity.Kind.LEGACY_METADATA.takeIf {
            parts.size == 3 && StudioMediaIdentity.hasUsableModified(parts[1]) && hex.matches(parts[2])
        }
    }

    /** The sole publication callback receives only a version-qualified exact ref. */
    fun select(uri: String, track: Int, mode: String, identity: StudioMediaIdentity.Result,
        existing: List<Ref>, checkCancelled: () -> Unit, write: (Ref) -> Unit): Selection {
        check(kind(uri, identity.key) == identity.kind) { "Cannot publish an unverified media identity." }
        val ref = Ref(id(identity.key, track, mode), uri, track, mode, identity.key)
        check(existing.none { it.id == ref.id && it != ref }) { "Existing project identity disagrees; no project was changed." }
        val hasWeak = existing.any {
            it.uri == uri && it.track == track && it.mode == mode && kind(it.uri, it.key) == null
        }
        checkCancelled()
        write(ref)
        return Selection(ref, separatedNotice.takeIf { identity.kind == StudioMediaIdentity.Kind.STRONG_FULL && hasWeak })
    }

    fun hasReusableCues(ref: Ref, checkCancelled: () -> Unit, hasCues: (String) -> Boolean): Boolean {
        check(kind(ref.uri, ref.key) != null && ref.id == id(ref.key, ref.track, ref.mode)) { "Unverified project cannot reuse cues." }
        checkCancelled()
        val saved = hasCues(ref.id)
        checkCancelled()
        return saved
    }

    /** Weak history never opens live media. Exact strong history explicitly asks for full verification. */
    fun history(ref: Ref, checkCancelled: () -> Unit, verify: (StudioMediaIdentity.Kind) -> StudioMediaIdentity.Result): Access {
        checkCancelled()
        val expected = kind(ref.uri, ref.key) ?: return Access(false, archiveNotice)
        if (ref.id != id(ref.key, ref.track, ref.mode)) return Access(false, archiveNotice)
        val current = try { verify(expected) } catch (c: CancellationException) { throw c }
        catch (_: Exception) { checkCancelled(); return Access(false, archiveNotice) }
        checkCancelled()
        return if (current.kind == expected && current.key == ref.key) Access(true, null) else Access(false, archiveNotice)
    }

    fun progress(bytes: Long, total: Long?): ReadProgress =
        ReadProgress("Verifying media identity · " + (bytes / (1024 * 1024)) + " MiB",
            total?.takeIf { it > 0L }?.let { (bytes.toDouble() / it.toDouble()).coerceIn(0.0, 1.0).toFloat() })
}
