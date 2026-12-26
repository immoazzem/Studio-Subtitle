/* CI-only observer. Never decides whether ggml aborts, never substitutes a decoder result.
 * Rendezvous only AFTER ggml has computed a CPU node during the real Whisper call. */
#include <stdatomic.h>
#include <stdio.h>
#include <unistd.h>
#define DIR "/data/user/0/com.studiosubtitle/cache/native-stop-qa/"
static atomic_int active, call_count, node_count;
static void mark(const char *key, int call, int value) {
    char path[220]; snprintf(path,sizeof(path), DIR "%s-%d",key,call);
    FILE *f=fopen(path,"w"); if(f){fprintf(f,"%d\n",value); fclose(f);}
}
void ssqa_enter(void) {
    atomic_fetch_add(&call_count,1); atomic_store(&node_count,0); atomic_store(&active,1);
}
void ssqa_exit(int status) {
    atomic_store(&active,0); mark("result",atomic_load(&call_count),status);
}
void ssqa_closed(void) { mark("closed",atomic_load(&call_count),atomic_load(&node_count)); }
void ssqa_aborted(void) { if(atomic_load(&active)) mark("aborted",atomic_load(&call_count),atomic_load(&node_count)); }
void ssqa_node(void) {
    if(!atomic_load(&active)) return;
    int call=atomic_load(&call_count), n=atomic_fetch_add(&node_count,1)+1;
    if(n>2) return;
    mark(n==1 ? "node1" : "node2",call,n);
    if(call!=1) return;
    char path[220]; snprintf(path,sizeof(path), DIR "release%d-%d",n,call);
    for(int i=0;i<2500 && access(path,F_OK)!=0;i++) usleep(20000);
}