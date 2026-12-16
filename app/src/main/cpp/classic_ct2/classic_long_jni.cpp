#include <jni.h>
#include "classic_mel.h"
#include "classic_decode_session.h"
#include "classic_tokenizer.h"
#include "classic_trial_packet.h"
#include <algorithm>
#include <cerrno>
#include <cstdint>
#include <limits>
#include <mutex>
#include <sys/stat.h>
#include <unistd.h>
#include <unordered_map>

namespace {
using namespace studio::classic;
using Check = TinyDecodeSession::Check;
constexpr int maxSamples=120*16000;
struct Fd {
    int fd;
    explicit Fd(int n):fd(::dup(n)) { if(fd<0) throw std::invalid_argument("Invalid PCM descriptor"); }
    ~Fd(){ ::close(fd); }
    Fd(const Fd&)=delete;
};
std::vector<float> snapshot(int fd, int count, const Check& check) {
    if(count<160 || count>maxSamples) throw std::invalid_argument("Invalid Classic long sample count");
    Fd owned(fd);
    struct stat a{},b{};
    if(::fstat(owned.fd,&a)!=0 || !S_ISREG(a.st_mode) || a.st_size!=4LL*count)
        throw std::invalid_argument("Expected exact regular PCM spool");
    std::vector<float> pcm(count);
    auto* dst=reinterpret_cast<char*>(pcm.data());
    for(int i=0;i<4*count;) {
        check();
        auto n=::pread(owned.fd,dst+i,std::min(65536,4*count-i),i);
        if(n<0 && errno==EINTR) continue;
        if(n<=0) throw std::runtime_error("Short PCM spool");
        i+=static_cast<int>(n);
    }
    if(::fstat(owned.fd,&b)!=0 || a.st_size!=b.st_size ||
       a.st_mtim.tv_sec!=b.st_mtim.tv_sec || a.st_mtim.tv_nsec!=b.st_mtim.tv_nsec ||
       a.st_ctim.tv_sec!=b.st_ctim.tv_sec || a.st_ctim.tv_nsec!=b.st_ctim.tv_nsec)
        throw std::runtime_error("PCM spool changed during read");
    return pcm;
}
struct Session {
    std::mutex gate;
    const std::string model;
    const std::vector<float> pcm;
    const TinyLogicalMel mel;
    TinyDecodeSession decoder;
    Session(std::string path,int fd,int n,const Check& check):
      model(std::move(path)),pcm(snapshot(fd,n,check)),
      mel(n,[this](std::int64_t at,int size){
          return std::vector<float>(pcm.begin()+at,pcm.begin()+at+size);
      },check),decoder(model,check) {}
};
std::mutex registry;
std::shared_ptr<Session> active;
jlong generation=0, current=0;
bool opening=false;
std::shared_ptr<Session> acquire(jlong id) {
    std::lock_guard<std::mutex> lock(registry);
    if(id<=0 || id!=current || !active) throw std::invalid_argument("Stale trial session");
    return active;
}
struct Lease {
    std::shared_ptr<Session> session;
    std::unique_lock<std::mutex> lock;
    explicit Lease(jlong id):session(acquire(id)),lock(session->gate,std::try_to_lock) {
        if(!lock.owns_lock()) throw std::logic_error("Trial session busy");
        std::lock_guard<std::mutex> guard(registry);
        if(current!=id || active!=session) throw std::invalid_argument("Stale trial session");
    }
};
std::string path(JNIEnv* env,jstring value){
    if(!value) throw std::invalid_argument("Missing verified model path");
    const char* chars=env->GetStringUTFChars(value,nullptr);
    if(!chars) throw std::runtime_error("Unable to read model path");
    try { std::string p(chars); env->ReleaseStringUTFChars(value,chars); return p; }
    catch(...) { env->ReleaseStringUTFChars(value,chars); throw; }
}
Check callback(JNIEnv* env,jobject to) {
    if(!to) throw std::invalid_argument("Missing cancellation callback");
    auto cls=env->GetObjectClass(to);
    if(!cls) throw std::runtime_error("Missing callback class");
    auto method=env->GetMethodID(cls,"check","()V");
    env->DeleteLocalRef(cls);
    if(!method) throw std::runtime_error("Missing callback method");
    return [env,to,method] {
        env->CallVoidMethod(to,method);
        if(env->ExceptionCheck()) throw std::runtime_error("Trial cancelled");
    };
}
template<class R,class F> R handle(JNIEnv* env,R failure,F work) {
    try { return work(); }
    catch(const std::exception&) {
      if(!env->ExceptionCheck())
        if(auto cls=env->FindClass("java/lang/IllegalStateException"))
          env->ThrowNew(cls,"Classic native trial rejected the request.");
      return failure;
    }
}
jbyteArray bytes(JNIEnv* env,const void* ptr,std::size_t n) {
    auto out=env->NewByteArray(static_cast<jsize>(n));
    if(out && n) env->SetByteArrayRegion(out,0,static_cast<jsize>(n),static_cast<const jbyte*>(ptr));
    return out;
}
}
extern "C" JNIEXPORT jlong JNICALL Java_com_studiosubtitle_StudioClassicLongNative_open(
    JNIEnv* e,jobject,jstring model,jint fd,jint n,jobject ctrl) {
    return handle<jlong>(e,0,[&] {
        auto check=callback(e,ctrl); check();
        { std::lock_guard<std::mutex> lock(registry);
          if(opening || active || generation==std::numeric_limits<jlong>::max())
              throw std::logic_error("Trial model already open");
          opening=true;
        }
        try {
            auto session=std::make_shared<Session>(path(e,model),fd,n,check);
            check();
            std::lock_guard<std::mutex> lock(registry);
            active=std::move(session);current=++generation;opening=false;return current;
        } catch (...) { std::lock_guard<std::mutex> lock(registry); opening=false;throw; }
    });
}
extern "C" JNIEXPORT jbyteArray JNICALL Java_com_studiosubtitle_StudioClassicLongNative_decode(
    JNIEnv* e,jobject,jlong id,jlong offset,jint frames,jobject ctrl) {
    return handle<jbyteArray>(e,nullptr,[&] {
        Lease lease(id); auto check=callback(e,ctrl);check();
        auto& model=*lease.session;
        auto end=static_cast<jlong>(model.pcm.size()/160);
        if(offset<0||offset>=end||frames<1||frames>3000||frames>end-offset)
            throw std::invalid_argument("Invalid trial window");
        ctranslate2::models::WhisperOptions opt;
        opt.beam_size=1;opt.max_length=224;opt.return_scores=true;opt.return_no_speech_prob=true;
        auto r=model.decoder.decode(model.mel.window(offset,frames,check),{50258,50266,50359},opt,check);
        const auto& ids=r.sequences_ids.at(0);
        auto data=studio::classic::trial::encode(ids,r.scores.at(0),r.no_speech_prob,
                       ids.size()+4>=opt.max_length ? studio::classic::trial::capped : 0);
        check();return bytes(e,data.data(),data.size());
    });
}
extern "C" JNIEXPORT jbyteArray JNICALL Java_com_studiosubtitle_StudioClassicLongNative_text(
    JNIEnv* e,jobject,jlong id,jintArray input) {
    return handle<jbyteArray>(e,nullptr,[&] {
        Lease lease(id);
        if(!input||e->GetArrayLength(input)>448)throw std::invalid_argument("Invalid token list");
        std::vector<jint> ids(e->GetArrayLength(input));
        if(!ids.empty())e->GetIntArrayRegion(input,0,ids.size(),ids.data());
        if(e->ExceptionCheck()) return static_cast<jbyteArray>(nullptr);
        auto text=decode_tiny_text_bytes(lease.session->model+"/vocabulary.txt",{ids.begin(),ids.end()});
        if(text.size()>4096)throw std::invalid_argument("Trial cue too large");
        return bytes(e,text.data(),text.size());
    });
}
extern "C" JNIEXPORT jboolean JNICALL Java_com_studiosubtitle_StudioClassicLongNative_close(
    JNIEnv* e,jobject,jlong id) {
    return handle<jboolean>(e,JNI_FALSE,[&]() -> jboolean {
        auto s=acquire(id);
        std::unique_lock<std::mutex> gate(s->gate,std::try_to_lock);
        if(!gate.owns_lock())return JNI_FALSE;
        {
            std::lock_guard<std::mutex> lock(registry);
            if(current!=id||active!=s) throw std::invalid_argument("Stale trial session");
            current=0;
            // Retain exclusivity until destruction of the CT2 model completes.
            opening=true;
            active.reset();
        }
        s->decoder.try_close();
        gate.unlock();
        s.reset();
        { std::lock_guard<std::mutex> lock(registry);opening=false; }
        return JNI_TRUE;
    });
}
