#include <jni.h>
#include "classic_balanced_window.h"
#include "classic_decode_session.h"
#include "classic_balanced_committed_packet.h"
#include "classic_balanced_session_registry.h"
#include <stdexcept>
#include <string>
#include <vector>

namespace {
using namespace studio::classic;
using Check=BalancedDecodeSession::Check;
BalancedSessionRegistry<BalancedDecodeSession> registry;
enum class Mode { RAW, FULL, COMMITTED };

Check callback(JNIEnv* env,jobject ctrl){
    if(!ctrl)throw std::invalid_argument("Missing Classic Balanced cancellation callback.");
    auto cls=env->GetObjectClass(ctrl);
    if(!cls)throw std::runtime_error("Missing Classic Balanced callback class.");
    auto method=env->GetMethodID(cls,"check","()V");
    env->DeleteLocalRef(cls);
    if(!method)throw std::runtime_error("Missing Classic Balanced callback method.");
    return [env,ctrl,method] {
        env->CallVoidMethod(ctrl,method);
        if(env->ExceptionCheck())throw std::runtime_error("Classic Balanced cancelled.");
    };
}
std::string model_path(JNIEnv* env,jstring path){
    if(!path)throw std::invalid_argument("Missing Classic Balanced model path.");
    const auto raw=env->GetStringUTFChars(path,nullptr);
    if(!raw)throw std::runtime_error("Unable to read Classic Balanced model path.");
    try {std::string p(raw);env->ReleaseStringUTFChars(path,raw);return p;}
    catch(...){env->ReleaseStringUTFChars(path,raw);throw;}
}
std::vector<float> window_input(JNIEnv* env,jfloatArray pcm,const Check& check){
    const auto n=pcm?env->GetArrayLength(pcm):0;
    if(n<16||static_cast<size_t>(n)>balanced_max_samples)
        throw std::invalid_argument("Invalid Classic Balanced PCM window.");
    check();
    std::vector<float> input(n);
    env->GetFloatArrayRegion(pcm,0,n,input.data());
    if(env->ExceptionCheck())throw std::runtime_error("Unable to read Classic Balanced PCM.");
    return input;
}
template<class R,class F> R handle(JNIEnv* env,R failure,F&& work){
    try{return work();}
    catch(const std::exception& e){
        if(!env->ExceptionCheck())
            if(auto cls=env->FindClass("java/lang/IllegalStateException"))env->ThrowNew(cls,e.what());
        return failure;
    }
    catch(...){
        if(!env->ExceptionCheck())
            if(auto cls=env->FindClass("java/lang/IllegalStateException"))env->ThrowNew(cls,"Classic Balanced native failure.");
        return failure;
    }
}
jbyteArray encode_window(JNIEnv* env,BalancedDecodeSession& decoder,const std::vector<float>& mel,
                         size_t frames,const Check& check,Mode mode){
    std::vector<std::uint8_t> encoded;
    using Pair=std::pair<ctranslate2::dim_t,ctranslate2::dim_t>;
    if(mode==Mode::COMMITTED) {
        auto r=decoder.decode_committed_aligned(mel,frames,check);
        encoded=encode_balanced_committed_packet(r.generated.sequences_ids.at(0),
            r.generated.scores.at(0),r.generated.no_speech_prob,frames,r.committed,
            r.alignment?r.alignment->alignments:std::vector<Pair>{},
            r.alignment?r.alignment->text_token_probs:std::vector<float>{});
    } else if(mode==Mode::FULL) {
        auto r=decoder.decode_aligned(mel,frames,check);
        const auto& gen=r.generated;
        auto ctl=encode_balanced_window(gen.sequences_ids,gen.scores,gen.no_speech_prob);
        const auto& ids=gen.sequences_ids.front();
        const auto nText=balanced_text_tokens(ids).size();
        const bool capped=ids.size()+4>=trial::max_tokens;
        encoded=encode_balanced_aligned_packet(ctl,
            r.alignment?r.alignment->alignments:std::vector<Pair>{},
            r.alignment?r.alignment->text_token_probs:std::vector<float>{},nText,frames,capped);
    } else {
        auto r=decoder.decode(mel,check);
        encoded=encode_balanced_window(r.sequences_ids,r.scores,r.no_speech_prob);
    }
    check();
    if(encoded.empty()||encoded.size()>20000)throw std::invalid_argument("Invalid Classic Balanced packet extent.");
    auto bytes=env->NewByteArray(static_cast<jsize>(encoded.size()));
    if(bytes)env->SetByteArrayRegion(bytes,0,static_cast<jsize>(encoded.size()),reinterpret_cast<const jbyte*>(encoded.data()));
    return bytes;
}
jbyteArray decode_window(JNIEnv* env,jstring path,jfloatArray pcm,jobject ctrl,Mode mode){
    return handle<jbyteArray>(env,nullptr,[&]{
        return registry.oneShot([&]{
            auto check=callback(env,ctrl);
            auto input=window_input(env,pcm,check);
            auto model=model_path(env,path);
            auto mel=balanced_window_mel(input,check);
            check();
            // Kotlin verifies the pinned model before this private JNI entry.
            BalancedDecodeSession decoder(model,check);
            return encode_window(env,decoder,mel,input.size()/160,check,mode);
        });
    });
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

extern "C" JNIEXPORT jlong JNICALL Java_com_studiosubtitle_StudioClassicBalancedNative_nativeOpenCommittedSession(
        JNIEnv* env,jobject,jstring path,jobject ctrl) {
    return handle<jlong>(env,0,[&]{
        auto check=callback(env,ctrl);
        return static_cast<jlong>(registry.open([&]{return std::make_unique<BalancedDecodeSession>(model_path(env,path),check);},check));
    });
}
extern "C" JNIEXPORT jbyteArray JNICALL Java_com_studiosubtitle_StudioClassicBalancedNative_nativeDecodeCommittedSession(
        JNIEnv* env,jobject,jlong id,jfloatArray pcm,jobject ctrl) {
    return handle<jbyteArray>(env,nullptr,[&]{
        return registry.decode(id,[&](BalancedDecodeSession& decoder){
            auto check=callback(env,ctrl);
            auto input=window_input(env,pcm,check);
            auto mel=balanced_window_mel(input,check);
            return encode_window(env,decoder,mel,input.size()/160,check,Mode::COMMITTED);
        });
    });
}
extern "C" JNIEXPORT jboolean JNICALL Java_com_studiosubtitle_StudioClassicBalancedNative_nativeCloseCommittedSession(
        JNIEnv* env,jobject,jlong id) {
    return handle<jboolean>(env,JNI_FALSE,[&]{registry.close(id);return JNI_TRUE;});
}
