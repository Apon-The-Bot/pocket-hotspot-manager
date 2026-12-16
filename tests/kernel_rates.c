/* Real tc self-test. Only synthetic loopback peers in a private network namespace. */
#define _GNU_SOURCE
#include <arpa/inet.h>
#include <errno.h>
#include <net/if.h>
#include <sched.h>
#include <stdio.h>
#include <stdlib.h>
#include <sys/wait.h>
#include <time.h>
#include <unistd.h>

static void check(int ok, const char *what) {
    if (!ok) { perror(what); exit(2); }
}

static void execute(char *const args[]) {
    pid_t child=fork();
    check(child>=0,"fork");
    if (child==0) {
        execv(args[0],args);
        perror(args[0]);
        _exit(127);
    }
    int status=0;
    check(waitpid(child,&status,0)==child,"waitpid");
    if (!WIFEXITED(status) || WEXITSTATUS(status)) {
        fprintf(stderr,"%s failed (%d)\n",args[0],status);
        exit(3);
    }
}
#define RUN(...) execute((char *const[]){__VA_ARGS__,NULL})
#define TC "/system/bin/tc"

static const char *peers[]={"127.0.0.2","127.0.0.3"};
static double clock_sec(void) {
    struct timespec t;
    check(!clock_gettime(CLOCK_MONOTONIC,&t),"clock");
    return t.tv_sec+t.tv_nsec*1e-9;
}

static int endpoint(const char *ip, struct sockaddr_in *addr) {
    int fd=socket(AF_INET,SOCK_DGRAM,0);
    check(fd>=0,"socket");
    *addr=(struct sockaddr_in){.sin_family=AF_INET};
    check(inet_pton(AF_INET,ip,&addr->sin_addr)==1,"ip");
    socklen_t len=sizeof(*addr);
    check(!bind(fd,(void *)addr,len),"bind");
    check(!getsockname(fd,(void *)addr,&len),"getsockname");
    return fd;
}

int main(void) {
    check(!unshare(CLONE_NEWNET),"isolated netns");
    // No interface outside the isolated namespace is ever configured.
    RUN("/system/bin/ip","link","set","dev","lo","up");
    int tx[4],rx[4];
    for(int i=0;i<4;i++) {
        struct sockaddr_in from,to;
        tx[i]=endpoint(i%2?"127.0.0.1":peers[i/2],&from);
        rx[i]=endpoint(i%2?peers[i/2]:"127.0.0.1",&to);
        check(!connect(tx[i],(void *)&to,sizeof(to)),"connect");
    }
    const int limits[][4]={{0,0,0,0},{512,1000,1000,2000},{1000,2000,512,1000},{0,1000,512,0}};
    int failed=0;
    for(int round=0;round<4;round++) {
        if(round) {
            RUN(TC,"qdisc","add","dev","lo","clsact");
            for(int i=0;i<4;i++) {
                if(!limits[round][i]) continue;
                char rate[24];
                snprintf(rate,sizeof(rate),"%dkbit",limits[round][i]);
                RUN(TC,"filter","add","dev","lo",i%2?"egress":"ingress","protocol","ip",
                    "pref","1","u32","match","ip",i%2?"dst":"src",(char *)peers[i/2],
                    "action","police","rate",rate,"burst","8192","mtu","65535",
                    "conform-exceed","drop/continue");
            }
        }
        unsigned long bytes[4]={0};
        char packet[1000]={0};
        double start=clock_sec();
        while(clock_sec()-start<6.0) {
            for(int i=0;i<4;i++) {
                ssize_t s=send(tx[i],packet,sizeof(packet),0);
                check(s==sizeof(packet) || (s<0 && errno==ENOBUFS),"send");
                ssize_t len;
                while ((len=recv(rx[i],packet,sizeof(packet),MSG_DONTWAIT))>0)
                    bytes[i]+=len;
                check(len<0 && errno==EAGAIN,"recv");
            }
            usleep(500);
        }
        double duration=clock_sec()-start;
        for(int i=0;i<4;i++) {
            double rate=bytes[i]*8.0/1000/duration;
            int limit=limits[round][i];
            int ok=limit ? (rate>=limit*.88 && rate<=limit*1.05) : rate>2300;
            printf("kernel round %d: %c %s %d -> %.1f kbps %s\n",round,'A'+i/2,
                i%2?"down":"up",limit,rate,ok?"PASS":"FAIL");
            failed+=!ok;
        }
        fflush(stdout);
        if(round) RUN(TC,"qdisc","del","dev","lo","clsact");
    }
    return failed?1:0;
}
