/* Disposable x86_64 Pipeline only. The one held, no-follow FD supplies the
 * public-statx + GETVERSION tuple. No raw syscall, set-version, fallback,
 * traversal, directory scan, network, model loader, or mutations. */
#ifndef _GNU_SOURCE
#define _GNU_SOURCE 1
#endif
#include "../model-creation-witness-qa/witness.c"
#include <stdio.h>

#define QC_FIELDS 7

static int name_matches(const char *path,const int64_t *row) {
    struct stat named;
    struct statx x;
    public_statx_fn fn=(public_statx_fn)dlsym(RTLD_DEFAULT,"statx");
    // Name lookup is solely a comparison with the already-held original FD.
    if(fstatat(AT_FDCWD,path,&named,AT_SYMLINK_NOFOLLOW)!=0 ||
       !S_ISREG(named.st_mode) || named.st_nlink!=1 ||
       (int64_t)named.st_dev!=row[DEV] || (int64_t)named.st_ino!=row[INO] ||
       (int64_t)named.st_uid!=row[UID_] || !fn) return 0;
    memset(&x,0,sizeof(x));
    if(fn(AT_FDCWD,path,AT_SYMLINK_NOFOLLOW,STATX_BASIC_STATS|STATX_BTIME,&x)!=0)
        return 0;
    const unsigned need=STATX_INO|STATX_TYPE|STATX_UID|STATX_NLINK|STATX_BTIME;
    return (x.stx_mask&need)==need && S_ISREG(x.stx_mode) && x.stx_nlink==1 &&
        (int64_t)x.stx_ino==row[INO] && (int64_t)x.stx_uid==row[UID_] &&
        x.stx_btime.tv_sec==row[BSEC] && x.stx_btime.tv_nsec==row[BNS];
}

int qc_stamp(const char *path,int64_t out[QC_FIELDS]) {
    int64_t a[COUNT],b[COUNT];
    if(!path||!out) return 0;
    memset(out,0,QC_FIELDS*sizeof(*out));
    int fd=open(path,O_RDONLY|O_CLOEXEC|O_NOFOLLOW|O_NONBLOCK);
    if(fd<0) return 0;
    int ok=0;
    cw_snapshot(fd,a);
    if(valid(a) && a[UID_]==(int64_t)getuid() && getuid()==geteuid() &&
       name_matches(path,a)) {
        cw_snapshot(fd,b);
        if(cw_compare(a,b,1)==1 && name_matches(path,b)) {
            out[0]=a[DEV];out[1]=a[INO];out[2]=a[BSEC];out[3]=a[BNS];
            out[4]=a[GEN];out[5]=a[UID_];out[6]=a[FS];
            ok=1;
        }
    }
    if(close(fd)!=0) ok=0;
    if(!ok) memset(out,0,QC_FIELDS*sizeof(*out));
    return ok;
}

#ifdef __ANDROID__
JNIEXPORT jlongArray JNICALL Java_com_studiosubtitle_QualifiedCreation_snapshot
  (JNIEnv *j,jclass cls,jstring file) {
    (void)cls;
    if(!file || getuid()<10000)return NULL;
    const char *path=(*j)->GetStringUTFChars(j,file,NULL);
    if(!path)return NULL;
    int64_t v[QC_FIELDS]; jlong a[QC_FIELDS];
    int ok=qc_stamp(path,v);
    (*j)->ReleaseStringUTFChars(j,file,path);
    if(!ok)return NULL;
    for(int i=0;i<QC_FIELDS;i++)a[i]=(jlong)v[i];
    jlongArray result=(*j)->NewLongArray(j,QC_FIELDS);
    if(result)(*j)->SetLongArrayRegion(j,result,0,QC_FIELDS,a);
    return result;
}
#endif
