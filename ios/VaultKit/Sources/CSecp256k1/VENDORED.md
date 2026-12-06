# secp256k1, as vendored here

This folder holds files of [bitcoin-core/secp256k1](https://github.com/bitcoin-core/secp256k1),
the library Bitcoin Core itself uses for its signatures. Licence: MIT (`COPYING`).

| | |
|---|---|
| release | v0.8.0, 3 August 2026 |
| commit | `6e2c8bc4ecdc6e71dbe7a368f360d8d453ce435d` |
| source | `https://github.com/bitcoin-core/secp256k1/archive/refs/tags/v0.8.0.tar.gz` |
| SHA-256 of that archive | `eb52b0e9239dff7dc26be5f9623567141b8720ec47da29eb3c1e0a660d17c8bb` |

Every file is byte for byte the file of that release. Nothing was edited.

## What was taken

- `include/`: `secp256k1.h`, `secp256k1_preallocated.h`, `secp256k1_recovery.h`.
- `src/`: `secp256k1.c`, `precomputed_ecmult.c`, `precomputed_ecmult_gen.c` and the headers they include.
- `src/modules/recovery/main_impl.h`: public key recovery, which the vault needs to compute a position's two keys.
- `COPYING`.

## What was left out

The other modules (ECDH, ElligatorSwift, extrakeys, MuSig, Schnorr signatures, silent payments), the tests,
the benchmarks, the table generators, the assembly, and the build system. None of it is compiled into VaultKit.

## How it is built

`Package.swift` compiles the three `.c` files with `ENABLE_MODULE_RECOVERY` defined and nothing else, so the
library's own defaults apply: the table sizes Bitcoin Core runs with (`ECMULT_WINDOW_SIZE` 15, about 1 MB in the
binary). Its compiler warnings about 64-to-32-bit conversions are the library's own and harmless.

## How to check it

```sh
curl -fsSL -o secp256k1.tar.gz https://github.com/bitcoin-core/secp256k1/archive/refs/tags/v0.8.0.tar.gz
shasum -a 256 secp256k1.tar.gz          # eb52b0e9...17c8bb
tar -xzf secp256k1.tar.gz
for f in $(cd Sources/CSecp256k1 && find include src -type f) COPYING; do
  cmp "Sources/CSecp256k1/$f" "secp256k1-0.8.0/$f" || echo "DIFFERS: $f"
done
```

To move to a newer release, replace the files with the same ones of that release, update this page, and run the
package's tests.
