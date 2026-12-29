/* Read-only descriptor-based diagnostic. No set-version ioctl, raw syscall,
 * publication code, path discovery, or fallback to ctime/mtime. */
#ifndef _GNU_SOURCE
#define _GNU_SOURCE 1
#endif
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <linux/fs.h>
#include <linux/stat.h>
#include <stdint.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/stat.h>
#include <sys/vfs.h>
#include <unistd.h>
enum { FERR,DEV,INO,LINKS,MODE,UID_,GERR,GEN,XERR,MASK,BSEC,BNS,XINO,FS,COUNT };
typedef int (*public_statx_fn)(int, const char *, int, unsigned int, struct statx *);
void cw_snapshot(int fd,int64_t *v) {
    struct stat st; struct statfs fs; struct statx x; uint32_t gen[2]={0,0};
    memset(v,0,COUNT*sizeof(*v));
    if(fstat(fd,&st) != 0){v[FERR]=errno; return;}
    v[DEV]=(int64_t)st.st_dev; v[INO]=(int64_t)st.st_ino; v[LINKS]=st.st_nlink;
    v[MODE]=st.st_mode; v[UID_]=st.st_uid;
    if(fstatfs(fd,&fs)==0) v[FS]=(uint32_t)fs.f_type;
    if(!S_ISREG(st.st_mode)) {v[GERR]=v[XERR]=EINVAL; return;}
    if(ioctl(fd,FS_IOC_GETVERSION,gen)==0) v[GEN]=gen[0]; else v[GERR]=errno;
    /* Bionic has a public libc entry point from API 30. Older systems are
     * explicitly reported as unavailable, never sent a synthetic syscall. */
    public_statx_fn fn=(public_statx_fn)dlsym(RTLD_DEFAULT,"statx");
    if(!fn){v[XERR]=ENOSYS;return;}
    memset(&x,0,sizeof(x));
    if(fn(fd,"",AT_EMPTY_PATH,STATX_BASIC_STATS|STATX_BTIME,&x)!=0){v[XERR]=errno;return;}
    v[MASK]=x.stx_mask; v[XINO]=(int64_t)x.stx_ino;
    if((x.stx_mask&STATX_BTIME)!=0){v[BSEC]=x.stx_btime.tv_sec; v[BNS]=x.stx_btime.tv_nsec;}
}
static int valid(const int64_t *a) {
    const unsigned required=STATX_INO|STATX_BTIME|STATX_TYPE;
    return !a[FERR] && a[DEV]>0 && a[INO]>0 && a[LINKS]==1 && S_ISREG(a[MODE])
        && a[UID_]>=0 && !a[GERR] && a[GEN]>0 && (uint64_t)a[GEN]<=UINT32_MAX
        && !a[XERR] && (a[MASK]&required)==required && a[BSEC]>0
        && a[BNS]>0 && a[BNS]<1000000000 && a[XINO]==a[INO] && a[FS]!=0;
}
/* 0 HOLD: missing evidence, or an equal tuple without independent continuity.
 * 1 consistent with an independently known fixture lifecycle (NOT authority).
 * 2 observed difference; never a signal to adopt a file. No transition writes. */
int cw_compare(const int64_t *a,const int64_t *b,int known) {
    if(!valid(a)||!valid(b)) return 0;
    if(a[DEV]!=b[DEV]||a[INO]!=b[INO]||a[UID_]!=b[UID_]||a[FS]!=b[FS]
            ||a[GEN]!=b[GEN]||a[BSEC]!=b[BSEC]||a[BNS]!=b[BNS]) return 2;
    return known==1 ? 1 : 0;
}
#ifdef __ANDROID__
#include <jni.h>
JNIEXPORT jlongArray JNICALL Java_com_studiosubtitle_creationqa_WitnessRun_snapshot
  (JNIEnv *j,jclass cls,jint fd){
    int64_t vals[COUNT]; jlong tmp[COUNT]; (void)cls;
    cw_snapshot((int)fd,vals);
    for(int i=0;i<COUNT;i++)tmp[i]=(jlong)vals[i];
    jlongArray out=(*j)->NewLongArray(j,COUNT);
    if(out)(*j)->SetLongArrayRegion(j,out,0,COUNT,tmp);
    return out;
}
JNIEXPORT jint JNICALL Java_com_studiosubtitle_creationqa_WitnessRun_compare
  (JNIEnv *j,jclass cls,jlongArray aa,jlongArray bb,jint known){
    jlong av[COUNT],bv[COUNT]; int64_t a[COUNT],b[COUNT]; (void)cls;
    if(!aa||!bb||(*j)->GetArrayLength(j,aa)!=COUNT||(*j)->GetArrayLength(j,bb)!=COUNT) return 0;
    (*j)->GetLongArrayRegion(j,aa,0,COUNT,av); if((*j)->ExceptionCheck(j))return 0;
    (*j)->GetLongArrayRegion(j,bb,0,COUNT,bv); if((*j)->ExceptionCheck(j))return 0;
    for(int i=0;i<COUNT;i++){a[i]=av[i];b[i]=bv[i];}
    return cw_compare(a,b,known);
}
#endif
