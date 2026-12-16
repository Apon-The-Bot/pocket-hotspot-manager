/* Standalone tc direct-action prototype. No loader or attachment.
 * Scope: explicitly enrolled IPv4 peer + test server on the Soft AP only.
 * All addresses in wire order. Expire rules on CLOCK_MONOTONIC time.
 */
#ifdef HOST_TEST
#include <stdint.h>
typedef uint64_t u64;
typedef uint32_t u32;
typedef uint8_t u8;
#else
#include <linux/bpf.h>
typedef __u64 u64;
typedef __u32 u32;
typedef __u8 u8;
#endif

enum { NEXT = -1, DROP = 2, UP = 0, DOWN = 1 };
struct peer {
    u32 iface;
    u8 mac[6];
    u8 dir;
    u8 reserved;
    u8 client[4];
    u8 server[4];
};
struct policy {
    u64 expires_ns;
    u32 bytes_per_second; /* 0 = unlimited */
    u32 burst_bytes;
    u32 blocked;
    u32 generation;
};
struct meter {
    u64 offered, passed, blocked, limited;
    u64 credit, last_ns;
    u32 generation;
};

static inline __attribute__((always_inline))
int identify(struct peer *key, const u8 *frame, u32 iface, u8 dir) {
    if (frame[12] != 8 || frame[13] != 0 || frame[14] >> 4 != 4 ||
        (frame[14] & 15) < 5) return 0;
    key->iface = iface;
    key->dir = dir;
    __builtin_memcpy(key->mac, frame + (dir == UP ? 6 : 0), 6);
    __builtin_memcpy(key->client, frame + (dir == UP ? 26 : 30), 4);
    __builtin_memcpy(key->server, frame + (dir == UP ? 30 : 26), 4);
    return 1;
}

/* One serialized bucket per peer and direction. Credit is in byte-nanoseconds.
 * Preserve monotonic counters across rate changes. Never refill on clock skew. */
static inline __attribute__((always_inline))
int decide(struct meter *m, const struct policy *p, u64 now, u32 len) {
    if (now >= p->expires_ns) return NEXT;
    m->offered += len;
    if (p->blocked) {
        m->blocked += len;
        return DROP;
    }
    if (p->bytes_per_second) {
        u64 capacity = (u64)p->burst_bytes * 1000000000ULL;
        u64 charge = (u64)len * 1000000000ULL;
        if (!m->last_ns || m->generation != p->generation) {
            m->credit = capacity;
            m->last_ns = now;
            m->generation = p->generation;
        } else if (now > m->last_ns) {
            u64 elapsed = now - m->last_ns;
            /* Profiles require burst <= one second of rate. */
            if (elapsed >= 1000000000ULL) m->credit = capacity;
            else {
                u64 added = elapsed * p->bytes_per_second;
                if (m->credit >= capacity || added >= capacity - m->credit)
                    m->credit = capacity;
                else m->credit += added;
            }
            m->last_ns = now;
        }
        if (m->credit < charge) {
            m->limited += len;
            return DROP;
        }
        m->credit -= charge;
    }
    m->passed += len;
    return NEXT;
}

#ifndef HOST_TEST
#define SEC(s) __attribute__((section(s), used))
/* Legacy iproute2 map ABI. Both hooks must share the same map FDs. */
#define TABLE(name, kind, key, val, n) \
    struct { u32 type, key_size, value_size, entries, flags, id, pinning, inner_id, inner_idx; } \
    name SEC("maps") = {kind, sizeof(key), sizeof(val), n, 0, 0, 0, 0, 0}
TABLE(policies, BPF_MAP_TYPE_HASH, struct peer, struct policy, 64);
TABLE(meters, BPF_MAP_TYPE_HASH, struct peer, struct meter, 64);
TABLE(busy, BPF_MAP_TYPE_HASH, struct peer, u32, 64);
TABLE(faults, BPF_MAP_TYPE_PERCPU_ARRAY, u32, u64, 1);

static void *(*lookup)(void *, void *) = (void *)BPF_FUNC_map_lookup_elem;
static long (*insert)(void *, void *, void *, u64) = (void *)BPF_FUNC_map_update_elem;
static long (*remove_key)(void *, void *) = (void *)BPF_FUNC_map_delete_elem;
static u64 (*clock_ns)(void) = (void *)BPF_FUNC_ktime_get_ns;

static inline __attribute__((always_inline)) void fault(void) {
    u32 zero = 0;
    u64 *count = lookup(&faults, &zero);
    if (count) (*count)++;
}

static inline __attribute__((always_inline))
int classify(struct __sk_buff *skb, u8 dir) {
    const u8 *frame = (void *)(long)skb->data;
    const u8 *end = (void *)(long)skb->data_end;
    struct peer key = {0};
    if (frame + 34 > end || !identify(&key, frame, skb->ifindex, dir)) return NEXT;
    struct policy *p = lookup(&policies, &key);
    if (!p) return NEXT;
    u64 now = clock_ns();
    if (now >= p->expires_ns) return NEXT;
    if (p->bytes_per_second && (!p->burst_bytes || p->burst_bytes > p->bytes_per_second)) {
        fault();
        return NEXT;
    }
    /* Kernel 4.19 lacks standard BPF spin locks. Never spin or stop unrelated
     * traffic. Any contention invalidates this trial's accuracy. */
    u32 one = 1;
    if (insert(&busy, &key, &one, BPF_NOEXIST)) {
        fault();
        return NEXT;
    }
    struct meter *m = lookup(&meters, &key);
    int verdict = NEXT;
    if (m) verdict = decide(m, p, now, skb->len);
    else fault();
    if (remove_key(&busy, &key)) fault();
    return verdict;
}
SEC("classifier/upload") int upload(struct __sk_buff *skb) { return classify(skb, UP); }
SEC("classifier/download") int download(struct __sk_buff *skb) { return classify(skb, DOWN); }
char phm_license[] SEC("license") = "GPL";
#endif
