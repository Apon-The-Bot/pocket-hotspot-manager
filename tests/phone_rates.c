/* Android socket test for the shared meter. No elevated privileges or live hooks. */
#define HOST_TEST
#include "../android/network-engine/meter.c"
#include <arpa/inet.h>
#include <stdio.h>
#include <stdlib.h>
#include <time.h>
#include <unistd.h>

static u64 now_ns(void) {
    struct timespec t;
    if (clock_gettime(CLOCK_MONOTONIC, &t)) exit(2);
    return (u64)t.tv_sec * 1000000000 + t.tv_nsec;
}

static void checked(int ok, const char *name) {
    if (!ok) { perror(name); exit(2); }
}

enum { COUNT = 4, PACKET = 1000 };
static const char *names[] = {"A up", "A down", "B up", "B down"};

int main(void) {
    // Separate connected UDP socket pairs reject packets from other sources.
    int rx[COUNT], tx[COUNT];
    struct timeval timeout = {.tv_sec = 1};
    for (int i=0; i<COUNT; i++) {
        rx[i] = socket(AF_INET, SOCK_DGRAM, 0);
        tx[i] = socket(AF_INET, SOCK_DGRAM, 0);
        checked(rx[i]>=0 && tx[i]>=0, "socket");
        struct sockaddr_in addr = {.sin_family=AF_INET, .sin_addr.s_addr=htonl(INADDR_LOOPBACK)};
        socklen_t len=sizeof(addr);
        checked(!bind(rx[i],(void *)&addr,len), "bind");
        checked(!getsockname(rx[i],(void *)&addr,&len), "receiver");
        checked(!connect(tx[i],(void *)&addr,len), "connect sender");
        checked(!getsockname(tx[i],(void *)&addr,&len), "sender");
        checked(!connect(rx[i],(void *)&addr,len), "connect receiver");
        checked(!setsockopt(rx[i],SOL_SOCKET,SO_RCVTIMEO,&timeout,sizeof(timeout)), "timeout");
    }

    const u32 profiles[][COUNT]={{0,0,0,0},{512,1000,1000,2000},{1000,2000,512,1000},{0,1000,512,0}};
    struct meter meters[COUNT]={0};
    int failures=0;
    for (unsigned trial=0; trial<sizeof(profiles)/sizeof(profiles[0]); trial++) {
        u64 received[COUNT]={0}, before[COUNT];
        struct policy policies[COUNT];
        u64 start=now_ns(), end=start+6000000000ULL;
        for (int i=0; i<COUNT; i++) {
            before[i]=meters[i].passed;
            policies[i]=(struct policy){end+1000000000ULL, profiles[trial][i]*125,8000,0,trial+1};
        }
        unsigned char data[PACKET]={0};
        while (now_ns()<end) {
            for (int i=0; i<COUNT; i++) {
                if (decide(&meters[i], &policies[i], now_ns(), PACKET)==DROP) continue;
                checked(send(tx[i], data, PACKET, 0)==PACKET,"send");
                checked(recv(rx[i], data, PACKET, 0)==PACKET,"recv");
                received[i]+=PACKET;
            }
            usleep(1200);
        }
        double duration=(now_ns()-start)/1e9;
        for (int i=0; i<COUNT; i++) {
            double rate=received[i]*8.0/1000/duration;
            u32 limit=profiles[trial][i];
            int valid=received[i]==meters[i].passed-before[i] &&
                (limit ? (rate>=0.95*limit && rate<=1.05*limit) : rate>2200);
            printf("round=%u %s target=%u measured=%.1f kbps %s\n",
                trial,names[i],limit,rate,valid?"PASS":"FAIL");
            failures+=!valid;
        }
        fflush(stdout);
    }
    return failures ? 1 : 0;
}
