#!/usr/bin/env python3
"""Makes espresso-vectors.json: throwaway regtest locks from Espresso's PQSB tools, and their spends.

    python3 make-espresso-vectors.py > espresso-vectors.json

Their tools are used as they are, from the outside: `p2wsh new` makes a lock
file and `p2wsh spend` spends it against a funding transaction made up here.
The lock files hold secrets of regtest locks that never held anything.
Needs the PQSB repository, built, at $PQSB_HOME (default ~/Documents/GitHub/PQSB).
"""
import hashlib, json, os, re, subprocess, sys, tempfile

APP = os.path.join(os.environ.get('PQSB_HOME') or os.path.expanduser('~/Documents/GitHub/PQSB'),
                   'pqai-btc-everything', 'implementation-app')
TO = 'bcrt1qw508d6qejxtdg4y5r3zarvary0c5xw7kygt080'      # BIP 173's example key hash, on regtest
AMOUNT, FEE = 50000, 2200


def tool(*args):
    return subprocess.run([sys.executable, '-m', 'qsb2', *args], cwd=APP, check=True, capture_output=True, text=True).stdout


def funding(script_hex, amount):
    """A made-up transaction with one output paying the lock."""
    spk = b'\x00\x20' + hashlib.sha256(bytes.fromhex(script_hex)).digest()
    tx = ((2).to_bytes(4, 'little') + b'\x01' + bytes(range(32)) + bytes(4) + b'\x00' + b'\xff' * 4
          + b'\x01' + amount.to_bytes(8, 'little') + bytes([len(spk)]) + spk + bytes(4))
    return tx.hex(), hashlib.sha256(hashlib.sha256(tx).digest()).digest()[::-1].hex()


vectors = []
with tempfile.TemporaryDirectory() as folder:
    for level in (64, 72, 80):
        path = os.path.join(folder, f'lock{level}.json')
        printed = tool('p2wsh', 'new', path, '--network', 'regtest', '--level', str(level))
        lock = json.load(open(path))
        fund_hex, txid = funding(lock['script'], AMOUNT)
        fund_path = os.path.join(folder, f'fund{level}.hex')
        open(fund_path, 'w').write(fund_hex)
        tool('p2wsh', 'spend', path, '--outpoint', f'{txid}:0', '--amount', str(AMOUNT), '--to', TO,
             '--fee', str(FEE), '--funding', fund_path)
        spend_hex = ''.join(open(os.path.join(folder, f'lock{level}.spend.hex')).read().split())
        vectors.append({
            'level': level,
            'address': re.search(r'bcrt1[a-z0-9]+', printed).group(0),
            'lock': lock,
            'funding': fund_hex,
            'funding_txid': txid,
            'amount': AMOUNT,
            'to': TO,
            'fee': FEE,
            'spend': spend_hex,
        })
json.dump(vectors, sys.stdout, indent=1)
print()
