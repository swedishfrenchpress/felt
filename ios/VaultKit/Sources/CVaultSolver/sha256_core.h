/*
 * SHA-256's compression function, on blocks already read as sixteen
 * big-endian words: portable C, and the ARM SHA-256 instructions for one
 * block and for several independent blocks side by side.
 *
 * Written from FIPS 180-4 and Arm's description of the SHA256H, SHA256H2,
 * SHA256SU0 and SHA256SU1 instructions. Private to this target.
 */
#ifndef VK_SHA256_CORE_H
#define VK_SHA256_CORE_H

#include <stdint.h>
#include <string.h>

#define VK_INLINE static inline __attribute__((always_inline))

static const uint32_t VK_IV[8] = {
    0x6a09e667u, 0xbb67ae85u, 0x3c6ef372u, 0xa54ff53au,
    0x510e527fu, 0x9b05688cu, 0x1f83d9abu, 0x5be0cd19u,
};

static const uint32_t VK_K[64] __attribute__((aligned(16))) = {
    0x428a2f98u, 0x71374491u, 0xb5c0fbcfu, 0xe9b5dba5u, 0x3956c25bu, 0x59f111f1u, 0x923f82a4u, 0xab1c5ed5u,
    0xd807aa98u, 0x12835b01u, 0x243185beu, 0x550c7dc3u, 0x72be5d74u, 0x80deb1feu, 0x9bdc06a7u, 0xc19bf174u,
    0xe49b69c1u, 0xefbe4786u, 0x0fc19dc6u, 0x240ca1ccu, 0x2de92c6fu, 0x4a7484aau, 0x5cb0a9dcu, 0x76f988dau,
    0x983e5152u, 0xa831c66du, 0xb00327c8u, 0xbf597fc7u, 0xc6e00bf3u, 0xd5a79147u, 0x06ca6351u, 0x14292967u,
    0x27b70a85u, 0x2e1b2138u, 0x4d2c6dfcu, 0x53380d13u, 0x650a7354u, 0x766a0abbu, 0x81c2c92eu, 0x92722c85u,
    0xa2bfe8a1u, 0xa81a664bu, 0xc24b8b70u, 0xc76c51a3u, 0xd192e819u, 0xd6990624u, 0xf40e3585u, 0x106aa070u,
    0x19a4c116u, 0x1e376c08u, 0x2748774cu, 0x34b0bcb5u, 0x391c0cb3u, 0x4ed8aa4au, 0x5b9cca4fu, 0x682e6ff3u,
    0x748f82eeu, 0x78a5636fu, 0x84c87814u, 0x8cc70208u, 0x90befffau, 0xa4506cebu, 0xbef9a3f7u, 0xc67178f2u,
};

/* ----------------------------------------------------------- portable C */

#define VK_ROTR(x, n) (((x) >> (n)) | ((x) << (32 - (n))))

VK_INLINE void vk_compress_portable(uint32_t state[8], const uint32_t block[16])
{
    uint32_t w[64];
    uint32_t a = state[0], b = state[1], c = state[2], d = state[3];
    uint32_t e = state[4], f = state[5], g = state[6], h = state[7];
    int i;

    for (i = 0; i < 16; i++) w[i] = block[i];
    for (i = 16; i < 64; i++) {
        uint32_t s0 = VK_ROTR(w[i - 15], 7) ^ VK_ROTR(w[i - 15], 18) ^ (w[i - 15] >> 3);
        uint32_t s1 = VK_ROTR(w[i - 2], 17) ^ VK_ROTR(w[i - 2], 19) ^ (w[i - 2] >> 10);
        w[i] = w[i - 16] + s0 + w[i - 7] + s1;
    }
    for (i = 0; i < 64; i++) {
        uint32_t big1 = VK_ROTR(e, 6) ^ VK_ROTR(e, 11) ^ VK_ROTR(e, 25);
        uint32_t ch = (e & f) ^ (~e & g);
        uint32_t t1 = h + big1 + ch + VK_K[i] + w[i];
        uint32_t big0 = VK_ROTR(a, 2) ^ VK_ROTR(a, 13) ^ VK_ROTR(a, 22);
        uint32_t maj = (a & b) ^ (a & c) ^ (b & c);
        uint32_t t2 = big0 + maj;
        h = g; g = f; f = e; e = d + t1;
        d = c; c = b; b = a; a = t1 + t2;
    }
    state[0] += a; state[1] += b; state[2] += c; state[3] += d;
    state[4] += e; state[5] += f; state[6] += g; state[7] += h;
}

/* ------------------------------------------- the ARM SHA-256 instructions */

#if defined(__aarch64__) && (defined(__ARM_FEATURE_SHA2) || defined(__ARM_FEATURE_CRYPTO))
#define VK_HAVE_ARM_SHA 1
#include <arm_neon.h>

/*
 * A block is four vectors of four words. Step i runs rounds 4i to 4i + 3 on
 * the words W[4i .. 4i + 3], which sit in the vector `now`, and then replaces
 * them with W[4i + 16 .. 4i + 19] for the step four later. The last four
 * steps need no new words.
 *
 * The sixteen steps are written out one by one, with every value in a named
 * variable. Left as a loop over an array the compiler keeps the words in
 * memory, and a block takes half as long again.
 */
#define VK_ROUNDS(i, abcd, efgh, now)                                          \
    do {                                                                       \
        const uint32x4_t wk_ = vaddq_u32(now, vld1q_u32(VK_K + 4 * (i)));      \
        const uint32x4_t before_ = abcd;                                       \
        abcd = vsha256hq_u32(abcd, efgh, wk_);                                 \
        efgh = vsha256h2q_u32(efgh, before_, wk_);                             \
    } while (0)

#define VK_STEP(i, abcd, efgh, now, next, third, fourth)                       \
    do {                                                                       \
        VK_ROUNDS(i, abcd, efgh, now);                                         \
        now = vsha256su1q_u32(vsha256su0q_u32(now, next), third, fourth);      \
    } while (0)

VK_INLINE void vk_compress_arm(uint32_t state[8], const uint32_t block[16])
{
    uint32x4_t abcd = vld1q_u32(state);
    uint32x4_t efgh = vld1q_u32(state + 4);
    const uint32x4_t abcd_in = abcd, efgh_in = efgh;
    uint32x4_t m0 = vld1q_u32(block);
    uint32x4_t m1 = vld1q_u32(block + 4);
    uint32x4_t m2 = vld1q_u32(block + 8);
    uint32x4_t m3 = vld1q_u32(block + 12);

    VK_STEP(0, abcd, efgh, m0, m1, m2, m3);
    VK_STEP(1, abcd, efgh, m1, m2, m3, m0);
    VK_STEP(2, abcd, efgh, m2, m3, m0, m1);
    VK_STEP(3, abcd, efgh, m3, m0, m1, m2);
    VK_STEP(4, abcd, efgh, m0, m1, m2, m3);
    VK_STEP(5, abcd, efgh, m1, m2, m3, m0);
    VK_STEP(6, abcd, efgh, m2, m3, m0, m1);
    VK_STEP(7, abcd, efgh, m3, m0, m1, m2);
    VK_STEP(8, abcd, efgh, m0, m1, m2, m3);
    VK_STEP(9, abcd, efgh, m1, m2, m3, m0);
    VK_STEP(10, abcd, efgh, m2, m3, m0, m1);
    VK_STEP(11, abcd, efgh, m3, m0, m1, m2);
    VK_ROUNDS(12, abcd, efgh, m0);
    VK_ROUNDS(13, abcd, efgh, m1);
    VK_ROUNDS(14, abcd, efgh, m2);
    VK_ROUNDS(15, abcd, efgh, m3);

    vst1q_u32(state, vaddq_u32(abcd, abcd_in));
    vst1q_u32(state + 4, vaddq_u32(efgh, efgh_in));
}

/*
 * The same on VK_LANES independent blocks at once. The rounds of one block
 * wait on each other, and the core has room to run several blocks' rounds in
 * the same cycles: side by side, eight blocks take little longer than one.
 */
#ifndef VK_LANES
#define VK_LANES 4
#endif

typedef struct {
    uint32x4_t abcd[VK_LANES];
    uint32x4_t efgh[VK_LANES];
} vk_lanes_state;

/* One block's four message vectors for each lane. */
typedef struct {
    uint32x4_t m0[VK_LANES], m1[VK_LANES], m2[VK_LANES], m3[VK_LANES];
} vk_lanes_block;

#define VK_EACH_LANE for (l = 0; l < VK_LANES; l++)

/* The new words of a step, without its rounds. */
#define VK_LANES_WORDS(now, next, third, fourth)                               \
    do {                                                                       \
        VK_EACH_LANE b.now[l] = vsha256su1q_u32(vsha256su0q_u32(b.now[l], b.next[l]), b.third[l], b.fourth[l]); \
    } while (0)

/* Step i; its rounds are left out when i is one of the first `done` steps. */
#define VK_LANES_STEP(i, now, next, third, fourth)                             \
    do {                                                                       \
        if ((i) >= done) { VK_EACH_LANE VK_ROUNDS(i, abcd[l], efgh[l], b.now[l]); } \
        VK_LANES_WORDS(now, next, third, fourth);                              \
    } while (0)

#define VK_LANES_ROUNDS(i, now)                                                \
    do {                                                                       \
        VK_EACH_LANE VK_ROUNDS(i, abcd[l], efgh[l], b.now[l]);                 \
    } while (0)

/*
 * Compresses one block in every lane. `state` holds each lane's state on
 * entry and its new state on return.
 *
 * `done` and `after` serve blocks whose first words are the same in every
 * try. The rounds of the first `done` steps (0 to 3) then give the same
 * result every time, so they are run once beforehand: `after_abcd` and
 * `after_efgh` are the state after them, and this function starts from there.
 * The block's words are still all needed, for the later words they make.
 * With `done` 0 the two are not read.
 */
VK_INLINE void vk_compress_arm_lanes(vk_lanes_state *state, const vk_lanes_block *block,
                                     const int done, const uint32x4_t after_abcd, const uint32x4_t after_efgh)
{
    /* Copies in local variables, so that nothing is read back from memory between steps. */
    uint32x4_t abcd[VK_LANES], efgh[VK_LANES];
    vk_lanes_block b = *block;
    int l;

    VK_EACH_LANE {
        abcd[l] = done > 0 ? after_abcd : state->abcd[l];
        efgh[l] = done > 0 ? after_efgh : state->efgh[l];
    }

    VK_LANES_STEP(0, m0, m1, m2, m3);
    VK_LANES_STEP(1, m1, m2, m3, m0);
    VK_LANES_STEP(2, m2, m3, m0, m1);
    VK_LANES_STEP(3, m3, m0, m1, m2);
    VK_LANES_STEP(4, m0, m1, m2, m3);
    VK_LANES_STEP(5, m1, m2, m3, m0);
    VK_LANES_STEP(6, m2, m3, m0, m1);
    VK_LANES_STEP(7, m3, m0, m1, m2);
    VK_LANES_STEP(8, m0, m1, m2, m3);
    VK_LANES_STEP(9, m1, m2, m3, m0);
    VK_LANES_STEP(10, m2, m3, m0, m1);
    VK_LANES_STEP(11, m3, m0, m1, m2);
    VK_LANES_ROUNDS(12, m0);
    VK_LANES_ROUNDS(13, m1);
    VK_LANES_ROUNDS(14, m2);
    VK_LANES_ROUNDS(15, m3);

    VK_EACH_LANE {
        state->abcd[l] = vaddq_u32(abcd[l], state->abcd[l]);
        state->efgh[l] = vaddq_u32(efgh[l], state->efgh[l]);
    }
}
#else
#define VK_HAVE_ARM_SHA 0
#endif

#endif
