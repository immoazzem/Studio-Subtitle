/* Host-only exact descriptor creation witness, using the previous qualified primitive.
 * Opens only the named generated fixture; never mutates filesystem state. */
#define _GNU_SOURCE 1
#include "../model-creation-witness-qa/witness.c"
#include <stdio.h>
#include <stdlib.h>
#include <inttypes.h>
int main(int argc,char **argv){
    if(argc!=2)return 2;
    int fd=open(argv[1],O_RDONLY|O_NOFOLLOW|O_NONBLOCK|O_CLOEXEC);
    if(fd<0)return 3;
    int64_t a[COUNT],b[COUNT];struct stat named;struct statx sx;int status=4;
    cw_snapshot(fd,a);cw_snapshot(fd,b);
    if(!valid(a)||!valid(b)||memcmp(a,b,sizeof(a))!=0||a[UID_]!=(int64_t)getuid())goto out;
    if(lstat(argv[1],&named)!=0||!S_ISREG(named.st_mode)||named.st_nlink!=1||
       (int64_t)named.st_dev!=a[DEV]||(int64_t)named.st_ino!=a[INO])goto out;
    memset(&sx,0,sizeof(sx));
    if(statx(AT_FDCWD,argv[1],AT_SYMLINK_NOFOLLOW,STATX_INO|STATX_BTIME,&sx)!=0||
       (sx.stx_mask&(STATX_INO|STATX_BTIME))!=(STATX_INO|STATX_BTIME)||
       (int64_t)sx.stx_ino!=a[INO]||sx.stx_btime.tv_sec!=a[BSEC]||sx.stx_btime.tv_nsec!=a[BNS])goto out;
    printf("%" PRId64 " %" PRId64 " %" PRId64 " %" PRId64 " %" PRId64 " %" PRId64 " %" PRId64 "\n",
           a[DEV],a[INO],a[BSEC],a[BNS],a[GEN],a[UID_],a[FS]);status=0;
out:
    close(fd);return status;
}
