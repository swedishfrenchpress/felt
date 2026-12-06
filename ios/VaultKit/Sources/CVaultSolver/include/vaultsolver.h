/*
 * The inner loop of VaultKit's search, and the SHA-256 it runs on.
 *
 * A vault spend is found by trying transactions that differ only in their
 * locktime. Each try needs up to ten BIP 143 signature digests of the same
 * transaction, one for each place the script reads a digest. This file only
 * hashes and compares; it knows nothing about transactions or keys. Swift
 * prepares the job, and checks every hit again from scratch before using it.
 *
 * All 256-bit numbers here are four 64-bit limbs, least significant first.
 */
#ifndef VAULTSOLVER_H
#define VAULTSOLVER_H

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#define VK_MAX_POSITIONS 16
#define VK_MAX_WINDOWS 256
#define VK_FILTER_BITS 12
#define VK_FILTER_SIZE (1 << VK_FILTER_BITS)

/* ---------------------------------------------------------------- SHA-256 */

/* 1 when this build uses the ARM SHA-256 instructions, 0 when it is portable C only. */
int vk_sha256_hardware(void);

/* The initial state. */
void vk_sha256_start(uint32_t state[8]);

/* Runs the compression function over whole 64-byte blocks, in place on state. */
void vk_sha256_blocks(uint32_t state[8], const uint8_t *data, size_t blocks);

/* The same in portable C, on every build: the fallback, and the reference in tests. */
void vk_sha256_blocks_portable(uint32_t state[8], const uint8_t *data, size_t blocks);

/* --------------------------------------------------------------- the job */

/*
 * One signature digest with everything before the locktime already hashed.
 *
 * The preimage is cut at the start of the 64-byte block that holds the first
 * byte of the locktime. `mid` is the SHA-256 state up to that cut. `tail` is
 * the rest, padded as SHA-256 pads, as big-endian words, with the four
 * locktime bytes left zero. `lock_offset` is the byte offset of the locktime
 * inside the tail, 0 to 63.
 */
typedef struct {
    uint32_t mid[8];
    uint32_t tail[32];
    uint32_t tail_blocks; /* 1 or 2 */
    uint32_t lock_offset;
} vk_digest;

/* The distances from a window's centre that a position accepts, both ends included. */
typedef struct {
    uint64_t lo[4];
    uint64_t hi[4];
} vk_range;

/*
 * What stays the same for one vault: the centres of the windows (each secret
 * scalar s and q - s, in ascending order), the distances each position
 * accepts, and a coarse filter for the first position, indexed by the top
 * VK_FILTER_BITS bits of the distance value d: 0 where no window can hold d.
 */
typedef struct {
    uint32_t positions; /* h, at most VK_MAX_POSITIONS */
    uint32_t windows;   /* at most VK_MAX_WINDOWS */
    uint64_t centre[VK_MAX_WINDOWS][4];
    vk_range range[VK_MAX_POSITIONS];
    uint8_t filter[VK_FILTER_SIZE];
} vk_table;

typedef struct {
    uint32_t locktime;
    uint16_t window[VK_MAX_POSITIONS]; /* for each position, the index of the centre it fell near */
} vk_hit;

enum {
    VK_NONE = 0,    /* the whole range was tried, nothing found */
    VK_FOUND = 1,   /* hit is filled in; tries counts up to and including it */
    VK_STOPPED = 2  /* the stop flag was raised */
};

enum {
    VK_AUTO = 0,     /* the fastest code this build has */
    VK_PORTABLE = 1, /* portable C, one try at a time */
    VK_SINGLE = 2    /* the SHA-256 instructions, one try at a time */
};

/*
 * Tries the locktimes first, first + 1, ... first + count - 1 in that order
 * and stops at the first one where every position has a window. `digests`
 * holds positions + 1 digests of one transaction. `stop`, when not NULL, is
 * read every few thousand tries (see vk_flag_*). `tries` receives the number
 * of locktimes tested.
 *
 * `mode` is VK_AUTO in the app. The others are for tests and measurements;
 * all three give the same answers.
 */
int vk_search(const vk_table *table, const vk_digest *digests,
              uint32_t first, uint32_t count,
              const int32_t *stop, int mode,
              vk_hit *hit, uint64_t *tries);

/*
 * One try in the open, for tests: the positions + 1 digests of a locktime
 * (out[i] is digest i as a number) computed the way the search computes them.
 */
void vk_digests_at(const vk_digest *digests, uint32_t count, uint32_t locktime,
                   int mode, uint64_t out[][4]);

/*
 * For tests: digests 0 and 1 of consecutive locktimes, starting at
 * `locktime`, computed the way the side-by-side search computes them. Fills
 * z0[k] and z1[k] for k below the returned count, which is at most 16, and 0
 * when this build or these digests have no side-by-side path.
 */
uint32_t vk_side_by_side_digests(const vk_digest *digests, uint32_t locktime,
                                 uint64_t z0[16][4], uint64_t z1[16][4]);

/* A flag one thread raises and others read. */
void vk_flag_set(int32_t *flag, int32_t value);
int32_t vk_flag_get(const int32_t *flag);

/* Overwrites memory with zeros in a way the compiler may not remove. */
void vk_wipe(void *memory, size_t length);

#ifdef __cplusplus
}
#endif

#endif
