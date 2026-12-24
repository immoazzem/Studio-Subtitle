#include <jni.h>
#include "classic_faster_batch.h"
#include "classic_faster_packet.h"
#include <algorithm>
#include <cmath>
#include <stdexcept>
#include <string>
#include <vector>

namespace {
using namespace studio::classic;
using Check=FasterDecodeSession::Check;
Check callback(JNIEnv* env,jobject ctrl){
    if(!ctrl)throw std::invalid_argument("Missing Classic Faster cancellation callback.");
    auto cls=env->GetObjectClass(ctrl);
    if(!cls)throw std::runtime_error("Missing Classic Faster callback class.");
    auto method=env->GetMethodID(cls,"check","()V");
    env->DeleteLocalRef(cls);
    if(!method)throw std::runtime_error("Missing Classic Faster callback method.");
    return [env,ctrl,method]{
        env->CallVoidMethod(ctrl,method);
        if(env->ExceptionCheck())throw std::runtime_error("Classic Faster cancelled.");
    };
}
std::string model_path(JNIEnv* env,jstring path){
    if(!path)throw std::invalid_argument("Missing Classic Faster model path.");
    const char* chars=env->GetStringUTFChars(path,nullptr);
    if(!chars)throw std::runtime_error("Unable to read Classic Faster model path.");
    std::string p;
    try{p=chars;}catch(...){env->ReleaseStringUTFChars(path,chars);throw;}
    env->ReleaseStringUTFChars(path,chars);
    if(p.empty())throw std::invalid_argument("Missing Classic Faster model path.");
    return p;
}
std::vector<FasterBatchWindow> windows(JNIEnv* env,jlongArray offsets,jobjectArray audio,const Check& check){
    if(!offsets||!audio)throw std::invalid_argument("Missing Classic Faster QA windows.");
    const auto n=env->GetArrayLength(audio);
    if(n<1||n>8||env->GetArrayLength(offsets)!=n)throw std::invalid_argument("Invalid Classic Faster window count.");
    std::vector<jlong> where(n);
    env->GetLongArrayRegion(offsets,0,n,where.data());
    if(env->ExceptionCheck())throw std::runtime_error("Unable to read Faster offsets.");
    jclass floatArrayClass=env->FindClass("[F");
    if(!floatArrayClass)throw std::runtime_error("Missing Faster float-array class.");
    std::vector<FasterBatchWindow> packed;
    packed.reserve(n);
    uint64_t next=0;
    for(jsize i=0;i<n;i++){
        check();
        jobject obj=env->GetObjectArrayElement(audio,i);
        if(!obj||!env->IsInstanceOf(obj,floatArrayClass))throw std::invalid_argument("Invalid Faster PCM array.");
        auto pcm=static_cast<jfloatArray>(obj);
        const auto count=env->GetArrayLength(pcm);
        if(where[i]<0||static_cast<uint64_t>(where[i])!=next||count<1||count>480000||
           static_cast<uint64_t>(count)>faster_packet_max_samples-next)
            throw std::invalid_argument("Invalid Faster bounded whole-input geometry.");
        std::vector<float> values(count);
        env->GetFloatArrayRegion(pcm,0,count,values.data());
        env->DeleteLocalRef(obj);
        if(env->ExceptionCheck())throw std::runtime_error("Unable to read Faster PCM.");
        if(std::any_of(values.begin(),values.end(),[](float v){return !std::isfinite(v)||v<-1.f||v>1.f;}))
            throw std::invalid_argument("Invalid Faster finite normalized PCM.");
        packed.push_back({next,std::move(values)});next+=count;
    }
    env->DeleteLocalRef(floatArrayClass);
    check();
    return packed;
}
void handle_error(JNIEnv* env,const char* message){
    if(!env->ExceptionCheck()){
        if(auto cls=env->FindClass("java/lang/IllegalStateException")){
            env->ThrowNew(cls,message);
            env->DeleteLocalRef(cls);
        }
    }
}
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_studiosubtitle_StudioClassicFasterNative_nativeDecodeAligned(
    JNIEnv* env,jobject,jstring directory,jlongArray offsets,jobjectArray audio,jobject ctrl){
    try {
        auto check=callback(env,ctrl);
        check();
        auto packed=windows(env,offsets,audio,check);
        auto path=model_path(env,directory);
        // Whole bounded QA call, one verified model session; no alternate precision,
        // weights or sequential Balanced substitution. All CT2 jobs drain before close.
        FasterDecodeSession session(path,check);
        auto rows=session.generate_aligned(packed,check);
        if(!session.try_close())throw std::runtime_error("Classic Faster model failed to close.");
        check();
        auto payload=encode_faster_packet(rows);
        check();
        auto result=env->NewByteArray(static_cast<jsize>(payload.size()));
        if(!result)throw std::runtime_error("Unable to allocate Faster JNI packet.");
        env->SetByteArrayRegion(result,0,static_cast<jsize>(payload.size()),reinterpret_cast<const jbyte*>(payload.data()));
        if(env->ExceptionCheck())throw std::runtime_error("Unable to write Faster JNI packet.");
        check();
        return result;
    }catch(const std::exception& e){handle_error(env,e.what());return nullptr;}
    catch(...){handle_error(env,"Classic Faster QA native failure.");return nullptr;}
}

/** New explicitly selected QA sensitivity. Keep the existing balanced-only JNI
 * entry unchanged; unknown wire IDs fail before any model construction. */
extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_studiosubtitle_StudioClassicFasterNative_nativeDecodeAlignedSensitivity(
    JNIEnv* env,jobject,jstring directory,jint profile,jlongArray offsets,jobjectArray audio,jobject ctrl){
    try {
        const auto sensitivity=faster_sensitivity_from_wire(profile);
        auto check=callback(env,ctrl);
        check();
        auto packed=windows(env,offsets,audio,check);
        auto path=model_path(env,directory);
        FasterDecodeSession session(path,sensitivity,check);
        auto rows=session.generate_aligned(packed,check);
        if(!session.try_close())throw std::runtime_error("Classic Faster sensitivity model failed to close.");
        check();
        auto payload=encode_faster_packet(rows);
        check();
        auto result=env->NewByteArray(static_cast<jsize>(payload.size()));
        if(!result)throw std::runtime_error("Unable to allocate Faster sensitivity JNI packet.");
        env->SetByteArrayRegion(result,0,static_cast<jsize>(payload.size()),reinterpret_cast<const jbyte*>(payload.data()));
        if(env->ExceptionCheck())throw std::runtime_error("Unable to write Faster sensitivity JNI packet.");
        check();
        return result;
    }catch(const std::exception& e){handle_error(env,e.what());return nullptr;}
    catch(...){handle_error(env,"Classic Faster sensitivity QA native failure.");return nullptr;}
}
