#include <jni.h>
#include <algorithm>
#include <atomic>
#include <chrono>
#include <mutex>
#include <cstdlib>
#include <cstring>
#include <memory>
#include <stdexcept>
#include <string>
#include <vector>

#include "crispasr.h"
#include "crispasr_session.h"
#include "firered_vad.h"

// ABI defined privately by the pinned CrispASR C API (crispasr_c_api.cpp).
struct crispasr_open_params_v1 {
    int abi_version, n_threads, use_gpu, verbosity, flash_attn, n_gpu_layers;
    int reserved[6];
};

namespace {
void fail(JNIEnv* e, const char* message) {
    if (e->ExceptionCheck()) return;
    jclass type = e->FindClass("java/lang/IllegalStateException");
    if (type) { e->ThrowNew(type, message); e->DeleteLocalRef(type); }
}

struct UTF {
    JNIEnv* e;
    jstring str;
    const char* ptr;
    UTF(JNIEnv* env, jstring text) : e(env), str(text), ptr(env->GetStringUTFChars(text, nullptr)) {}
    ~UTF() { if (ptr) e->ReleaseStringUTFChars(str, ptr); }
};

template<class T>
T* from_handle(jlong handle) { return reinterpret_cast<T*>(static_cast<intptr_t>(handle)); }

template<class T>
jlong to_handle(T* ptr) { return static_cast<jlong>(reinterpret_cast<intptr_t>(ptr)); }

void put(std::vector<jbyte>& out, uint64_t n, int bytes) {
    for (int i = 0; i < bytes; ++i) out.push_back(static_cast<jbyte>((n >> (i * 8)) & 0xff));
}

void record(std::vector<jbyte>& out, int64_t start, int64_t end, const char* text) {
    if (!text) text = "";
    const auto n = std::strlen(text);
    put(out, start, 8);
    put(out, end, 8);
    put(out, n, 4);
    for (size_t k = 0; k < n; ++k) out.push_back(static_cast<jbyte>(text[k]));
}

std::vector<float> samples(JNIEnv* env, jfloatArray input) {
    std::vector<float> out(static_cast<size_t>(env->GetArrayLength(input)));
    if (!out.empty()) env->GetFloatArrayRegion(input, 0, static_cast<jsize>(out.size()), out.data());
    return out;
}

// Lower-level Whisper callbacks are synchronous with whisper_full(), but its
// graph can run on native worker threads. Never share the caller JNIEnv.
struct DecodeControl {
    JNIEnv* owner; // Only the synchronous JNI caller releases the global reference.
    JavaVM* vm = nullptr;
    jobject target = nullptr;
    jmethodID method = nullptr;
    std::atomic<bool> cancelled{false};
    std::mutex mutex;
    std::chrono::steady_clock::time_point last_poll;

    ~DecodeControl() { if (target) owner->DeleteGlobalRef(target); }

    DecodeControl(JNIEnv* env, jobject callback) : owner(env) {
        if (!callback) return;
        if (env->GetJavaVM(&vm) != JNI_OK) {
            fail(env, "Could not initialize the native cancellation callback.");
            return;
        }
        jclass kind = env->GetObjectClass(callback);
        if (!kind) return;
        method = env->GetMethodID(kind, "update", "(I)Z");
        env->DeleteLocalRef(kind);
        if (method) target = env->NewGlobalRef(callback);
    }

    bool update(int percent) {
        if (!target) return false;
        if (cancelled.load(std::memory_order_relaxed)) return true;
        std::lock_guard<std::mutex> lock(mutex);
        if (cancelled.load(std::memory_order_relaxed)) return true;
        const auto now = std::chrono::steady_clock::now();
        if (percent < 0 && now - last_poll < std::chrono::milliseconds(80)) return false;
        last_poll = now;
        JNIEnv* env = nullptr;
        const auto status = vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6);
        bool attached = false;
        if (status == JNI_EDETACHED) {
#ifdef __ANDROID__
            attached = vm->AttachCurrentThread(&env, nullptr) == JNI_OK;
#else
            attached = vm->AttachCurrentThread(reinterpret_cast<void**>(&env), nullptr) == JNI_OK;
#endif
            if (!attached) return false;  // A later call from the owner can still poll.
        } else if (status != JNI_OK) {
            return false;
        }
        bool stop = env->CallBooleanMethod(target, method, static_cast<jint>(percent)) == JNI_TRUE;
        if (env->ExceptionCheck()) {
            stop = true;
            if (attached) env->ExceptionClear();
        }
        if (attached) vm->DetachCurrentThread();
        if (stop) cancelled.store(true, std::memory_order_relaxed);
        return stop;
    }
};

bool decode_abort(void* control) { return static_cast<DecodeControl*>(control)->update(-1); }

// FireRed calls this synchronously only between completed CPU layers. Do not use
// decode_abort's 80 ms throttle: even two adjacent checkpoints may straddle a UI request.
bool detector_abort(void* control) { return static_cast<DecodeControl*>(control)->update(0); }

void decode_progress(whisper_context*, whisper_state*, int percent, void* control) {
    static_cast<DecodeControl*>(control)->update(std::clamp(percent, 0, 100));
}

}

extern "C" JNIEXPORT jlong JNICALL
Java_com_studiosubtitle_NativeAsr_openWhisper(JNIEnv* env, jobject, jstring path, jint threads) {
    UTF name(env, path);
    if (!name.ptr) return 0;
    try {
        const crispasr_open_params_v1 params{2, threads, 0, 0, 0, 0, {}};
        auto* session = crispasr_session_open_with_params(name.ptr, "whisper", &params);
        if (!session) fail(env, "CrispASR could not open the selected Whisper-family model.");
        return to_handle(session);
    } catch (const std::exception&) {
        fail(env, "Native error while opening the Whisper model.");
        return 0;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_studiosubtitle_NativeAsr_closeWhisper(JNIEnv*, jobject, jlong handle) {
    if (handle) crispasr_session_close(from_handle<crispasr_session>(handle));
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_studiosubtitle_NativeAsr_decode(JNIEnv* env, jobject, jlong handle, jfloatArray input, jobject callback) {
    try {
        auto audio = samples(env, input);
        if (env->ExceptionCheck()) return nullptr;
        using Res = std::unique_ptr<crispasr_session_result, decltype(&crispasr_session_result_free)>;
        DecodeControl control(env, callback);
        if (env->ExceptionCheck()) return nullptr;
        if (!control.target) { fail(env, "Missing Whisper job control."); return nullptr; }
        Res result(studio_session_transcribe_whisper_cpu(from_handle<crispasr_session>(handle), audio.data(),
                   static_cast<int>(audio.size()), "ja", decode_abort, &control), crispasr_session_result_free);
        if (control.cancelled.load(std::memory_order_relaxed))
            return env->ExceptionCheck() ? nullptr : env->NewByteArray(0);
        if (!result) { fail(env, "CrispASR failed to transcribe a speech group."); return nullptr; }

        std::vector<jbyte> out;
        const int segments = crispasr_session_result_n_segments(result.get());
        put(out, segments, 4);
        for (int i = 0; i < segments; ++i) {
            record(out, crispasr_session_result_segment_t0(result.get(), i),
                   crispasr_session_result_segment_t1(result.get(), i),
                   crispasr_session_result_segment_text(result.get(), i));
            const int tokens = crispasr_session_result_n_tokens(result.get(), i);
            put(out, tokens, 4);
            for (int j = 0; j < tokens; ++j) {
                record(out, crispasr_session_result_token_t0(result.get(), i, j),
                       crispasr_session_result_token_t1(result.get(), i, j),
                       crispasr_session_result_token_text(result.get(), i, j));
            }
        }
        auto raw = env->NewByteArray(static_cast<jsize>(out.size()));
        if (raw) env->SetByteArrayRegion(raw, 0, static_cast<jsize>(out.size()), out.data());
        return raw;
    } catch (const std::exception&) {
        fail(env, "Native error while decoding a speech group.");
        return nullptr;
    }
}

// The Anime-Whisper model is a text generator, not a timestamp model.
// Use the lower-level Whisper interface to set no-timestamps, deterministic
// greedy decode, and no initial prompt/context explicitly.
extern "C" JNIEXPORT jlong JNICALL
Java_com_studiosubtitle_NativeAsr_openAnime(JNIEnv* env, jobject, jstring path) {
    UTF name(env, path);
    if (!name.ptr) return 0;
    try {
        auto params = whisper_context_default_params();
        params.use_gpu = false;
        params.flash_attn = false;
        auto* anime = whisper_init_from_file_with_params(name.ptr, params);
        if (!anime) fail(env, "CrispASR could not open the experimental Anime-Whisper model.");
        return to_handle(anime);
    } catch (const std::exception&) {
        fail(env, "Native error while opening Anime-Whisper.");
        return 0;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_studiosubtitle_NativeAsr_closeAnime(JNIEnv*, jobject, jlong handle) {
    if (handle) whisper_free(from_handle<whisper_context>(handle));
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_studiosubtitle_NativeAsr_decodeAnime(
        JNIEnv* env, jobject, jlong handle, jfloatArray input, jint threads, jobject callback) {
    try {
        auto audio = samples(env, input);
        if (env->ExceptionCheck()) return nullptr;
        auto* ctx = from_handle<whisper_context>(handle);
        auto p = whisper_full_default_params(CRISPASR_SAMPLING_GREEDY);
        p.language = "ja";
        p.translate = false;
        p.detect_language = false;
        p.n_threads = static_cast<int>(threads);
        p.greedy.best_of = 1;
        p.temperature = 0.0f;
        p.temperature_inc = 0.0f;
        p.no_context = true;
        p.n_max_text_ctx = 0;
        p.initial_prompt = nullptr;
        p.prompt_tokens = nullptr;
        p.prompt_n_tokens = 0;
        p.carry_initial_prompt = false;
        p.no_timestamps = true;
        p.token_timestamps = false;
        p.single_segment = true;
        p.max_tokens = 444;
        p.print_realtime = false;
        p.print_timestamps = false;
        p.print_progress = false;
        p.print_special = false;
        DecodeControl control(env, callback);
        if (env->ExceptionCheck()) return nullptr;
        if (control.target) {
            p.progress_callback = decode_progress;
            p.progress_callback_user_data = &control;
            p.abort_callback = decode_abort;
            p.abort_callback_user_data = &control;
        }
        const int status = control.update(-1) ? -1 :
            whisper_full(ctx, p, audio.data(), static_cast<int>(audio.size()));
        if (control.cancelled.load(std::memory_order_relaxed)) {
            // Kotlin checks its coroutine cancellation after the empty result.
            return env->ExceptionCheck() ? nullptr : env->NewByteArray(0);
        }
        if (status != 0) {
            fail(env, "Anime-Whisper failed to generate text for a speech group.");
            return nullptr;
        }
        // Keep raw UTF-8, not JNI modified UTF-8, for Japanese supplementary characters.
        std::string transcript;
        const int n = whisper_full_n_segments(ctx);
        for (int i = 0; i < n; ++i) {
            if (const char* part = whisper_full_get_segment_text(ctx, i)) transcript += part;
        }
        auto result = env->NewByteArray(static_cast<jsize>(transcript.size()));
        if (result && !transcript.empty()) {
            env->SetByteArrayRegion(result, 0, static_cast<jsize>(transcript.size()),
                                    reinterpret_cast<const jbyte*>(transcript.data()));
        }
        return result;
    } catch (const std::exception&) {
        fail(env, "Native error while generating Anime-Whisper text.");
        return nullptr;
    }
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_studiosubtitle_NativeAsr_openVad(JNIEnv* env, jobject, jstring path) {
    UTF name(env, path);
    if (!name.ptr) return 0;
    try {
        auto* vad = firered_vad_init(name.ptr);
        if (!vad) fail(env, "CrispASR could not open the FireRedVAD model.");
        return to_handle(vad);
    } catch (const std::exception&) {
        fail(env, "Native error while opening FireRedVAD.");
        return 0;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_studiosubtitle_NativeAsr_closeVad(JNIEnv*, jobject, jlong handle) {
    if (handle) firered_vad_free(from_handle<firered_vad_context>(handle));
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_studiosubtitle_NativeAsr_detectWithSettings(
        JNIEnv* env, jobject, jlong handle, jfloatArray input,
        jfloat threshold, jfloat min_speech_sec, jfloat min_silence_sec, jobject callback) {
    try {
        auto audio = samples(env, input);
        if (env->ExceptionCheck()) return nullptr;
        firered_vad_segment* spans = nullptr;
        int n = 0;
        DecodeControl control(env, callback);
        if (!control.target) { fail(env, "Missing speech detector job control."); return nullptr; }
        const int status = studio_firered_vad_detect(from_handle<firered_vad_context>(handle), audio.data(),
                     static_cast<int>(audio.size()), &spans, &n, threshold, min_speech_sec, min_silence_sec,
                     detector_abort, &control);
        std::unique_ptr<firered_vad_segment, decltype(&std::free)> owner(spans, std::free);
        if (status == STUDIO_FIRERED_VAD_ABORTED && control.cancelled.load(std::memory_order_relaxed)) return nullptr;
        if (status != 0 || n < 0 || (n > 0 && !spans)) {
            fail(env, "FireRedVAD failed to analyze an audio window.");
            return nullptr;
        }
        std::vector<jfloat> values;
        values.reserve(static_cast<size_t>(n) * 2);
        for (int i = 0; i < n; ++i) {
            values.push_back(spans[i].start_sec);
            values.push_back(spans[i].end_sec);
        }
        auto raw = env->NewFloatArray(static_cast<jsize>(values.size()));
        if (raw && !values.empty()) env->SetFloatArrayRegion(raw, 0, static_cast<jsize>(values.size()), values.data());
        return raw;
    } catch (const std::exception&) {
        fail(env, "Native error while detecting speech.");
        return nullptr;
    }
}


extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_studiosubtitle_NativeAsr_chronosVadProbabilities(
        JNIEnv* env, jobject, jlong handle, jfloatArray input, jobject callback) {
    try {
        auto audio = samples(env, input);
        if (env->ExceptionCheck()) return nullptr;
        float* frames = nullptr;
        int n = 0;
        DecodeControl control(env, callback);
        if (!control.target) { fail(env, "Missing speech detector job control."); return nullptr; }
        const int result = studio_firered_vad_probabilities(from_handle<firered_vad_context>(handle),
            audio.data(), static_cast<int>(audio.size()), &frames, &n, detector_abort, &control);
        std::unique_ptr<float, decltype(&std::free)> owner(frames, std::free);
        if (result == STUDIO_FIRERED_VAD_ABORTED && control.cancelled.load(std::memory_order_relaxed)) return nullptr;
        if (result != 0 || n < 0 || (n > 0 && !frames)) {
            fail(env, "FireRedVAD could not produce ChronosJAV frame probabilities.");
            return nullptr;
        }
        auto raw = env->NewFloatArray(static_cast<jsize>(n));
        if (raw && n > 0) env->SetFloatArrayRegion(raw, 0, static_cast<jsize>(n), frames);
        return raw;
    } catch (const std::exception&) {
        fail(env, "Native error processing ChronosJAV speech probabilities.");
        return nullptr;
    }
}

// ChronosJAV's Qwen generator returns text. Its VAD-only timeline belongs
// to the caller; do not use timestamps reported by the generic ASR session.
extern "C" JNIEXPORT jlong JNICALL
Java_com_studiosubtitle_NativeAsr_openChronosQwen(JNIEnv* env, jobject, jstring path, jint threads) {
    if (!path) { fail(env, "Missing ChronosJAV Qwen3-ASR model path."); return 0; }
    UTF name(env, path);
    if (!name.ptr) return 0;
    try {
        const crispasr_open_params_v1 params{2, std::clamp<int>(threads, 1, 8), 0, 0, 0, 0, {}};
        auto* session = crispasr_session_open_with_params(name.ptr, "qwen3", &params);
        if (!session) fail(env, "CrispASR could not open the ChronosJAV Qwen3-ASR model.");
        return to_handle(session);
    } catch (const std::exception&) {
        fail(env, "Native error while opening ChronosJAV Qwen3-ASR.");
        return 0;
    }
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_studiosubtitle_NativeAsr_decodeChronosQwen(JNIEnv* env, jobject, jlong handle, jfloatArray input) {
    if (!handle || !input) { fail(env, "Missing ChronosJAV Qwen3-ASR session or audio."); return nullptr; }
    const int count = env->GetArrayLength(input);
    if (count <= 0 || count > 16000 * 30) {
        fail(env, "A ChronosJAV Qwen3-ASR speech group must be at most 30 seconds.");
        return nullptr;
    }
    try {
        const auto audio = samples(env, input);
        if (env->ExceptionCheck()) return nullptr;
        using Res = std::unique_ptr<crispasr_session_result, decltype(&crispasr_session_result_free)>;
        const Res result(crispasr_session_transcribe_lang(from_handle<crispasr_session>(handle),
            audio.data(), count, "ja"), crispasr_session_result_free);
        if (!result) { fail(env, "Qwen3-ASR could not transcribe the ChronosJAV speech group."); return nullptr; }

        std::string transcript;
        const int segments = crispasr_session_result_n_segments(result.get());
        for (int i = 0; i < segments; ++i) {
            const char* text = crispasr_session_result_segment_text(result.get(), i);
            if (!text || !*text) continue;
            if (!transcript.empty()) transcript += '\n';
            transcript += text;
        }
        // Keep standard UTF-8, not JNI modified UTF-8.
        auto bytes = env->NewByteArray(static_cast<jsize>(transcript.size()));
        if (bytes && !transcript.empty()) {
            env->SetByteArrayRegion(bytes, 0, static_cast<jsize>(transcript.size()),
                                    reinterpret_cast<const jbyte*>(transcript.data()));
        }
        return bytes;
    } catch (const std::exception&) {
        fail(env, "Native error while decoding ChronosJAV Qwen3-ASR.");
        return nullptr;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_studiosubtitle_NativeAsr_closeChronosQwen(JNIEnv*, jobject, jlong handle) {
    if (handle) crispasr_session_close(from_handle<crispasr_session>(handle));
}

// Optional ChronosJAV text alignment, distinct from Qwen/Anime recognition.
// All returned times are centiseconds local to the supplied mono 16 kHz PCM.
extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_studiosubtitle_NativeAsr_nativeAlignJapanese(
        JNIEnv* env, jobject, jstring model_path, jfloatArray input, jbyteArray transcript_utf8, jint threads) {
    if (!model_path || !input || !transcript_utf8) {
        fail(env, "Missing Japanese aligner model, audio, or transcript.");
        return nullptr;
    }
    const jsize count = env->GetArrayLength(input);
    const jsize text_size = env->GetArrayLength(transcript_utf8);
    if (count > 16000 * 30 || text_size > 16 * 1024) {
        fail(env, "Japanese alignment input exceeds a speech group's bounds.");
        return nullptr;
    }
    if (count < 3200 || text_size == 0) return nullptr; // Matches upstream 0.2 s guard.
    UTF path(env, model_path);
    if (!path.ptr) return nullptr;
    try {
        constexpr const char* expected = "wav2vec2-large-xlsr-53-japanese-q4_k.gguf";
        const std::string file(path.ptr);
        if (file.substr(file.find_last_of("/\\") + 1) != expected) {
            fail(env, "Expected the canonical wav2vec2-ja GGUF model file.");
            return nullptr;
        }
        std::string transcript(static_cast<size_t>(text_size), '\0');
        env->GetByteArrayRegion(transcript_utf8, 0, text_size, reinterpret_cast<jbyte*>(transcript.data()));
        if (env->ExceptionCheck()) return nullptr;
        if (transcript.find('\0') != std::string::npos) {
            fail(env, "Japanese alignment transcript contains an embedded NUL.");
            return nullptr;
        }
        const auto pcm = samples(env, input);
        if (env->ExceptionCheck()) return nullptr;

        // CrispASR serializes access to its process-wide cached aligner. A
        // null result is legitimate; Kotlin keeps the original VAD timing.
        // The ABI exposes no in-call cancel or calibrated confidence.
        using Aligned = std::unique_ptr<crispasr_align_result, decltype(&crispasr_align_result_free)>;
        const Aligned measured(crispasr_align_words_abi(path.ptr, transcript.c_str(), pcm.data(), count,
                                      0, std::clamp<int>(threads, 1, 8)), crispasr_align_result_free);
        if (!measured) return nullptr;
        const int words = crispasr_align_result_n_words(measured.get());
        if (words <= 0) return nullptr;

        std::vector<jbyte> out;
        put(out, words, 4);
        for (int w = 0; w < words; ++w) {
            record(out, crispasr_align_result_word_t0(measured.get(), w),
                   crispasr_align_result_word_t1(measured.get(), w),
                   crispasr_align_result_word_text(measured.get(), w));
            const int characters = crispasr_align_result_n_characters(measured.get(), w);
            put(out, characters, 4);
            for (int c = 0; c < characters; ++c) {
                record(out, crispasr_align_result_character_t0(measured.get(), w, c),
                       crispasr_align_result_character_t1(measured.get(), w, c),
                       crispasr_align_result_character_text(measured.get(), w, c));
            }
        }
        auto bytes = env->NewByteArray(static_cast<jsize>(out.size()));
        if (bytes) env->SetByteArrayRegion(bytes, 0, static_cast<jsize>(out.size()), out.data());
        return bytes;
    } catch (const std::exception&) {
        fail(env, "Native error while aligning Japanese text.");
        return nullptr;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_studiosubtitle_NativeAsr_nativeClearJapaneseAlignerCache(JNIEnv*, jobject) {
    // Waits for any in-flight alignment; call only once the stage is finished.
    crispasr_free_aligner_cache();
}

// WhisperJAV v1.10.4 whisperjav/crispasr/timer.py, isolated timer:
// decode with Small DTW heads and never substitute this model's text.
namespace {
bool timerHasText(const char *text) {
    if (!text) return false;
    const std::string s(text);
    for (size_t i = 0; i < s.size();) {
        const unsigned char c = s[i];
        if (c < 128) {
            if (!((c >= 9 && c <= 13) || (c >= 28 && c <= 32))) return true;
            ++i;
            continue;
        }
        // Python str.strip() uses these non-ASCII White_Space codepoints.
        // A malformed UTF-8 byte is replacement text, not whitespace.
        bool found = false;
        for (const char *space : {"\xc2\x85","\xc2\xa0","\xe1\x9a\x80","\xe2\x80\x80","\xe2\x80\x81",
                "\xe2\x80\x82","\xe2\x80\x83","\xe2\x80\x84","\xe2\x80\x85","\xe2\x80\x86",
                "\xe2\x80\x87","\xe2\x80\x88","\xe2\x80\x89","\xe2\x80\x8a","\xe2\x80\xa8",
                "\xe2\x80\xa9","\xe2\x80\xaf","\xe2\x81\x9f","\xe3\x80\x80"}) {
            const size_t n = std::strlen(space);
            if (s.compare(i, n, space) == 0) { i += n; found = true; break; }
        }
        if (!found) return true;
    }
    return false;
}
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_studiosubtitle_NativeAsr_openWhisperTimer(JNIEnv *env, jobject, jstring path) {
    if (!path) { fail(env, "Missing Whisper Small timing weights."); return 0; }
    UTF name(env, path);
    if (!name.ptr) return 0;
    try {
        const std::string file(name.ptr);
        if (file.substr(file.find_last_of('/') + 1) != "ggml-small.bin") {
            fail(env, "Expected the pinned Whisper Small timing model.");
            return 0;
        }
        auto params = whisper_context_default_params();
        params.use_gpu = false;
        crispasr_ctx_params_set_dtw(&params, true, CRISPASR_AHEADS_SMALL, 0);
        auto *ctx = whisper_init_from_file_with_params(name.ptr, params);
        if (!ctx) fail(env, "Could not open the Whisper Small timing model.");
        return to_handle(ctx);
    } catch (const std::exception &) {
        fail(env, "Native error opening Whisper Small timing model.");
        return 0;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_studiosubtitle_NativeAsr_closeWhisperTimer(JNIEnv *, jobject, jlong handle) {
    if (handle) whisper_free(from_handle<whisper_context>(handle));
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_studiosubtitle_NativeAsr_decodeWhisperTimer(JNIEnv *env, jobject, jlong handle, jfloatArray input,
                                                    jint threads, jobject callback) {
    if (!handle || !input) { fail(env, "Missing timing model or audio."); return nullptr; }
    const int count = env->GetArrayLength(input);
    if (count < 3200) return env->NewByteArray(4); // upstream stops before DTW below 200 ms
    if (count > 16000 * 30) { fail(env, "Whisper timer group exceeds 30 seconds."); return nullptr; }
    try {
        const auto pcm = samples(env, input);
        if (env->ExceptionCheck()) return nullptr;
        auto *ctx = from_handle<whisper_context>(handle);
        auto p = whisper_full_default_params(CRISPASR_SAMPLING_GREEDY);
        p.language = "ja";
        p.n_threads = std::clamp(static_cast<int>(threads), 1, 8);
        p.token_timestamps = true;
        p.no_context = true;
        p.temperature = 0.0f;
        p.max_tokens = 96;
        // Keep all other greedy decoding defaults as in upstream binding.
        p.print_progress = p.print_realtime = p.print_timestamps = p.print_special = false;
        DecodeControl control(env, callback);
        if (env->ExceptionCheck()) return nullptr;
        if (control.target) {
            p.abort_callback = decode_abort;
            p.abort_callback_user_data = &control;
        }
        const int status = control.update(-1) ? -1 : whisper_full(ctx, p, pcm.data(), count);
        if (control.cancelled.load(std::memory_order_relaxed)) {
            return env->ExceptionCheck() ? nullptr : env->NewByteArray(4);
        }
        if (status != 0) { fail(env, "Whisper Small could not time this speech group."); return nullptr; }
        const int n = whisper_full_n_segments(ctx);
        std::vector<jbyte> out;
        put(out, n, 4);
        for (int seg = 0; seg < n; ++seg) {
            int64_t onset = -1;
            const int tokens = whisper_full_n_tokens(ctx, seg);
            for (int i = 0; i < tokens; ++i) {
                const char *token = whisper_full_get_token_text(ctx, seg, i);
                if (!timerHasText(token) || std::strncmp(token, "[_", 2) == 0) continue;
                const auto time = crispasr_token_dtw_t(ctx, seg, i);
                if (time >= 0) { onset = time; break; }
            }
            put(out, static_cast<uint64_t>(onset), 8);
            const float prob = whisper_full_get_segment_no_speech_prob(ctx, seg);
            uint32_t probBits;
            static_assert(sizeof probBits == sizeof prob);
            std::memcpy(&probBits, &prob, sizeof probBits);
            put(out, probBits, 4);
            put(out, timerHasText(whisper_full_get_segment_text(ctx, seg)) ? 1 : 0, 4);
        }
        auto result = env->NewByteArray(static_cast<jsize>(out.size()));
        if (result) env->SetByteArrayRegion(result, 0, static_cast<jsize>(out.size()), out.data());
        return result;
    } catch (const std::exception &) {
        fail(env, "Native error while running Whisper Small timing.");
        return nullptr;
    }
}
