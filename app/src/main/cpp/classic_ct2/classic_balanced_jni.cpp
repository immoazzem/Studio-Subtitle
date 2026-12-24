#include <jni.h>
#include "classic_balanced_window.h"
#include "classic_decode_session.h"
#include "classic_balanced_committed_packet.h"
#include <mutex>
#include <stdexcept>
#include <string>
#include <vector>
namespace {
std::mutex balanced_gate;
enum class Mode { RAW, FULL, COMMITTED };
jbyteArray decode_window(JNIEnv* env,jstring path,jfloatArray pcm,jobject ctrl,Mode mode) {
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
        std::vector<std::uint8_t> encoded;
        if(mode==Mode::COMMITTED) {
            auto r=decoder.decode_committed_aligned(mel,input.size()/160,check);
            using Pair=std::pair<ctranslate2::dim_t,ctranslate2::dim_t>;
            encoded=studio::classic::encode_balanced_committed_packet(
                r.generated.sequences_ids.at(0),r.generated.scores.at(0),r.generated.no_speech_prob,
                input.size()/160,r.committed,
                r.alignment?r.alignment->alignments:std::vector<Pair>{},
                r.alignment?r.alignment->text_token_probs:std::vector<float>{});
        } else if(mode==Mode::FULL) {
            auto r=decoder.decode_aligned(mel,input.size()/160,check);
            const auto& gen=r.generated;
            auto ctl=studio::classic::encode_balanced_window(gen.sequences_ids,gen.scores,gen.no_speech_prob);
            const auto& ids=gen.sequences_ids.front();
            const auto nText=studio::classic::balanced_text_tokens(ids).size();
            const bool capped=ids.size()+4>=studio::classic::trial::max_tokens;
            using Pair=std::pair<ctranslate2::dim_t,ctranslate2::dim_t>;
            encoded=studio::classic::encode_balanced_aligned_packet(ctl,
                r.alignment?r.alignment->alignments:std::vector<Pair>{},
                r.alignment?r.alignment->text_token_probs:std::vector<float>{}, nText,input.size()/160,capped);
        } else {
            auto r=decoder.decode(mel,check);
            encoded=studio::classic::encode_balanced_window(r.sequences_ids,r.scores,r.no_speech_prob);
        }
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
}
extern "C" JNIEXPORT jbyteArray JNICALL Java_com_studiosubtitle_StudioClassicBalancedNative_nativeDecode(
        JNIEnv* env,jobject,jstring path,jfloatArray pcm,jobject ctrl) {
    return decode_window(env,path,pcm,ctrl,Mode::RAW);
}
extern "C" JNIEXPORT jbyteArray JNICALL Java_com_studiosubtitle_StudioClassicBalancedNative_nativeDecodeAligned(
        JNIEnv* env,jobject,jstring path,jfloatArray pcm,jobject ctrl) {
    return decode_window(env,path,pcm,ctrl,Mode::FULL);
}

extern "C" JNIEXPORT jbyteArray JNICALL Java_com_studiosubtitle_StudioClassicBalancedNative_nativeDecodeCommitted(
        JNIEnv* env,jobject,jstring path,jfloatArray pcm,jobject ctrl) {
    return decode_window(env,path,pcm,ctrl,Mode::COMMITTED);
}
