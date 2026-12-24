#include <jni.h>
#include <exception>
#include <new>
#include "fidelity_mel.h"
extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_studiosubtitle_StudioFidelityOpenAiMel_nativePaddedMel(JNIEnv* env,jobject,jfloatArray audio) {
  if(!audio || env->GetArrayLength(audio)<1 || env->GetArrayLength(audio)>1920000){
    env->ThrowNew(env->FindClass("java/lang/IllegalArgumentException"),"Invalid Fidelity QA input length");return nullptr;
  }
  try {
    const auto size=env->GetArrayLength(audio);std::vector<float> x(size);
    env->GetFloatArrayRegion(audio,0,size,x.data());if(env->ExceptionCheck())return nullptr;
    const auto result=fidelity::padded(x); const auto n=static_cast<jsize>(result.size());
    auto out=env->NewFloatArray(n);if(!out)return nullptr;
    env->SetFloatArrayRegion(out,0,n,result.data());return env->ExceptionCheck()?nullptr:out;
  } catch(const std::bad_alloc&) {
    env->ThrowNew(env->FindClass("java/lang/OutOfMemoryError"),"Fidelity QA tensor allocation failed");
  } catch(const std::exception& e) {
    env->ThrowNew(env->FindClass("java/lang/IllegalArgumentException"),e.what());
  }
  return nullptr;
}
