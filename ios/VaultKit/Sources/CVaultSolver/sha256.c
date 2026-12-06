/* SHA-256 over whole blocks of bytes, for Swift: the midstates of a job, and the tests. */
#include "include/vaultsolver.h"
#include "sha256_core.h"

VK_INLINE void vk_load_block(const uint8_t *data, uint32_t words[16])
{
    int i;
    for (i = 0; i < 16; i++) {
        words[i] = ((uint32_t)data[4 * i] << 24) | ((uint32_t)data[4 * i + 1] << 16) |
                   ((uint32_t)data[4 * i + 2] << 8) | (uint32_t)data[4 * i + 3];
    }
}

int vk_sha256_hardware(void)
{
    return VK_HAVE_ARM_SHA;
}

void vk_sha256_start(uint32_t state[8])
{
    memcpy(state, VK_IV, sizeof VK_IV);
}

void vk_sha256_blocks_portable(uint32_t state[8], const uint8_t *data, size_t blocks)
{
    uint32_t words[16];
    size_t b;
    for (b = 0; b < blocks; b++) {
        vk_load_block(data + 64 * b, words);
        vk_compress_portable(state, words);
    }
}

void vk_sha256_blocks(uint32_t state[8], const uint8_t *data, size_t blocks)
{
#if VK_HAVE_ARM_SHA
    uint32_t words[16];
    size_t b;
    for (b = 0; b < blocks; b++) {
        vk_load_block(data + 64 * b, words);
        vk_compress_arm(state, words);
    }
#else
    vk_sha256_blocks_portable(state, data, blocks);
#endif
}
