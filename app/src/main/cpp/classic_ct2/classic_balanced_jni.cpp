#include <jni.h>
#include "classic_balanced_window.h"
#include "classic_decode_session.h"
#include <mutex>
#include <stdexcept>
#include <string>
#include <vector>
namespace {
std::mutex balanced_gate;
}
extern "C" JNIEXPORT jbyteArray JNICALL Java_com_studiosubtitle_StudioClassicBalancedNative_nativeDecode(
        JNIEnv* env,jobject,jstring path,jfloatArray pcm,jobject ctrl) {
    try {
        const auto n=pcm?env->GetArrayLength(pcm):0;
        if(!path||!ctrl||n<16||static_cast<std::size_t>(n)>studio::classic::balanced_max_samples)
            throw std::invalid_argument("Invalid Classic Balanced PCM window.");
        auto cls=env->GetObjectClass(ctrl);
        if(!cls) return nullptr;
        auto method=env->GetMethodID(cls,"check","()V");
        env->DeleteLocalRef(cls);
        if(!method) return nullptr;
        const auto check=[&] {
            env->CallVoidMethod(ctrl,method);
            if(env->ExceptionCheck()) throw std::runtime_error("Classic Balanced cancelled.");
        };
        check();
        std::unique_lock<std::mutex> lock(balanced_gate,std::try_to_lock);
        if(!lock.owns_lock()) throw std::runtime_error("Classic Balanced model is busy.");
        const char* raw=env->GetStringUTFChars(path,nullptr);
        if(!raw) return nullptr;
        std::string model;
        try { model=raw; } catch(...) { env->ReleaseStringUTFChars(path,raw); throw; }
        env->ReleaseStringUTFChars(path,raw);
        std::vector<float> input(n);
        env->GetFloatArrayRegion(pcm,0,n,input.data());
        if(env->ExceptionCheck()) return nullptr;
        auto mel=studio::classic::balanced_window_mel(input,check);
        check();
        // Kotlin verifies the pinned complete model before calling this private JNI entry.
        studio::classic::BalancedDecodeSession decoder(model,check);
        auto result=decoder.decode(mel,check);
        auto encoded=studio::classic::encode_balanced_window(result.sequences_ids,result.scores,result.no_speech_prob);
        check();
        auto bytes=env->NewByteArray(static_cast<jsize>(encoded.size()));
        if(bytes) env->SetByteArrayRegion(bytes,0,static_cast<jsize>(encoded.size()),reinterpret_cast<const jbyte*>(encoded.data()));
        return bytes;
    } catch(const std::exception& e) {
        if(!env->ExceptionCheck())
            if(auto cls=env->FindClass("java/lang/IllegalStateException")) env->ThrowNew(cls,e.what());
        return nullptr;
    }
}
