#!/usr/bin/env python3
"""VaultKit's derivation of a vault's secrets, version 1, written a second time in Python.

    python3 derivation-reference.py ENTROPY_HEX NETWORK LEVEL

NETWORK is bitcoin, signet or regtest; LEVEL is 64, 72 or 80. It prints the
SHA-256 of all the secrets (the 79 scalars as 32 bytes each, then the ordinary
key), the first scalar, and the ordinary key. `DerivationTests` runs it and
compares with the Swift code, so the description in README.md, this file and
the package agree. It shares nothing with the package and uses only Python's
standard library.

The secrets it prints are those of a vault. Use it on test entropy only.
"""
import hashlib, hmac, sys

Q = 0xFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEBAAEDCE6AF48A03BBFD25E8CD0364141
DOMAIN = b'felt VaultKit v1'
NETWORKS = {'bitcoin': 0, 'signet': 1, 'regtest': 2}
COMMITMENTS = 79            # all three levels
LONGEST = 59                # the longest short signature of any position, in bytes


def derive(entropy, network, level):
    prk = hmac.new(DOMAIN, entropy, hashlib.sha256).digest()             # HKDF-Extract

    def block(label, index, attempt):
        info = DOMAIN + b'\x00' + bytes([NETWORKS[network], level]) + label + b'\x00' \
               + index.to_bytes(4, 'big') + attempt.to_bytes(4, 'big')
        return int.from_bytes(hmac.new(prk, info + b'\x01', hashlib.sha256).digest(), 'big')   # HKDF-Expand, one block

    def uniform(bound, label, index):
        bits = (bound - 1).bit_length()
        attempt = 0
        while True:
            candidate = block(label, index, attempt) & ((1 << bits) - 1)
            if candidate < bound:
                return candidate
            attempt += 1

    # The secret order of the cells.
    cell_of = list(range(COMMITMENTS))
    for i in range(COMMITMENTS - 1, 0, -1):
        j = uniform(i + 1, b'order', i)
        cell_of[i], cell_of[j] = cell_of[j], cell_of[i]

    # The cells: L < s <= (q - 1) / 2 - L - 1 cut into 79, with a margin of L + 1 at both ends of each.
    limit = (1 << (8 * (LONGEST - 28) - 1)) - 1
    margin = limit + 1
    low = limit + 1
    high = (Q - 1) // 2 - limit - 1
    width = (high - low + 1) // COMMITMENTS
    room = width - 2 * margin
    scalars = [low + cell_of[k] * width + margin + uniform(room, b'scalar', k) for k in range(COMMITMENTS)]

    attempt = 0
    while not 0 < block(b'key', 0, attempt) < Q:
        attempt += 1
    return scalars, block(b'key', 0, attempt)


if __name__ == '__main__':
    scalars, key = derive(bytes.fromhex(sys.argv[1]), sys.argv[2], int(sys.argv[3]))
    everything = b''.join(s.to_bytes(32, 'big') for s in scalars) + key.to_bytes(32, 'big')
    print(hashlib.sha256(everything).hexdigest(), f'{scalars[0]:064x}', f'{key:064x}')
