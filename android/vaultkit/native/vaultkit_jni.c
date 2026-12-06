/*
 * The search kernel of the iPhone engine (ios/VaultKit/Sources/CVaultSolver)
 * for the Kotlin engine, through JNI. See NativeKernel in SearchKernel.kt.
 *
 * This file only carries numbers across: the table of a vault's windows and
 * the digests of one transaction come in as Java arrays, laid out as the C
 * kernel's structures are, and the place of the first hit goes back. Nothing
 * the kernel says is used in a transaction: the Kotlin engine decides every
 * hit again from scratch.
 */
#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

#include "vaultsolver.h"

#if defined(__aarch64__) && defined(__linux__)
#include <sys/auxv.h>
#ifndef HWCAP_SHA2
#define HWCAP_SHA2 (1 << 6)
#endif
#endif

/*
 * 1 when this build has the ARM SHA-256 instructions and the processor it
 * runs on has them too. A build for 64-bit ARM is compiled with them, but an
 * Android phone is not bound to have them: the kernel asks before it uses one.
 */
static int vk_instructions_usable(void)
{
    if (!vk_sha256_hardware()) return 0;
#if defined(__APPLE__)
    return 1; /* every 64-bit ARM processor of Apple's has them */
#elif defined(__aarch64__) && defined(__linux__)
    return (getauxval(AT_HWCAP) & HWCAP_SHA2) != 0;
#else
    return 0;
#endif
}

JNIEXPORT jint JNICALL
Java_com_swedishfrenchpress_felt_vaultkit_NativeKernel_nativeHardware(JNIEnv *env, jclass type)
{
    (void)env; (void)type;
    return vk_instructions_usable();
}

/* Returns the table as a handle, or 0 when the arrays do not have the table's shape. */
JNIEXPORT jlong JNICALL
Java_com_swedishfrenchpress_felt_vaultkit_NativeKernel_nativeOpen(JNIEnv *env, jclass type, jint positions, jint windows,
                                                                  jlongArray centres, jlongArray range_low,
                                                                  jlongArray range_high, jbyteArray filter)
{
    vk_table *table;
    jint p;
    (void)type;

    if (positions < 1 || positions > VK_MAX_POSITIONS || windows < 1 || windows > VK_MAX_WINDOWS) return 0;
    if ((*env)->GetArrayLength(env, centres) != 4 * windows) return 0;
    if ((*env)->GetArrayLength(env, range_low) != 4 * positions) return 0;
    if ((*env)->GetArrayLength(env, range_high) != 4 * positions) return 0;
    if ((*env)->GetArrayLength(env, filter) != VK_FILTER_SIZE) return 0;

    table = (vk_table *)calloc(1, sizeof *table);
    if (table == NULL) return 0;
    table->positions = (uint32_t)positions;
    table->windows = (uint32_t)windows;
    /* A centre is four limbs, least significant first, on both sides. */
    (*env)->GetLongArrayRegion(env, centres, 0, 4 * windows, (jlong *)table->centre);
    for (p = 0; p < positions; p++) {
        (*env)->GetLongArrayRegion(env, range_low, 4 * p, 4, (jlong *)table->range[p].lo);
        (*env)->GetLongArrayRegion(env, range_high, 4 * p, 4, (jlong *)table->range[p].hi);
    }
    (*env)->GetByteArrayRegion(env, filter, 0, VK_FILTER_SIZE, (jbyte *)table->filter);
    return (jlong)(intptr_t)table;
}

/*
 * The first locktime of first, first + 1, ... first + count - 1 at which
 * every position has a window: how far in it lies, or -1 when there is none.
 * -2 when the arrays do not hold positions + 1 digests.
 */
JNIEXPORT jint JNICALL
Java_com_swedishfrenchpress_felt_vaultkit_NativeKernel_nativeFirstHit(JNIEnv *env, jclass type, jlong handle,
                                                                      jintArray mids, jintArray tails,
                                                                      jintArray tail_blocks, jintArray lock_offsets,
                                                                      jint first, jint count)
{
    const vk_table *table = (const vk_table *)(intptr_t)handle;
    vk_digest digests[VK_MAX_POSITIONS + 1];
    jint blocks[VK_MAX_POSITIONS + 1], offsets[VK_MAX_POSITIONS + 1];
    vk_hit hit;
    uint64_t tries = 0;
    jint n, i;
    int outcome;
    (void)type;

    if (table == NULL || count < 0) return -2;
    n = (jint)table->positions + 1;
    if ((*env)->GetArrayLength(env, mids) != 8 * n || (*env)->GetArrayLength(env, tails) != 32 * n) return -2;
    if ((*env)->GetArrayLength(env, tail_blocks) != n || (*env)->GetArrayLength(env, lock_offsets) != n) return -2;

    (*env)->GetIntArrayRegion(env, tail_blocks, 0, n, blocks);
    (*env)->GetIntArrayRegion(env, lock_offsets, 0, n, offsets);
    for (i = 0; i < n; i++) {
        if ((blocks[i] != 1 && blocks[i] != 2) || offsets[i] < 0 || offsets[i] > 63) return -2;
        (*env)->GetIntArrayRegion(env, mids, 8 * i, 8, (jint *)digests[i].mid);
        (*env)->GetIntArrayRegion(env, tails, 32 * i, 32, (jint *)digests[i].tail);
        digests[i].tail_blocks = (uint32_t)blocks[i];
        digests[i].lock_offset = (uint32_t)offsets[i];
    }

    memset(&hit, 0, sizeof hit);
    outcome = vk_search(table, digests, (uint32_t)first, (uint32_t)count, NULL,
                        vk_instructions_usable() ? VK_AUTO : VK_PORTABLE, &hit, &tries);
    if (outcome != VK_FOUND) return -1;
    return (jint)(tries - 1);
}

/* Overwrites the table, which holds every secret scalar, and gives its memory back. */
JNIEXPORT void JNICALL
Java_com_swedishfrenchpress_felt_vaultkit_NativeKernel_nativeClose(JNIEnv *env, jclass type, jlong handle)
{
    vk_table *table = (vk_table *)(intptr_t)handle;
    (void)env; (void)type;
    if (table == NULL) return;
    vk_wipe(table, sizeof *table);
    free(table);
}
