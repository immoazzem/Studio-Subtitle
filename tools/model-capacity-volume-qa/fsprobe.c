/* No system-wide mount or settings changes. The only bytes of pressure go to an
 * 8 MiB tmpfs with our exact mount entry, not the parent device or a shared tmpfs. */
#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <grp.h>
#include <inttypes.h>
#include <limits.h>
#include <linux/magic.h>
#include <sched.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mount.h>
#include <sys/prctl.h>
#include <sys/stat.h>
#include <sys/statfs.h>
#include <sys/statvfs.h>
#include <unistd.h>

#define CAP (8u<<20)
#define LEFT (512u<<10)
#define TOTAL ((2u<<20)+37)
#define LABEL "studio-capacity-qa"
static void need(int ok,const char *what){if(!ok){int e=errno;fprintf(stderr,"HOLD %s (errno=%d: %s)\n",what,e,strerror(e));exit(2);}}
static struct stat st(const char *p){struct stat a;need(lstat(p,&a)==0,"stat");return a;}
static struct statvfs sv(void){ struct statvfs v;need(statvfs(".",&v)==0,"statvfs");return v;}
static uint64_t avail(void){struct statvfs v=sv();return (uint64_t)v.f_bavail*v.f_frsize;}
static void guard(void){
    char root[PATH_MAX],buf[8192];need(getcwd(root,sizeof(root))!=NULL && !strchr(root,' '),"mount path");struct statfs fs;
    need(statfs(".",&fs)==0 && fs.f_type==TMPFS_MAGIC && st(".").st_dev!=st("..").st_dev,"not a dedicated tmpfs device");
    struct statvfs v=sv();need((uint64_t)v.f_blocks*v.f_frsize==CAP && v.f_files==256 && v.f_frsize>=512 && v.f_frsize<=65536,"volume size/inodes");
    FILE *m=fopen("/proc/self/mountinfo","r");need(m!=NULL,"mountinfo");int hits=0;
    while(fgets(buf,sizeof(buf),m)){char path[PATH_MAX];if(sscanf(buf,"%*s %*s %*s %*s %4095s",path)==1 && !strcmp(path,root) && strstr(buf," - tmpfs "LABEL" ")!=NULL)hits++;}
    fclose(m);need(hits==1,"wrong mount identity");
}
static void all(int fd,const unsigned char *b,size_t n){while(n){ssize_t w=write(fd,b,n);if(w<0 && errno==EINTR)continue;need(w>0,"write pressure");b+=w;n-=(size_t)w;}}
static void fill(const char *candidate){
    guard();struct stat root=st("."),a=st(candidate),p=st("fixture-pressure"),s=st("source.bin");
    need(S_ISREG(a.st_mode) && a.st_nlink==2 && a.st_size==0 && a.st_dev==root.st_dev &&
         S_ISREG(p.st_mode) && p.st_nlink==1 && p.st_size==0 && p.st_dev==root.st_dev &&
         S_ISREG(s.st_mode) && s.st_nlink==1 && s.st_size==TOTAL && s.st_dev==root.st_dev,"wrong disposable file");
    char anchored[PATH_MAX];size_t len=strlen(candidate);
    need(len>14 && len+8<sizeof(anchored) && !strcmp(candidate+len-14,"/candidate.bin"),"unrecognised output file");
    memcpy(anchored,candidate,len);memcpy(anchored+len,".anchor",8);struct stat anchor=st(anchored);
    need(S_ISREG(anchor.st_mode) && anchor.st_dev==a.st_dev && anchor.st_ino==a.st_ino,"wrong candidate anchor");
    int dest=open(candidate,O_WRONLY|O_NOFOLLOW),pressure=open("fixture-pressure",O_WRONLY|O_NOFOLLOW),src=open("source.bin",O_RDONLY|O_NOFOLLOW);
    need(src>=0 && dest>=0 && pressure>=0,"open isolated existing files");
    uint64_t old=avail();need(old>LEFT && old<=CAP,"invalid initial space");uint64_t target=old-LEFT;
    unsigned char b[65536];memset(b,0x52,sizeof(b));
    for(uint64_t n=0;n<target;){size_t k=(target-n)<sizeof(b)?(size_t)(target-n):sizeof(b);all(pressure,b,k);n+=k;}
    need(fsync(pressure)==0 && close(pressure)==0 && avail()==LEFT,"failed to leave exact bounded headroom");
    uint64_t written=0;int error=0;
    for(;;){ssize_t n=read(src,b,sizeof(b));if(n<0 && errno==EINTR)continue;need(n>0,"unexpected success/short source");size_t off=0;
        while(off<(size_t)n){ssize_t w=write(dest,b+off,(size_t)n-off);if(w<0 && errno==EINTR)continue;
            if(w<0){error=errno;break;}need(w>0,"stalled write");off+=(size_t)w;written+=(uint64_t)w;}
        if(error)break;
    }
    need(error==ENOSPC && written==LEFT && avail()==0,"wrong kernel failure, prefix or capacity");
    need(fsync(dest)==0 && close(dest)==0 && close(src)==0 && st(candidate).st_size==LEFT,"force failed prefix");
    printf("KERNEL_WRITE errno=%d ENOSPC bytes=%"PRIu64" capacity=%u headroom_before=%u available_after=%"PRIu64" pressure=%"PRIu64" device=%ju\n",
           error,written,CAP,LEFT,avail(),target,(uintmax_t)root.st_dev);
}
static void launch(const char *vol,const char *script){
    char old[128],newns[128],opts[140];struct stat v=st(vol);need(S_ISDIR(v.st_mode) && v.st_nlink==2,"new staging directory");
    ssize_t na=readlink("/proc/self/ns/mnt",old,sizeof(old)-1);need(na>0,"parent namespace");old[na]=0;
    need(unshare(CLONE_NEWNS)==0,"private mount namespace unavailable");ssize_t nb=readlink("/proc/self/ns/mnt",newns,sizeof(newns)-1);
    need(nb>0,"child namespace");newns[nb]=0;need(strcmp(old,newns)!=0,"still in parent mount namespace");
    need(mount(NULL,"/",NULL,MS_REC|MS_PRIVATE,NULL)==0,"private propagation unavailable");
#if defined(__ANDROID__) || defined(CAPACITY_ANDROID_SHELL)
    uid_t uid=2000;gid_t gid=2000;
#else
    uid_t uid=v.st_uid;gid_t gid=v.st_gid;
#endif
    int n=snprintf(opts,sizeof(opts),"size=%u,nr_inodes=256,mode=0700,uid=%u,gid=%u",CAP,(unsigned)uid,(unsigned)gid);
    need(n>0 && (size_t)n<sizeof(opts),"mount options");
    need(mount(LABEL,vol,"tmpfs",MS_NOSUID|MS_NODEV|MS_NOEXEC,opts)==0,"cannot mount disposable tmpfs");
    need(chdir(vol)==0,"chdir");guard();need(avail()==CAP,"not empty");
    if(geteuid()!=uid || getegid()!=gid){
        need(setgroups(0,NULL)==0 && setresgid(gid,gid,gid)==0 && setresuid(uid,uid,uid)==0,"drop bootstrap privileges");
    }
    need(geteuid()==uid && getegid()==gid && prctl(PR_SET_NO_NEW_PRIVS,1,0,0,0)==0,"test identity");
    printf("ISOLATED namespace=%s parent_namespace=%s device=%ju parent_device=%ju capacity=%u uid=%u\n",newns,old,(uintmax_t)st(".").st_dev,(uintmax_t)st("..").st_dev,CAP,(unsigned)geteuid());fflush(stdout);
#if defined(__ANDROID__) || defined(CAPACITY_ANDROID_SHELL)
    execl("/system/bin/sh","sh",script,(char*)0);
#else
    execl("/bin/sh","sh",script,(char*)0);
#endif
    need(0,"exec test script");
}
int main(int argc,char **argv){
    if(argc==4 && !strcmp(argv[1],"mount"))launch(argv[2],argv[3]);
    else if(argc==2 && !strcmp(argv[1],"inspect")){guard();printf("VOLUME capacity=%u available=%"PRIu64"\n",CAP,avail());}
    else if(argc==3 && !strcmp(argv[1],"fill"))fill(argv[2]);
    else need(0,"invalid arguments");
    return 0;
}
