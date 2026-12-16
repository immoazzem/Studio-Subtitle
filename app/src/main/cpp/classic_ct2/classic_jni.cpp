#include <jni.h>
#include <ctranslate2/models/whisper.h>
#include "classic_mel.h"
#include "classic_tokenizer.h"
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <stdexcept>
#include <string>
#include <vector>

namespace {
void append_u32(std::vector<jbyte>& out, std::uint32_t n) {
    for (unsigned shift = 0; shift < 32; shift += 8) out.push_back(static_cast<jbyte>((n >> shift) & 0xff));
}
std::vector<jbyte> transcribe(
    const std::string& model, const std::vector<float>& pcm, const std::function<void()>& check) {
    const auto mel = studio::classic::tiny_log_mel(pcm.data(), pcm.size(), check);
    check();
    ctranslate2::ReplicaPoolConfig pool;
    pool.num_threads_per_replica = 1;
    ctranslate2::models::Whisper engine(
        model, ctranslate2::Device::CPU, ctranslate2::ComputeType::FLOAT32, {0}, false, pool);
    check();
    if (!engine.is_multilingual() || engine.n_mels() != 80) {
        throw std::invalid_argument("Classic CT2 Tiny needs its multilingual checkpoint.");
    }
    ctranslate2::StorageView features({1, 80, 3000}, mel);
    ctranslate2::models::WhisperOptions options;
    options.beam_size = 1;
    options.max_length = 64;
    options.return_scores = true;
    options.return_no_speech_prob = true;
    const auto result = engine.generate(features, std::vector<std::vector<size_t>>{{50258, 50266, 50359}}, options).at(0).get();
    check();
    const auto& generated = result.sequences_ids.at(0);
    std::vector<int> ids(generated.begin(), generated.end());
    const auto spans = studio::classic::tiny_closed_spans(ids, static_cast<int>(pcm.size() / 16));
    const auto text_count = std::count_if(ids.begin(), ids.end(), [](int token) { return token >= 0 && token < 50257; });
    std::vector<jbyte> body;
    std::uint32_t count = 0;
    std::int64_t accepted_tokens = 0;
    for (const auto& span : spans) {
        check();
        const auto text = studio::classic::decode_tiny_text_bytes(model + "/vocabulary.txt", span.text_ids);
        // A bounded decoder cannot declare complete output if it could not produce a usable timed span.
        if (text.empty()) continue;
        if (body.size() + text.size() + 12 > 128 * 1024) {
            throw std::runtime_error("Classic CT2 preview output exceeded its size limit.");
        }
        append_u32(body, span.start_ms);
        append_u32(body, span.end_ms);
        append_u32(body, static_cast<std::uint32_t>(text.size()));
        body.insert(body.end(), text.begin(), text.end());
        accepted_tokens += static_cast<std::int64_t>(span.text_ids.size());
        ++count;
    }
    std::vector<jbyte> out;
    const bool incomplete = !count || accepted_tokens < text_count || ids.size() + 4 >= options.max_length;
    append_u32(out, incomplete ? 1 : 0);
    append_u32(out, count);
    out.insert(out.end(), body.begin(), body.end());
    return out;
}
}

extern "C" JNIEXPORT jbyteArray JNICALL Java_com_studiosubtitle_StudioClassicCt2_nativeTranscribe(
    JNIEnv* env, jobject, jstring path, jfloatArray pcm, jobject control) {
    try {
        const auto n = pcm ? env->GetArrayLength(pcm) : 0;
        if (!path || !control || n < 16 || n > 480000) throw std::invalid_argument("Use a 16 kHz clip of 30 seconds or less.");
        auto cls = env->GetObjectClass(control);
        if (!cls) return nullptr;
        auto method = env->GetMethodID(cls, "check", "()V");
        if (!method) return nullptr;
        const auto check = [&]() {
            env->CallVoidMethod(control, method);
            if (env->ExceptionCheck()) throw std::runtime_error("Classic CT2 job stopped");
        };
        check();
        const char* bytes = env->GetStringUTFChars(path, nullptr);
        if (!bytes) return nullptr;
        std::string model;
        try { model = bytes; } catch (...) { env->ReleaseStringUTFChars(path, bytes); throw; }
        env->ReleaseStringUTFChars(path, bytes);
        std::vector<float> input(n);
        env->GetFloatArrayRegion(pcm, 0, n, input.data());
        if (env->ExceptionCheck()) return nullptr;
        const auto out = transcribe(model, input, check);
        const auto result = env->NewByteArray(static_cast<jsize>(out.size()));
        if (result) env->SetByteArrayRegion(result, 0, static_cast<jsize>(out.size()), out.data());
        return result;
    } catch (const std::exception& e) {
        if (!env->ExceptionCheck()) {
            if (auto cls = env->FindClass("java/lang/IllegalStateException")) env->ThrowNew(cls, e.what());
        }
        return nullptr;
    }
}
