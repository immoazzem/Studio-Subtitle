#include "tinyasr_bridge.h"
#include <jni.h>
#include <exception>
#include <stdexcept>
#include <vector>

namespace {
studio_tinyasr::Bridge bridge;

void fail(JNIEnv* env, const char* error) noexcept {
    if (env->ExceptionCheck()) return;
    // JNI ThrowNew accepts modified UTF-8. Preserve ASCII diagnostics and
    // avoid passing arbitrary upstream file/path bytes through that encoding.
    char message[640] = {};
    size_t i = 0;
    if (error) for (; i + 1 < sizeof(message) && error[i]; ++i) {
        const auto b = static_cast<unsigned char>(error[i]);
        message[i] = b >= 32 && b <= 126 ? static_cast<char>(b) : '?';
    }
    const jclass type = env->FindClass("java/io/IOException");
    if (type) { env->ThrowNew(type, i ? message : "TinyASR native operation failed"); env->DeleteLocalRef(type); }
}
template<typename R, class F> R invoke(JNIEnv* env, R on_error, F action) noexcept {
    try { return action(); }
    catch (const std::exception& ex) { fail(env, ex.what()); }
    catch (...) { fail(env, "Unknown TinyASR native error"); }
    return on_error;
}
template<class F> void invoke_void(JNIEnv* env, F action) noexcept {
    invoke<int>(env, -1, [&] { action(); return 0; });
}

std::string path_utf8(JNIEnv* env, jstring value) {
    if (!value) throw std::runtime_error("Missing TinyASR model path");
    const jsize length = env->GetStringLength(value);
    if (length <= 0 || length > 32768) throw std::runtime_error("Invalid TinyASR path length");
    // Java String UTF-16 to standard UTF-8 (JNI GetStringUTFChars would emit
    // modified UTF-8 and corrupt supplementary Unicode filesystem characters).
    std::vector<jchar> chars(static_cast<size_t>(length));
    env->GetStringRegion(value,0,length,chars.data());
    if (env->ExceptionCheck()) throw std::runtime_error("Could not read TinyASR model path");
    std::string result;
    for (size_t i=0; i<chars.size(); ++i) {
        uint32_t n=chars[i];
        if (n>=0xD800 && n<=0xDBFF) {
            if (i+1>=chars.size() || chars[i+1]<0xDC00 || chars[i+1]>0xDFFF)
                throw std::runtime_error("Invalid UTF-16 TinyASR path");
            n=0x10000+((n-0xD800)<<10)+(chars[++i]-0xDC00);
        } else if (n==0 || (n>=0xDC00 && n<=0xDFFF)) {
            throw std::runtime_error("Invalid UTF-16 TinyASR path");
        }
        auto add=[&](uint32_t b){result.push_back(static_cast<char>(b));};
        if (n<0x80) add(n);
        else if (n<0x800) {add(0xC0|(n>>6));add(0x80|(n&0x3F));}
        else if (n<0x10000) {add(0xE0|(n>>12));add(0x80|((n>>6)&0x3F));add(0x80|(n&0x3F));}
        else {add(0xF0|(n>>18));add(0x80|((n>>12)&0x3F));add(0x80|((n>>6)&0x3F));add(0x80|(n&0x3F));}
    }
    return result;
}
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_studiosubtitle_StudioTinyAsrNative_open(JNIEnv* env,jobject,jstring asr,jstring vad,jint threads) noexcept {
    return invoke<jlong>(env,0,[&]{return bridge.open(path_utf8(env,asr),path_utf8(env,vad),threads);});
}
extern "C" JNIEXPORT jlong JNICALL
Java_com_studiosubtitle_StudioTinyAsrNative_newFile(JNIEnv* env,jobject,jlong model) noexcept {
    return invoke<jlong>(env,0,[&]{return bridge.new_file(model);});
}
extern "C" JNIEXPORT void JNICALL
Java_com_studiosubtitle_StudioTinyAsrNative_push(JNIEnv* env,jobject,jlong file,jfloatArray value) noexcept {
    invoke_void(env,[&]{
        if (!value) throw std::runtime_error("Missing TinyASR PCM chunk");
        const jsize length=env->GetArrayLength(value);
        if (length<0 || static_cast<size_t>(length)>studio_tinyasr::MAX_PCM_SAMPLES)
            throw std::runtime_error("Invalid TinyASR PCM chunk size");
        std::vector<float> pcm(static_cast<size_t>(length));
        if (length) env->GetFloatArrayRegion(value,0,length,pcm.data());
        if (env->ExceptionCheck()) return;
        bridge.push(file,pcm.data(),pcm.size());
    });
}
extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_studiosubtitle_StudioTinyAsrNative_next(JNIEnv* env,jobject,jlong file) noexcept {
    return invoke<jbyteArray>(env,nullptr,[&]() -> jbyteArray {
        const auto json=bridge.next(file);
        if (!json) return nullptr;
        const auto n=static_cast<jsize>(json->size());
        const auto out=env->NewByteArray(n);
        if (!out) return nullptr;
        env->SetByteArrayRegion(out,0,n,reinterpret_cast<const jbyte*>(json->data()));
        return out;
    });
}
extern "C" JNIEXPORT void JNICALL
Java_com_studiosubtitle_StudioTinyAsrNative_finish(JNIEnv* env,jobject,jlong file) noexcept {
    invoke_void(env,[&]{bridge.finish(file);});
}
extern "C" JNIEXPORT void JNICALL
Java_com_studiosubtitle_StudioTinyAsrNative_closeFile(JNIEnv* env,jobject,jlong file) noexcept {
    invoke_void(env,[&]{bridge.close_file(file);});
}
extern "C" JNIEXPORT void JNICALL
Java_com_studiosubtitle_StudioTinyAsrNative_closeModel(JNIEnv* env,jobject,jlong model) noexcept {
    invoke_void(env,[&]{bridge.close_model(model);});
}
