/* Included only by the disposable read-only PIE. No producer bytes or expected hash
 * enter this process. Encode the observed stream losslessly (including zero padding)
 * so the host can verify every byte without a multi-megabyte Binder result. */
#include <strings.h>
#define QA_PROVIDER "qa-retirement-provider.bin"
#define QA_LIMIT (4u*1024u*1024u)
struct qa_runs { unsigned n,len[96]; unsigned char value[96]; struct stat file; };
static int stage_uuid(const char *s) {
    if(strlen(s)!=36) return 0;
    for(unsigned i=0;i<36;i++) {
        if(i==8||i==13||i==18||i==23) { if(s[i]!='-')return 0; }
        else if(!((s[i]>='0'&&s[i]<='9')||(s[i]>='a'&&s[i]<='f')))return 0;
    }
    return 1;
}
static int ends(const char *s,const char *end) {
    size_t n=strlen(s),z=strlen(end);return n>=z && !strcasecmp(s+n-z,end);
}
static int relevant(const char *s) {
    return !strncmp(s,QA_PROVIDER,strlen(QA_PROVIDER)) || ends(s,".part") ||
        (!strncmp(s,".studio-model-restore-",strlen(".studio-model-restore-")) && strlen(s)>=8 && !strcmp(s+strlen(s)-8,".partial"));
}
static int unchanged(const struct stat *a,const struct stat *b) {
    return same(a,b) && a->st_nlink==b->st_nlink &&
        a->st_mtim.tv_sec==b->st_mtim.tv_sec && a->st_mtim.tv_nsec==b->st_mtim.tv_nsec &&
        a->st_ctim.tv_sec==b->st_ctim.tv_sec && a->st_ctim.tv_nsec==b->st_ctim.tv_nsec;
}
static int absent_at(int d,const char *name){
    struct stat x;
    if(fstatat(d,name,&x,AT_SYMLINK_NOFOLLOW)==0)return invalid("expected-absent");
    return errno==ENOENT?0:fail_errno("absent-child",errno);
}
static int inventory(DIR *dir,const char *expected) {
    int marker=0,observed=0,count=0;rewinddir(dir);
    for(;;) {
        errno=0;struct dirent *e=readdir(dir);
        if(!e){if(errno)return fail_errno("stage-readdir",errno);break;}
        if(++count>64)return invalid("stage-inventory-bound");
        if(!strcmp(e->d_name,WITNESS))marker++;
        if(relevant(e->d_name)) {
            if(!expected || strcmp(e->d_name,expected))return invalid("unexpected-stage-or-final");
            observed++;
        }
    }
    if(marker!=1 || observed!=(expected?1:0))return invalid("incomplete-stage-inventory");
    return 0;
}
static int collect(DIR *dir,const char *mode,const char *token,struct qa_runs *out) {
    int d=dirfd(dir),rc;
    char member[120];const char *name=NULL;
    if(token){
        int l=snprintf(member,sizeof(member),"%s.%s.part",QA_PROVIDER,token);
        if(l<0||(size_t)l>=sizeof(member))return invalid("stage-name-length");
        name=!strcmp(mode,"stage")?member:QA_PROVIDER;
    }
    if((rc=inventory(dir,name))!=0)return rc;
    if((rc=absent_at(d,!strcmp(mode,"final")?member:QA_PROVIDER))!=0)return rc;
    if(!name)return inventory(dir,NULL);
    int fd=openat(d,name,O_RDONLY|O_CLOEXEC|O_NONBLOCK|O_NOFOLLOW);
    if(fd<0)return fail_errno("open-stage",errno);
    struct stat first,last;
    if(fstat(fd,&first)<0)return fail_errno("stat-stage",errno);
    if(!S_ISREG(first.st_mode)||first.st_nlink!=1||first.st_size<=0||first.st_size>QA_LIMIT)
        return invalid("unqualified-stage-inode");
    unsigned char buf[16384];size_t n=0;
    for(;;){
        ssize_t z=read(fd,buf,sizeof(buf));if(z<0){if(errno==EINTR)continue;return fail_errno("read-stage",errno);}
        if(!z)break;
        if((size_t)z>QA_LIMIT-n)return invalid("stage-read-cap");
        n+=(size_t)z;
        for(ssize_t i=0;i<z;i++){
            if(!out->n||out->value[out->n-1]!=buf[i]){
                if(out->n>=96)return invalid("stage-code-bound");
                out->value[out->n]=buf[i];out->len[out->n]=0;out->n++;
            }
            out->len[out->n-1]++;
        }
    }
    if(n!=(size_t)first.st_size)return invalid("short-stage-read");
    if(fstat(fd,&last)<0)return fail_errno("recheck-fd",errno);
    if(!unchanged(&first,&last))return invalid("stage-changed-during-read");
    if((rc=inventory(dir,name))!=0)return rc;
    if(fstatat(d,name,&last,AT_SYMLINK_NOFOLLOW)<0)return fail_errno("recheck-stage-name",errno);
    if(!unchanged(&first,&last))return invalid("stage-name-changed");
    if(close(fd)<0)return fail_errno("close-stage",errno);
    out->file=last;
    return 0;
}
