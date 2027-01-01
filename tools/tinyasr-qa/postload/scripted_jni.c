/* Test double only. No recognition engine or weights. Forward the unchanged production JNI
 * declarations to a per-test scripted Kotlin observer using the default application classloader. */
#include <jni.h>
#define SYM(n) Java_com_studiosubtitle_StudioTinyAsrNative_##n
#define PREP(name, sig, fail) jclass cls=(*e)->FindClass(e,"com/studiosubtitle/PostLoadScript"); if(!cls) return fail; jmethodID m=(*e)->GetStaticMethodID(e,cls,name,sig); if(!m) return fail
JNIEXPORT jlong JNICALL SYM(open)(JNIEnv *e,jobject self,jstring a,jstring v,jint t) {
    PREP("open","(Ljava/lang/String;Ljava/lang/String;I)J",0);
    return (*e)->CallStaticLongMethod(e,cls,m,a,v,t);
}
JNIEXPORT jlong JNICALL SYM(newFile)(JNIEnv *e,jobject self,jlong model) {
    PREP("newFile","(J)J",0); return (*e)->CallStaticLongMethod(e,cls,m,model);
}
JNIEXPORT void JNICALL SYM(push)(JNIEnv *e,jobject self,jlong session,jfloatArray pcm) {
    PREP("push","(J[F)V",); (*e)->CallStaticVoidMethod(e,cls,m,session,pcm);
}
JNIEXPORT jbyteArray JNICALL SYM(next)(JNIEnv *e,jobject self,jlong session) {
    PREP("next","(J)[B",NULL); return (jbyteArray)(*e)->CallStaticObjectMethod(e,cls,m,session);
}
#define VOID_FN(n) JNIEXPORT void JNICALL SYM(n)(JNIEnv *e,jobject self,jlong x){PREP(#n,"(J)V",);(*e)->CallStaticVoidMethod(e,cls,m,x);}
VOID_FN(finish)
VOID_FN(closeFile)
VOID_FN(closeModel)
