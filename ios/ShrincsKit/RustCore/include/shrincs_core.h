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

/// Sweep a (confidential or explicit) L-BTC UTXO from this vault's deterministic
/// confidential staging address (`lq1qq...` / `tlq1qq...`) into the SHRINCS
/// Simplicity vault (`v1_p2tr`, confidential when funded confidentially).
///
/// `network`: 0 = Liquid Testnet, 1 = Liquid Mainnet.
/// Returns a newly allocated JSON C string; caller must free with `shrincs_free_string`.
char *shrincs_sweep_staging(
    const uint8_t *seed_48,
    const char *funding_tx_hex,
    uint32_t vout,
    uint64_t fee_sats,
    uint8_t network
);

/// Unblind (or read explicit value of) an output belonging to this vault's
/// deterministic blinding key (`staging` or confidential `v1_p2tr` vault).
///
/// `network`: 0 = Liquid Testnet, 1 = Liquid Mainnet.
/// Returns a newly allocated JSON C string; caller must free with `shrincs_free_string`.
char *shrincs_unblind_output(
    const uint8_t *seed_48,
    const char *tx_hex,
    uint32_t vout,
    uint8_t network
);

/// Free a string returned by `shrincs_*`.
void shrincs_free_string(char *ptr);

#ifdef __cplusplus
}
#endif

#endif
