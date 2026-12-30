/* Disposable diagnostic only. Open one app-selected, bounded QA path read-only.
 * The marker contents are not passed to this process. Preserve errno at each syscall.
 * No writes, traversal, permission requests, mount operations or special shell identity. */
#define _GNU_SOURCE
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <inttypes.h>
#include <stdio.h>
#include <string.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <unistd.h>

#define WITNESS ".qa-volume-witness-v1"
#define NEGATIVE ".qa-volume-absent-control-v1"
#if defined(QA_VOLUME_HOST_CONTROL) && defined(__ANDROID__)
#error host fixture path override must not be present on Android
#endif
static int fail_errno(const char *op,int saved) {
    printf("ERR %s %d %ld %ld\n",op,saved,(long)getpid(),(long)getuid());return 41;
}
static int invalid(const char *op) {printf("INVALID %s\n",op); return 42;}
#ifndef QA_VOLUME_HOST_CONTROL
static int digits(const char *p,size_t len) {
    if(!len||len>10) return 0;
    for(size_t i=0;i<len;i++) if(p[i]<'0'||p[i]>'9') return 0;
    return 1;
}
static int allowed(const char *p) {
    const char *suffix="/Android/data/com.studiosubtitle/files/studio-models";
    const char *s=strstr(p,suffix);
    if(strlen(p)>300 || p[0]!='/' || strstr(p,"..")||strstr(p,"//")) return 0;
    if(!strcmp(p,"/data/data/com.studiosubtitle/files/studio/studio-models")) return 1;
    const char *f="/data/user/";const char *q="/com.studiosubtitle/files/studio/studio-models";
    if(!strncmp(p,f,strlen(f))) {s=strstr(p+strlen(f),q);return s&&!strcmp(s,q)&&digits(p+strlen(f),(size_t)(s-p-strlen(f)));}
    if(!s||strcmp(s,suffix))return 0;
    f="/storage/emulated/";
    if(!strncmp(p,f,strlen(f))) return digits(p+strlen(f),(size_t)(s-p-strlen(f)));
    f="/storage/";
    if(strncmp(p,f,strlen(f)) || s<=p+strlen(f) || (size_t)(s-p-strlen(f))>64) return 0;
    for(const char *i=p+strlen(f);i<s;i++)
        if(!((*i>='0'&&*i<='9')||(*i>='A'&&*i<='Z')||(*i>='a'&&*i<='z')||*i=='-'))return 0;
    return 1;
}
#endif
static int same(const struct stat *a,const struct stat *b) {
    return a->st_dev==b->st_dev && a->st_ino==b->st_ino && a->st_size==b->st_size &&
           a->st_mode==b->st_mode;
}
#include "stage_inventory.h"
int main(int argc,char **argv) {
    const char *mode=NULL,*token=NULL;
    if(argc==3 && !strcmp(argv[2],"quiet"))mode=argv[2];
    else if(argc==4 && (!strcmp(argv[2],"stage")||!strcmp(argv[2],"final")) && stage_uuid(argv[3])){mode=argv[2];token=argv[3];}
    else if(argc!=2)return invalid("usage");
#ifndef QA_VOLUME_HOST_CONTROL
    if(getuid()<10000 || !allowed(argv[1])) return invalid("scope");
#endif
    int d=open(argv[1],O_DIRECTORY|O_NOFOLLOW|O_RDONLY|O_CLOEXEC);
    if(d<0)return fail_errno("open-dir",errno);
    struct stat ds,fs,last;
    if(fstat(d,&ds)<0)return fail_errno("fstat-dir",errno);
    int f=openat(d,WITNESS,O_RDONLY|O_CLOEXEC|O_NOFOLLOW|O_NONBLOCK);
    if(f<0)return fail_errno("open-witness",errno);
    if(fstat(f,&fs)<0)return fail_errno("fstat-witness",errno);
    if(!S_ISREG(fs.st_mode)||fs.st_size!=48)return invalid("file-shape");
    unsigned char b[49];size_t n=0;
    while(n<sizeof(b)){
        ssize_t r=read(f,b+n,sizeof(b)-n);
        if(r<0){if(errno==EINTR)continue;return fail_errno("read-witness",errno);}
        if(r==0)break;
        n+=(size_t)r;
    }
    if(n!=48)return invalid("read-extent");
    if(fstatat(d,WITNESS,&last,AT_SYMLINK_NOFOLLOW)<0)return fail_errno("recheck-witness",errno);
    if(!same(&fs,&last))return invalid("file-changed");
    if(close(f)<0)return fail_errno("close-witness",errno);
    DIR *dir=fdopendir(d);
    if(!dir)return fail_errno("fdopendir",errno);
    int found=0,count=0;
    for(;;){
        errno=0;struct dirent *entry=readdir(dir);
        if(!entry){if(errno)return fail_errno("readdir",errno);break;}
        if(++count>64)return invalid("inventory-bound");
        if(!strcmp(entry->d_name,WITNESS))found++;
    }
    if(found!=1)return invalid("witness-not-listed");
    if(fstatat(d,NEGATIVE,&last,AT_SYMLINK_NOFOLLOW)==0)return invalid("negative-exists");
    const int missing=errno;
    if(missing!=ENOENT)return fail_errno("negative-lookup",missing);
    struct qa_runs runs={0};
    if(mode) {
        int rc=collect(dir,mode,token,&runs);if(rc)return rc;
        if(fstatat(d,WITNESS,&last,AT_SYMLINK_NOFOLLOW)<0)return fail_errno("recheck-witness",errno);
        if(!unchanged(&fs,&last))return invalid("witness-changed-during-inventory");
    }
    if(lstat(argv[1],&last)<0)return fail_errno("recheck-dir",errno);
    if(!S_ISDIR(last.st_mode)||ds.st_dev!=last.st_dev||ds.st_ino!=last.st_ino)return invalid("dir-changed");
    if(closedir(dir)<0)return fail_errno("closedir",errno);
    printf("OK %ld %ld %ju %ju %ju %ju %zu %d ",(long)getpid(),(long)getuid(),
           (uintmax_t)ds.st_dev,(uintmax_t)ds.st_ino,(uintmax_t)fs.st_dev,(uintmax_t)fs.st_ino,n,missing);
    for(size_t i=0;i<n;i++) printf("%02x",b[i]);
    putchar('\n');
    if(mode) {
        if(!token)printf("TREE quiet EMPTY\n");
        else {
            printf("TREE %s %ju %ju %jd ",mode,(uintmax_t)runs.file.st_dev,(uintmax_t)runs.file.st_ino,(intmax_t)runs.file.st_size);
            for(unsigned i=0;i<runs.n;i++)printf("%s%u:%02x",i?",":"",runs.len[i],runs.value[i]);
            putchar('\n');
        }
    }
    return 0;
}
