#define _GNU_SOURCE
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

// Test observer only. All other renames (including the unarmed fixture seed)
// go straight to libc. Never substitute a file, change flags, or fake success.
static int match(const char *src, const char *dst, const char **root_out) {
    const char *root = getenv("TRACK_GATE_ROOT");
    char from[PATH_MAX], to[PATH_MAX], armed[PATH_MAX];
    if (!root || snprintf(to,sizeof to,"%s/files/studio/projects/subject.ja-head",root) >= (int)sizeof to ||
        snprintf(from,sizeof from,"%s.pending",to) >= (int)sizeof from ||
        snprintf(armed,sizeof armed,"%s/armed",root) >= (int)sizeof armed) return 0;
    if (strcmp(src,from) || strcmp(dst,to) || access(armed,F_OK)) return 0;
    *root_out=root;
    return 1;
}
static void hold(const char *root) {
    char tmp[PATH_MAX], ack[PATH_MAX];
    if (snprintf(tmp,sizeof tmp,"%s/ack.tmp",root) >= (int)sizeof tmp ||
        snprintf(ack,sizeof ack,"%s/ack",root) >= (int)sizeof ack) _exit(90);
    int fd=open(tmp,O_WRONLY|O_CREAT|O_EXCL,0600);
    if (fd<0 || dprintf(fd,"%ld\n",(long)getpid())<0 || close(fd) || link(tmp,ack)) _exit(91);
    // Supervisor must independently establish the file state and SIGKILL this JVM.
    sleep(150);
    _exit(92);
}
int rename(const char *src, const char *dst) {
    int (*next)(const char *, const char *) = dlsym(RTLD_NEXT,"rename");
    if (!next) { errno=ENOSYS; return -1; }
    const char *root=NULL, *point=getenv("TRACK_GATE_POINT");
    int observed=point && match(src,dst,&root);
    if (observed && !strcmp(point,"before")) hold(root);
    int rc=next(src,dst);
    int saved=errno;
    if (!rc && observed && !strcmp(point,"after")) hold(root);
    errno=saved;
    return rc;
}
