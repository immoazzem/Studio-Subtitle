#include <ctranslate2/models/whisper.h>
#include "classic_mel.h"
#include "classic_tokenizer.h"
#include <cmath>
#include <fstream>
#include <iostream>
#include <sstream>
#include <stdexcept>
#include <vector>

namespace {
ctranslate2::models::WhisperGenerationResult decode(const std::string& path, const std::vector<float>& mel, const std::vector<size_t>& prompt) {
    if (mel.size() != 80 * 3000 || prompt.empty() || prompt.size() > 16) {
        throw std::invalid_argument("expected a small prompt and one 80x3000 log-Mel tensor");
    }
    for (float item : mel) if (!std::isfinite(item)) throw std::invalid_argument("nonfinite mel");
    ctranslate2::ReplicaPoolConfig pool;
    pool.num_threads_per_replica = 1;
    ctranslate2::models::Whisper engine(path, ctranslate2::Device::CPU, ctranslate2::ComputeType::FLOAT32,
                                         {0}, false, pool);
    if (!engine.is_multilingual() || engine.n_mels() != 80) throw std::invalid_argument("expected multilingual Tiny-compatible model");
    using ctranslate2::StorageView;
    StorageView features({1, 80, 3000}, mel);
    ctranslate2::models::WhisperOptions options;
    options.beam_size = 1;
    options.max_length = 64;
    options.return_scores = true;
    options.return_no_speech_prob = true;
    return engine.generate(features, std::vector<std::vector<size_t>>{prompt}, options).at(0).get();
}

std::string generate(const std::string& path, const std::vector<float>& mel, const std::vector<size_t>& prompt) {
    const auto result = decode(path, mel, prompt);
    std::ostringstream out;
    for (size_t id : result.sequences_ids.at(0)) out << id << " ";
    out << "\n" << result.scores.at(0) << " " << result.no_speech_prob;
    return out.str();
}
}

#if defined(__ANDROID__)
#include <jni.h>
extern "C" JNIEXPORT jstring JNICALL Java_com_studiosubtitle_qa_ClassicCt2Spike_nativeGenerate(
  JNIEnv* env, jclass, jstring path, jfloatArray mel, jintArray prompt) {
    try {
        if (!path || !mel || !prompt || env->GetArrayLength(mel) != 240000 ||
            env->GetArrayLength(prompt) <= 0 || env->GetArrayLength(prompt) > 16) {
            throw std::invalid_argument("missing or invalid spike arguments");
        }
        std::vector<float> input(240000);
        std::vector<jint> ids(env->GetArrayLength(prompt));
        env->GetFloatArrayRegion(mel, 0, input.size(), input.data());
        env->GetIntArrayRegion(prompt, 0, ids.size(), ids.data());
        if (env->ExceptionCheck()) return nullptr;
        for (jint id : ids) if (id < 0 || id >= 51865) throw std::invalid_argument("token ID out of range");
        const char* bytes = env->GetStringUTFChars(path, nullptr);
        if (!bytes) return nullptr;
        std::string model;
        try { model = bytes; } catch (...) { env->ReleaseStringUTFChars(path, bytes); throw; }
        env->ReleaseStringUTFChars(path, bytes);
        return env->NewStringUTF(generate(model, input, {ids.begin(), ids.end()}).c_str());
    } catch (const std::exception& e) {
        if (!env->ExceptionCheck()) {
            if (auto error = env->FindClass("java/lang/IllegalStateException")) env->ThrowNew(error, e.what());
        }
        return nullptr;
    }
}
extern "C" JNIEXPORT jbyteArray JNICALL Java_com_studiosubtitle_qa_ClassicCt2Spike_nativePcmFirstCue(
  JNIEnv* env, jclass, jstring path, jfloatArray pcm) {
    try {
        const jsize count = pcm ? env->GetArrayLength(pcm) : 0;
        if (!path || count < 1 || count > 480000) {
            throw std::invalid_argument("missing or invalid PCM arguments");
        }
        std::vector<float> input(count);
        env->GetFloatArrayRegion(pcm, 0, count, input.data());
        if (env->ExceptionCheck()) return nullptr;
        const auto mel = studio::classic::tiny_log_mel(input.data(), input.size());
        const char* bytes = env->GetStringUTFChars(path, nullptr);
        if (!bytes) return nullptr;
        std::string model;
        try { model = bytes; } catch (...) { env->ReleaseStringUTFChars(path, bytes); throw; }
        env->ReleaseStringUTFChars(path, bytes);
        const auto result = decode(model, mel, {50258, 50266, 50359});
        const auto& ids = result.sequences_ids.at(0);
        const auto spans = studio::classic::tiny_closed_spans({ids.begin(), ids.end()}, count / 16);
        std::string output;
        for (const auto& span : spans) {
            output += std::to_string(span.start_ms) + "\t" + std::to_string(span.end_ms) + "\t";
            output += studio::classic::decode_tiny_text_bytes(model + "/vocabulary.txt", span.text_ids);
            output += "\n";
        }
        // Return real UTF-8 bytes, not Android JNI modified UTF-8 strings.
        auto payload = env->NewByteArray(static_cast<jsize>(output.size()));
        if (payload && !output.empty()) {
            env->SetByteArrayRegion(payload, 0, static_cast<jsize>(output.size()),
                                    reinterpret_cast<const jbyte*>(output.data()));
        }
        return payload;
    } catch (const std::exception& e) {
        if (!env->ExceptionCheck()) {
            if (auto error = env->FindClass("java/lang/IllegalStateException")) env->ThrowNew(error, e.what());
        }
        return nullptr;
    }
}
#else
int main(int argc, char** argv) {
    try {
        if (argc < 4 || argc > 19) throw std::invalid_argument("usage: spike MODEL MEL TOKEN...");
        std::ifstream input(argv[2], std::ios::binary);
        std::vector<float> mel(240000);
        if (!input.read(reinterpret_cast<char*>(mel.data()), mel.size() * sizeof(float)) || input.peek() != EOF) {
            throw std::invalid_argument("mel must be exactly 240000 float32 values");
        }
        std::vector<size_t> prompt;
        for (int i = 3; i < argc; i++) prompt.push_back(std::stoul(argv[i]));
        std::cout << generate(argv[1], mel, prompt) << "\n";
        return 0;
    } catch (const std::exception& e) {
        std::cerr << e.what() << "\n";
        return 1;
    }
}
#endif
