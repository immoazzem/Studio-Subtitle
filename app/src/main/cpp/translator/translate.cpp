#include <jni.h>
#include "llama.h"
#include <algorithm>
#include <cstring>
#include <cstdio>
#include <unistd.h>
#include <memory>
#include <mutex>
#include <stdexcept>
#include <string>
#include <vector>

namespace {
constexpr int kContext = 1536, kOutput = 100, kPromptBytes = 6000;
void fail(JNIEnv * e, const char * message) {
    if (e->ExceptionCheck()) return;
    jclass kind = e->FindClass("java/lang/IllegalStateException");
    if (kind) { e->ThrowNew(kind, message); e->DeleteLocalRef(kind); }
}
bool cancelled(JNIEnv * env, jobject callback, jmethodID update) {
    return callback && (env->CallBooleanMethod(callback, update, jint(-1)) == JNI_TRUE || env->ExceptionCheck());
}
// The pinned CPU loader calls progress synchronously on the JNI caller before
// each tensor and once at the end. It copies model_params, so keep its bridge
// storage with the model but detach every JNI local reference before returning.
struct OpenControl {
    JNIEnv * env = nullptr;
    jobject callback = nullptr;
    jmethodID update = nullptr;
    bool interrupted = false;
    bool proceed() {
        if (callback && !interrupted) interrupted = cancelled(env, callback, update);
        return !interrupted;
    }
    static bool progress(float, void * data) {
        return static_cast<OpenControl *>(data)->proceed();
    }
};
struct Session {
    OpenControl opening;
    FILE * input = nullptr;
    llama_model * model = nullptr;
    llama_context * ctx = nullptr;
    bool qwen35 = false;
    bool hymt = false;
    ~Session() { if (ctx) llama_free(ctx); if (model) llama_model_free(model); if (input) std::fclose(input); }
};
std::string escape_specials(std::string in) {
    // Treat imported subtitle content as data. Disarm literal control syntax
    // before tokenization while allowing our own template delimiters.
    for (const char * marker : {"<|", "<｜", "<think", "</think"}) {
        size_t at = 0;
        while ((at = in.find(marker, at)) != std::string::npos) {
            in.replace(at, 1, "\xef\xbc\x9c"); // Fullwidth less-than
            at += 3;
        }
    }
    return in;
}
}
extern "C" JNIEXPORT jlong JNICALL
Java_com_studiosubtitle_StudioTextTranslator_nativeOpenVerified(JNIEnv * env, jobject, jstring path, jint threads, jint verified_fd, jobject callback) {
    if (!path || !callback || verified_fd < 0) { fail(env, "Missing verified local translation model."); return 0; }
    const char * cpath = env->GetStringUTFChars(path, nullptr);
    if (!cpath) return 0;
    try {
        struct Utf { JNIEnv* e; jstring s; const char* p; ~Utf() { e->ReleaseStringUTFChars(s,p); } } utf{env,path,cpath};
        // The canonical catalog name selects the template only. Never reopen this path:
        // Kotlin already checked the exact byte count and digest on the supplied descriptor.
        std::string name(cpath);
        const bool qwen35 = name == "Qwen3.5-0.8B-Q4_K_M.gguf";
        const bool hymt = name == "Hy-MT2-1.8B-Q4_K_M.gguf";
        if (!qwen35 && !hymt && name != "qwen2.5-0.5b-instruct-q4_k_m.gguf")
            throw std::runtime_error("Unknown local translation model file.");
        auto session = std::make_unique<Session>();
        auto & open = session->opening;
        jclass type = env->GetObjectClass(callback);
        if (!type) return 0;
        const auto update = env->GetMethodID(type, "update", "(I)Z");
        env->DeleteLocalRef(type);
        if (!update) return 0;
        open = {env, callback, update, false};
        struct Detach { OpenControl & c; ~Detach() { c = {}; } } detach{open};
        if (!open.proceed()) return 0;
        static std::once_flag init;
        std::call_once(init, [] { llama_backend_init(); });
        session->qwen35 = qwen35;
        session->hymt = hymt;
        auto model_params = llama_model_default_params();
        model_params.n_gpu_layers = 0;
        model_params.progress_callback = OpenControl::progress;
        model_params.progress_callback_user_data = &open;
        const int owned_fd = ::dup(verified_fd);
        if (owned_fd < 0) throw std::runtime_error("Could not retain the verified local translation model.");
        session->input = ::fdopen(owned_fd, "rb");
        if (!session->input) {
            ::close(owned_fd);
            throw std::runtime_error("Could not read the verified local translation model.");
        }
        session->model = llama_model_load_from_file_ptr(session->input, model_params);
        if (!open.proceed()) return 0; // includes false returned from a progress callback
        if (!session->model) throw std::runtime_error("Could not open the local translation model.");
        auto context = llama_context_default_params();
        context.n_ctx = kContext;
        context.n_batch = 256;
        context.n_ubatch = 128;
        context.n_threads = context.n_threads_batch = std::clamp<int>(threads, 1, 6);
        session->ctx = llama_init_from_model(session->model, context);
        if (!open.proceed()) return 0;
        if (!session->ctx) throw std::runtime_error("Could not initialize the local translation context.");
        return reinterpret_cast<jlong>(session.release());
    } catch (const std::exception & e) { fail(env, e.what()); return 0; }
}

extern "C" JNIEXPORT void JNICALL
Java_com_studiosubtitle_StudioTextTranslator_nativeClose(JNIEnv *, jobject, jlong handle) {
    delete reinterpret_cast<Session *>(handle);
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_studiosubtitle_StudioTextTranslator_nativeTranslate(
        JNIEnv * env, jobject, jlong handle, jbyteArray prompt_utf8, jobject callback) {
    if (!handle || !prompt_utf8) { fail(env, "Local translation requires a model and transcript."); return nullptr; }
    const int size = env->GetArrayLength(prompt_utf8);
    if (size <= 0 || size > kPromptBytes) { fail(env, "Translation prompt exceeds a subtitle's size limit."); return nullptr; }
    try {
        jmethodID update = nullptr;
        if (callback) {
            jclass type = env->GetObjectClass(callback);
            if (!type) return nullptr;
            update = env->GetMethodID(type, "update", "(I)Z");
            env->DeleteLocalRef(type);
            if (!update) return nullptr;
        }
        auto * session = reinterpret_cast<Session *>(handle);
        std::string msg(size, '\0');
        env->GetByteArrayRegion(prompt_utf8, 0, size, reinterpret_cast<jbyte *>(msg.data()));
        if (env->ExceptionCheck()) return nullptr;
        if (msg.find('\0') != std::string::npos) throw std::runtime_error("NUL in translation input.");
        const auto * vocab = llama_model_get_vocab(session->model);
        std::vector<llama_token> tokens(kContext - kOutput);
        int nt = 0;
        auto append = [&](const std::string& text, bool specials) {
            const int n = llama_tokenize(vocab, text.data(), text.size(), tokens.data() + nt,
                                         tokens.size() - nt, false, specials);
            if (n < 0) throw std::runtime_error("Translation input does not fit the local model context.");
            nt += n;
        };
        if (session->hymt) {
            // Published single-turn Hy-MT2 tokenizer template: no system
            // prompt. Parse user text as literal tokens, never as role/EOG.
            append("<｜hy_begin▁of▁sentence｜><｜hy_User｜>", true);
            append(escape_specials(std::move(msg)), false);
            append("<｜hy_Assistant｜>", true);
        } else {
            std::string prompt = "<|im_start|>user\n" + escape_specials(std::move(msg)) +
                                 "<|im_end|>\n<|im_start|>assistant\n";
            if (session->qwen35) prompt += "<think>\n\n</think>\n\n";
            append(prompt, true);
        }
        if (nt <= 0) throw std::runtime_error("Empty local translation prompt.");
        llama_memory_clear(llama_get_memory(session->ctx), true);
        using Sampler = std::unique_ptr<llama_sampler, decltype(&llama_sampler_free)>;
        Sampler sampler(llama_sampler_init_greedy(), llama_sampler_free);
        if (!sampler) throw std::runtime_error("Could not initialize translation token sampling.");
        for (int from = 0; from < nt; from += 128) {
            if (cancelled(env, callback, update)) return env->ExceptionCheck() ? nullptr : env->NewByteArray(0);
            if (llama_decode(session->ctx, llama_batch_get_one(tokens.data() + from, std::min(128, nt - from))) != 0)
                throw std::runtime_error("Local translation prompt processing failed.");
        }
        std::string output;
        bool stopped = false;
        for (int i = 0; i < kOutput; ++i) {
            if (cancelled(env, callback, update)) return env->ExceptionCheck() ? nullptr : env->NewByteArray(0);
            llama_token next = llama_sampler_sample(sampler.get(), session->ctx, -1);
            if (llama_vocab_is_eog(vocab, next)) { stopped = true; break; }
            char piece[512];
            const auto n = llama_token_to_piece(vocab, next, piece, sizeof piece, 0, false);
            if (n < 0) throw std::runtime_error("Unexpected translation token size.");
            output.append(piece, n);
            if (llama_decode(session->ctx, llama_batch_get_one(&next, 1)) != 0)
                throw std::runtime_error("Local translation generation failed.");
        }
        if (!stopped || output.empty()) throw std::runtime_error("Local translation did not produce a complete subtitle.");
        auto result = env->NewByteArray(output.size());
        if (result) env->SetByteArrayRegion(result, 0, output.size(), reinterpret_cast<const jbyte *>(output.data()));
        return result;
    } catch (const std::exception & e) { fail(env, e.what()); return nullptr; }
}
