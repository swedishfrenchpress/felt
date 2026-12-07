#ifndef SHRINCS_CORE_H
#define SHRINCS_CORE_H

#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/// Derive the SHRINCS public key, Simplicity CMR, and Liquid P2TR (0xbe) address
/// for a 48-byte deterministic seed.
///
/// `network`: 0 = Liquid Testnet, 1 = Liquid Mainnet.
/// Returns a newly allocated JSON C string; caller must free with `shrincs_free_string`.
char *shrincs_vault_info(const uint8_t *seed_48, uint8_t network);

/// Build, sign (stateful leaf `q` in 1..=190), prune, and locally BitMachine-verify
/// a real Liquid Elements transaction spending `funding_tx_hex:vout` to `dest_addr`.
///
/// `network`: 0 = Liquid Testnet, 1 = Liquid Mainnet.
/// Returns a newly allocated JSON C string; caller must free with `shrincs_free_string`.
char *shrincs_vault_spend(
    const uint8_t *seed_48,
    uint32_t q,
    const char *funding_tx_hex,
    uint32_t vout,
    const char *dest_addr,
    uint64_t fee_sats,
    uint8_t network
);

/// Free a string returned by `shrincs_vault_info` or `shrincs_vault_spend`.
void shrincs_free_string(char *ptr);

#ifdef __cplusplus
}
#endif

#endif
