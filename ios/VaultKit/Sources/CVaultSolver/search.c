/*
 * The search's inner loop. See include/vaultsolver.h for what it is given.
 *
 * For one locktime it hashes digest 0 and digest 1, turns the pair into the
 * distance value d = 2 (z1 - z0) mod q, and asks whether d falls in a window
 * of the first position. Almost every try ends there. The few that pass go on
 * to digest 2 and the second position, and so on: a try is dropped at the
 * first position that has no window.
 */
#include "include/vaultsolver.h"
#include "sha256_core.h"

/* The order of the secp256k1 group, least significant limb first. */
static const uint64_t VK_Q[4] = {
    0xBFD25E8CD0364141ull, 0xBAAEDCE6AF48A03Bull, 0xFFFFFFFFFFFFFFFEull, 0xFFFFFFFFFFFFFFFFull,
};

/* ------------------------------------------------------ 256-bit numbers */

/* a >= b */
VK_INLINE int vk_ge(const uint64_t a[4], const uint64_t b[4])
{
    int i;
    for (i = 3; i >= 0; i--) {
        if (a[i] != b[i]) return a[i] > b[i];
    }
    return 1;
}

/* r = a - b, returns the borrow out. r may be a or b. */
VK_INLINE uint64_t vk_sub(uint64_t r[4], const uint64_t a[4], const uint64_t b[4])
{
    uint64_t borrow = 0;
    int i;
    for (i = 0; i < 4; i++) {
        uint64_t t;
        uint64_t b1 = __builtin_sub_overflow(a[i], b[i], &t);
        uint64_t b2 = __builtin_sub_overflow(t, borrow, &r[i]);
        borrow = b1 | b2;
    }
    return borrow;
}

/* r = a + b, returns the carry out. r may be a or b. */
VK_INLINE uint64_t vk_add(uint64_t r[4], const uint64_t a[4], const uint64_t b[4])
{
    uint64_t carry = 0;
    int i;
    for (i = 0; i < 4; i++) {
        uint64_t t;
        uint64_t c1 = __builtin_add_overflow(a[i], b[i], &t);
        uint64_t c2 = __builtin_add_overflow(t, carry, &r[i]);
        carry = c1 | c2;
    }
    return carry;
}

/*
 * d = 2 (z_next - z_this) mod q for two digests taken as numbers below 2^256.
 * This is (z0 - z1) / kappa of the paper with kappa = 1/2, z1 the digest in
 * front of the position's OP_CODESEPARATOR and z0 the one behind it.
 */
VK_INLINE void vk_distance_value(const uint64_t z_next[4], const uint64_t z_this[4], uint64_t d[4])
{
    uint64_t a[4], b[4];
    uint64_t top;

    /* A digest is below 2^256 < 2q, so one subtraction reduces it. */
    if (vk_ge(z_next, VK_Q)) vk_sub(a, z_next, VK_Q); else memcpy(a, z_next, 32);
    if (vk_ge(z_this, VK_Q)) vk_sub(b, z_this, VK_Q); else memcpy(b, z_this, 32);

    if (vk_sub(d, a, b)) vk_add(d, d, VK_Q);

    top = d[3] >> 63;
    d[3] = (d[3] << 1) | (d[2] >> 63);
    d[2] = (d[2] << 1) | (d[1] >> 63);
    d[1] = (d[1] << 1) | (d[0] >> 63);
    d[0] = d[0] << 1;
    if (top || vk_ge(d, VK_Q)) vk_sub(d, d, VK_Q);
}

/*
 * The index of the window d lies in at the given range of distances, or -1.
 * The centres are sorted, so d can only be in the window of the nearest centre
 * above it or the nearest below it.
 */
static int vk_find_window(const vk_table *table, const vk_range *range, const uint64_t d[4])
{
    uint32_t lo = 0, hi = table->windows;
    uint64_t distance[4];

    while (lo < hi) {
        uint32_t mid = lo + (hi - lo) / 2;
        if (vk_ge(table->centre[mid], d)) hi = mid; else lo = mid + 1;
    }
    /* centre[lo] is the first centre >= d. */
    if (lo < table->windows) {
        vk_sub(distance, table->centre[lo], d);
        if (vk_ge(distance, range->lo) && vk_ge(range->hi, distance)) return (int)lo;
    }
    if (lo > 0) {
        vk_sub(distance, d, table->centre[lo - 1]);
        if (vk_ge(distance, range->lo) && vk_ge(range->hi, distance)) return (int)(lo - 1);
    }
    return -1;
}

/* ------------------------------------------------------- one digest */

VK_INLINE void vk_compress(uint32_t state[8], const uint32_t block[16], int mode)
{
#if VK_HAVE_ARM_SHA
    if (mode != VK_PORTABLE) {
        vk_compress_arm(state, block);
        return;
    }
#endif
    (void)mode;
    vk_compress_portable(state, block);
}

/* A hash of 32 bytes as a number: the first byte is the most significant. */
VK_INLINE void vk_state_to_number(const uint32_t state[8], uint64_t out[4])
{
    out[3] = ((uint64_t)state[0] << 32) | state[1];
    out[2] = ((uint64_t)state[2] << 32) | state[3];
    out[1] = ((uint64_t)state[4] << 32) | state[5];
    out[0] = ((uint64_t)state[6] << 32) | state[7];
}

/* SHA-256(SHA-256(preimage)) for the preimage with this locktime, as a number. */
VK_INLINE void vk_digest_number(const vk_digest *digest, uint32_t locktime, int mode, uint64_t out[4])
{
    uint32_t words[32];
    uint32_t state[8];
    uint32_t second[16];
    uint32_t k;

    memcpy(words, digest->tail, sizeof words);
    /* The locktime is serialized least significant byte first. */
    for (k = 0; k < 4; k++) {
        uint32_t position = digest->lock_offset + k;
        words[position >> 2] |= ((locktime >> (8 * k)) & 0xffu) << (24 - 8 * (position & 3));
    }

    memcpy(state, digest->mid, sizeof state);
    vk_compress(state, words, mode);
    if (digest->tail_blocks == 2) vk_compress(state, words + 16, mode);

    /* The second hash: one block holding the 32-byte first hash and its padding. */
    memcpy(second, state, sizeof state);
    second[8] = 0x80000000u;
    for (k = 9; k < 15; k++) second[k] = 0;
    second[15] = 256;
    memcpy(state, VK_IV, sizeof state);
    vk_compress(state, second, mode);

    vk_state_to_number(state, out);
}

void vk_digests_at(const vk_digest *digests, uint32_t count, uint32_t locktime, int mode, uint64_t out[][4])
{
    uint32_t i;
    for (i = 0; i < count; i++) vk_digest_number(&digests[i], locktime, mode, out[i]);
}

/*
 * The positions after the first, for a locktime whose first position has a
 * window. z0 and z1 are its digests 0 and 1. Returns 1 when every position
 * has a window and fills in hit.
 */
static int vk_finish_try(const vk_table *table, const vk_digest *digests, uint32_t locktime, int mode,
                         const uint64_t z1[4], int first_window, vk_hit *hit)
{
    uint64_t previous[4], next[4], d[4];
    uint32_t p;

    hit->window[0] = (uint16_t)first_window;
    memcpy(previous, z1, sizeof previous);
    for (p = 1; p < table->positions; p++) {
        int window;
        vk_digest_number(&digests[p + 1], locktime, mode, next);
        vk_distance_value(next, previous, d);
        window = vk_find_window(table, &table->range[p], d);
        if (window < 0) return 0;
        hit->window[p] = (uint16_t)window;
        memcpy(previous, next, sizeof previous);
    }
    hit->locktime = locktime;
    return 1;
}

/* The first position's test for one locktime: its window, or -1. */
VK_INLINE int vk_first_position(const vk_table *table, const uint64_t z0[4], const uint64_t z1[4])
{
    uint64_t d[4];
    vk_distance_value(z1, z0, d);
    if (!table->filter[d[3] >> (64 - VK_FILTER_BITS)]) return -1;
    return vk_find_window(table, &table->range[0], d);
}

/* ---------------------------------------------- several tries side by side */

#if VK_HAVE_ARM_SHA

/*
 * A digest laid out for VK_LANES tries at once. Used when the four locktime
 * bytes lie inside the tail's first block (lock_offset <= 60), which holds for
 * every digest of the lock; otherwise the search goes one try at a time.
 */
typedef struct {
    uint32x4_t tail[8];   /* the tail's words, locktime bytes zero */
    uint32x4_t lead_mask; /* all ones in the word of vector `vector` that takes the locktime's leading bytes */
    uint32x4_t rest_here; /* all ones in the word of the same vector that takes the rest, if it is there */
    uint32x4_t rest_next; /* all ones in the first word of the next vector, if the rest is there */
    uint32_t vector;      /* which of the first block's four vectors holds the leading bytes */
    uint32_t shift;       /* 8 times the locktime's byte offset inside its word */
    uint32x4_t mid_abcd, mid_efgh;
    /* The state after the steps on the vectors in front of `vector`, which hold no locktime byte. */
    uint32x4_t after_abcd, after_efgh;
    uint32_t blocks;
} vk_wide_digest;

/* Returns 0 when the digest cannot be laid out this way. */
static int vk_wide_prepare(const vk_digest *digest, vk_wide_digest *wide)
{
    const uint32_t word = digest->lock_offset >> 2;
    uint32_t lead[4] = { 0, 0, 0, 0 }, here[4] = { 0, 0, 0, 0 }, next[4] = { 0, 0, 0, 0 };
    int v;

    if (digest->lock_offset > 60) return 0;
    wide->vector = word >> 2;
    wide->shift = 8 * (digest->lock_offset & 3);
    lead[word & 3] = 0xffffffffu;
    if (wide->shift != 0) {
        if ((word & 3) < 3) here[(word & 3) + 1] = 0xffffffffu; else next[0] = 0xffffffffu;
    }
    wide->lead_mask = vld1q_u32(lead);
    wide->rest_here = vld1q_u32(here);
    wide->rest_next = vld1q_u32(next);
    for (v = 0; v < 8; v++) wide->tail[v] = vld1q_u32(digest->tail + 4 * v);
    wide->mid_abcd = vld1q_u32(digest->mid);
    wide->mid_efgh = vld1q_u32(digest->mid + 4);
    wide->after_abcd = wide->mid_abcd;
    wide->after_efgh = wide->mid_efgh;
    for (v = 0; v < (int)wide->vector; v++) {
        VK_ROUNDS(v, wide->after_abcd, wide->after_efgh, wide->tail[v]);
    }
    wide->blocks = digest->tail_blocks;
    return 1;
}

/*
 * SHA-256(SHA-256(preimage)) for the locktimes locktime, locktime + 1, ...,
 * one in each lane, left as SHA-256 states. `vector` is wide->vector, passed
 * as a constant so that each of its four values gets its own straight code.
 */
VK_INLINE void vk_wide_hash(const vk_wide_digest *wide, const uint32_t vector, uint32_t locktime, vk_lanes_state *state)
{
    vk_lanes_block block;
    const uint32x4_t iv_abcd = vld1q_u32(VK_IV), iv_efgh = vld1q_u32(VK_IV + 4);
    const uint32_t pad_words[8] = { 0x80000000u, 0, 0, 0, 0, 0, 0, 256 };
    const uint32x4_t pad_a = vld1q_u32(pad_words), pad_b = vld1q_u32(pad_words + 4);
    int l;

    for (l = 0; l < VK_LANES; l++) {
        /* Byte-swapped, the locktime's first serialized byte leads the word. */
        const uint32_t swapped = __builtin_bswap32(locktime + (uint32_t)l);
        const uint32x4_t lead = vdupq_n_u32(swapped >> wide->shift);
        const uint32x4_t rest = vdupq_n_u32(wide->shift ? swapped << (32 - wide->shift) : 0);
        const uint32x4_t here = vorrq_u32(vandq_u32(lead, wide->lead_mask), vandq_u32(rest, wide->rest_here));
        const uint32x4_t next = vandq_u32(rest, wide->rest_next);
        block.m0[l] = vector == 0 ? vorrq_u32(wide->tail[0], here) : wide->tail[0];
        block.m1[l] = vector == 1 ? vorrq_u32(wide->tail[1], here) : vector == 0 ? vorrq_u32(wide->tail[1], next) : wide->tail[1];
        block.m2[l] = vector == 2 ? vorrq_u32(wide->tail[2], here) : vector == 1 ? vorrq_u32(wide->tail[2], next) : wide->tail[2];
        block.m3[l] = vector == 3 ? vorrq_u32(wide->tail[3], here) : vector == 2 ? vorrq_u32(wide->tail[3], next) : wide->tail[3];
        state->abcd[l] = wide->mid_abcd;
        state->efgh[l] = wide->mid_efgh;
    }
    /* The vectors in front of the locktime's are the same in every try: their rounds were run once. */
    vk_compress_arm_lanes(state, &block, (int)vector, wide->after_abcd, wide->after_efgh);

    if (wide->blocks == 2) {
        /* The second block holds no locktime byte: it is the same in every lane. */
        for (l = 0; l < VK_LANES; l++) {
            block.m0[l] = wide->tail[4];
            block.m1[l] = wide->tail[5];
            block.m2[l] = wide->tail[6];
            block.m3[l] = wide->tail[7];
        }
        vk_compress_arm_lanes(state, &block, 0, iv_abcd, iv_efgh);
    }

    /* The second hash: one block holding the first hash and its padding. */
    for (l = 0; l < VK_LANES; l++) {
        block.m0[l] = state->abcd[l];
        block.m1[l] = state->efgh[l];
        block.m2[l] = pad_a;
        block.m3[l] = pad_b;
        state->abcd[l] = iv_abcd;
        state->efgh[l] = iv_efgh;
    }
    vk_compress_arm_lanes(state, &block, 0, iv_abcd, iv_efgh);
}

static void vk_wide_hash_any(const vk_wide_digest *wide, uint32_t locktime, vk_lanes_state *state)
{
    switch (wide->vector) {
    case 0: vk_wide_hash(wide, 0, locktime, state); break;
    case 1: vk_wide_hash(wide, 1, locktime, state); break;
    case 2: vk_wide_hash(wide, 2, locktime, state); break;
    default: vk_wide_hash(wide, 3, locktime, state); break;
    }
}

/* The most significant 64 bits of a lane's hash taken as a number. */
VK_INLINE uint64_t vk_lane_top(const vk_lanes_state *state, int lane)
{
    return ((uint64_t)vgetq_lane_u32(state->abcd[lane], 0) << 32) | vgetq_lane_u32(state->abcd[lane], 1);
}

VK_INLINE void vk_lane_number(const vk_lanes_state *state, int lane, uint64_t out[4])
{
    uint32_t words[8];
    vst1q_u32(words, state->abcd[lane]);
    vst1q_u32(words + 4, state->efgh[lane]);
    vk_state_to_number(words, out);
}

#endif

/* ----------------------------------------------------------- the search */

#define VK_STOP_EVERY 4096u

int vk_search(const vk_table *table, const vk_digest *digests,
              uint32_t first, uint32_t count,
              const int32_t *stop, int mode,
              vk_hit *hit, uint64_t *tries)
{
    uint32_t n = 0;

#if VK_HAVE_ARM_SHA
    vk_wide_digest wide0, wide1;
    if (mode == VK_AUTO && vk_wide_prepare(&digests[0], &wide0) && vk_wide_prepare(&digests[1], &wide1)) {
        /*
         * A quick look before the exact test. With a = top(z1) - top(z0) on
         * the most significant 64 bits alone, the most significant 64 bits of
         * d = 2 (z1 - z0) mod q are 2a + e with e from -3 to 2: one borrow
         * from the lower limbs, doubled; the bit shifted up from below; and
         * one carry or borrow from the multiples of 2^256 - q that the
         * reductions add. So the slice of d by its top bits is the slice of
         * 2a or a neighbour, and a try can be dropped when neither the slice
         * of 2a nor its two neighbours has a window.
         */
        uint8_t near[VK_FILTER_SIZE];
        uint32_t i;
        for (i = 0; i < VK_FILTER_SIZE; i++) {
            near[i] = table->filter[i] | table->filter[(i + 1) % VK_FILTER_SIZE] |
                      table->filter[(i + VK_FILTER_SIZE - 1) % VK_FILTER_SIZE];
        }

        while (count - n >= VK_LANES) {
            vk_lanes_state s0, s1;
            int l;

            if ((n % VK_STOP_EVERY) < VK_LANES && stop && vk_flag_get(stop)) {
                *tries = n;
                return VK_STOPPED;
            }
            vk_wide_hash_any(&wide0, first + n, &s0);
            vk_wide_hash_any(&wide1, first + n, &s1);
            for (l = 0; l < VK_LANES; l++) {
                const uint64_t twice = (vk_lane_top(&s1, l) - vk_lane_top(&s0, l)) << 1;
                if (near[twice >> (64 - VK_FILTER_BITS)]) {
                    uint64_t z0[4], z1[4];
                    int window;
                    vk_lane_number(&s0, l, z0);
                    vk_lane_number(&s1, l, z1);
                    window = vk_first_position(table, z0, z1);
                    if (window >= 0 &&
                        vk_finish_try(table, digests, first + n + (uint32_t)l, VK_SINGLE, z1, window, hit)) {
                        *tries = (uint64_t)n + (uint64_t)l + 1;
                        return VK_FOUND;
                    }
                }
            }
            n += VK_LANES;
        }
    }
    if (mode == VK_AUTO) mode = VK_SINGLE;
#endif

    for (; n < count; n++) {
        uint64_t z0[4], z1[4];
        int window;

        if ((n % VK_STOP_EVERY) == 0 && stop && vk_flag_get(stop)) {
            *tries = n;
            return VK_STOPPED;
        }
        vk_digest_number(&digests[0], first + n, mode, z0);
        vk_digest_number(&digests[1], first + n, mode, z1);
        window = vk_first_position(table, z0, z1);
        if (window >= 0 && vk_finish_try(table, digests, first + n, mode, z1, window, hit)) {
            *tries = (uint64_t)n + 1;
            return VK_FOUND;
        }
    }
    *tries = count;
    return VK_NONE;
}

/* ------------------------------------------------------------- the rest */

uint32_t vk_side_by_side_digests(const vk_digest *digests, uint32_t locktime,
                                 uint64_t z0[16][4], uint64_t z1[16][4])
{
#if VK_HAVE_ARM_SHA
    vk_wide_digest wide0, wide1;
    vk_lanes_state s0, s1;
    int l;

    if (!vk_wide_prepare(&digests[0], &wide0) || !vk_wide_prepare(&digests[1], &wide1)) return 0;
    vk_wide_hash_any(&wide0, locktime, &s0);
    vk_wide_hash_any(&wide1, locktime, &s1);
    for (l = 0; l < VK_LANES; l++) {
        vk_lane_number(&s0, l, z0[l]);
        vk_lane_number(&s1, l, z1[l]);
    }
    return VK_LANES;
#else
    (void)digests; (void)locktime; (void)z0; (void)z1;
    return 0;
#endif
}

void vk_flag_set(int32_t *flag, int32_t value)
{
    __atomic_store_n(flag, value, __ATOMIC_RELAXED);
}

int32_t vk_flag_get(const int32_t *flag)
{
    return __atomic_load_n(flag, __ATOMIC_RELAXED);
}

void vk_wipe(void *memory, size_t length)
{
    volatile unsigned char *p = (volatile unsigned char *)memory;
    while (length--) *p++ = 0;
}
