#define HOST_TEST
#include "../android/network-engine/meter.c"
#define CHECK(test) do { if (!(test)) return __LINE__; } while (0)

/* The freestanding WebAssembly test has no C runtime. */
void *memset(void *dst, int value, __SIZE_TYPE__ size) {
    volatile u8 *bytes = dst;
    while (size--) *bytes++ = (u8)value;
    return dst;
}

int run(void) {
    struct peer a = {0}, b = {0};
    u8 frame[34] = {0};
    frame[12] = 8;
    frame[14] = 0x45;
    frame[6] = 2;
    frame[0] = 4;
    frame[26] = 10;
    frame[30] = 192;
    CHECK(identify(&a, frame, 30, UP));
    CHECK(identify(&b, frame, 30, DOWN));
    CHECK(a.mac[0] == 2 && a.client[0] == 10 && a.server[0] == 192);
    CHECK(b.mac[0] == 4 && b.client[0] == 192 && b.server[0] == 10);
    frame[12] = 0x86;
    CHECK(!identify(&a, frame, 30, UP));

    struct meter m[4] = {0};
    /* A up/down 512 kbps / 1 Mbps, B up/down 1 Mbps / 2 Mbps */
    u32 rates[4] = {64000,125000,125000,250000};
    struct policy p[4];
    for (int i=0; i<4; i++)
        p[i] = (struct policy){70000000000ULL,rates[i],4000,0,1};
    /* Offer 8 Mbps to each direction for 60 seconds at the same time. */
    for (u64 ms=1; ms<=60000; ms++) {
        for (int i=0; i<4; i++) {
            int result = decide(&m[i], &p[i], ms*1000000ULL, 1000);
            CHECK(result == NEXT || result == DROP);
        }
    }
    for (int i=0; i<4; i++) {
        CHECK(m[i].offered == 60000000);
        CHECK(m[i].passed + m[i].limited == m[i].offered);
        CHECK(m[i].passed >= 60*rates[i] && m[i].passed <= 60*rates[i]+4000);
    }
    p[0].blocked = 1;
    CHECK(decide(&m[0],&p[0],61000000000ULL,1500) == DROP);
    CHECK(m[0].blocked == 1500 && !m[1].blocked);
    p[0].blocked = 0;
    p[0].bytes_per_second = 0;
    CHECK(decide(&m[0],&p[0],62000000000ULL,1500) == NEXT);
    p[0].generation++;
    p[0].bytes_per_second = 10000;
    CHECK(decide(&m[0],&p[0],63000000000ULL,4000) == NEXT);
    CHECK(decide(&m[0],&p[0],63000000000ULL,1) == DROP);
    p[0].blocked = 1;
    CHECK(decide(&m[0],&p[0],p[0].expires_ns,1500) == NEXT);
    return 0;
}
