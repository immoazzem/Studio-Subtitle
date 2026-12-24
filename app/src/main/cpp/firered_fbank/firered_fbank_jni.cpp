// Studio Subtitle isolated FireRedVAD 0.0.2 QA frontend.
// Kaldi-native-fbank 1.22.3 b09e686fe2084732ddd30d1ef80acfc0f13eaf01,
// Apache-2.0; upstream KissFFT febd4caeed32e33ad8b2e0bb5ea77542c40f18ec BSD-3-Clause.
#include <jni.h>
#include <cmath>
#include <stdexcept>
#include <vector>
#include "kaldi-native-fbank/csrc/online-feature.h"

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_studiosubtitle_StudioFidelityFireRedFeatures_nativeRawFbank(JNIEnv *env, jobject, jshortArray pcm) {
    auto exception=[&](const char* type,const char* message)->jfloatArray {
        if(!env->ExceptionCheck()) { auto cls=env->FindClass(type); if(cls)env->ThrowNew(cls,message); }
        return nullptr;
    };
    if(!pcm)return exception("java/lang/IllegalArgumentException","Missing FireRed PCM16.");
    const auto n=env->GetArrayLength(pcm);
    if(n<560||n>1920000)return exception("java/lang/IllegalArgumentException","Invalid FireRed PCM16 size.");
    try {
        std::vector<jshort> input(n);
        env->GetShortArrayRegion(pcm,0,n,input.data());
        if(env->ExceptionCheck())return nullptr;
        // Official KaldifeatFbank.__call__ passes int16 sample amplitudes,
        // not float values normalized by 32768. Exact Float32 representation.
        std::vector<float> wave(input.begin(),input.end());
        knf::FbankOptions opts;
        opts.frame_opts.samp_freq=16000;
        opts.frame_opts.frame_length_ms=25;
        opts.frame_opts.frame_shift_ms=10;
        opts.frame_opts.dither=0;
        opts.frame_opts.snip_edges=true;
        opts.mel_opts.num_bins=80;
        opts.mel_opts.debug_mel=false;
        knf::OnlineFbank fbank(opts);
        fbank.AcceptWaveform(16000,wave.data(),n);
        // The official package does not call InputFinished; no padded frame.
        const auto frames=fbank.NumFramesReady();
        if(frames!=(n-400)/160+1 || fbank.Dim()!=80)
            throw std::runtime_error("Native FireRed Kaldi geometry differs.");
        // Copy only complete measured frames. No time or spectral reconstruction.
        std::vector<float> result(static_cast<size_t>(frames)*80);
        for(int i=0;i<frames;++i) {
            const float* row=fbank.GetFrame(i);
            for(int j=0;j<80;++j){
                if(!std::isfinite(row[j]))throw std::runtime_error("Nonfinite native Kaldi feature.");
                result[static_cast<size_t>(i)*80+j]=row[j];
            }
        }
        auto out=env->NewFloatArray(static_cast<jsize>(result.size()));
        if(out)env->SetFloatArrayRegion(out,0,static_cast<jsize>(result.size()),result.data());
        return env->ExceptionCheck()?nullptr:out;
    } catch(const std::bad_alloc&) {
        return exception("java/lang/OutOfMemoryError","Bounded FireRed feature allocation failed.");
    } catch(const std::exception& e) {
        return exception("java/lang/IllegalStateException",e.what());
    }
}
