#!/usr/bin/env python3
"""The 32 bytes of a wallet's vault, version 1, written with Python's hmac and hashlib only.

    python3 entropy-reference.py "TWELVE WORDS" NETWORK INDEX

NETWORK is bitcoin, signet or regtest; INDEX counts the wallet's vaults from 0.

    entropy = HKDF-SHA256(key  = the words, lowercased and single-spaced, as UTF-8,
                          salt = "felt quantum vault v1",
                          info = "<network>/<index>",    32 bytes)

A third implementation, next to the iPhone app's (CryptoKit) and the Android
library's: `VaultEntropyTest` pins vectors made with it and runs it again.
What it prints is the secret of a vault. Use it on test words only.
"""
import hashlib, hmac, sys


def entropy(phrase, network, index):
    words = ' '.join(phrase.lower().split())
    prk = hmac.new(b'felt quantum vault v1', words.encode(), hashlib.sha256).digest()     # HKDF-Extract
    info = f'{network}/{index}'.encode()
    return hmac.new(prk, info + b'\x01', hashlib.sha256).digest()                        # HKDF-Expand, one block


if __name__ == '__main__':
    print(entropy(sys.argv[1], sys.argv[2], int(sys.argv[3])).hex())
