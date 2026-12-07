# Espresso's own PQSB tools, beside felt

PQSB is Espresso Systems' "Practical Quantum Safe Bitcoin":
<https://github.com/EspressoSystems/PQSB>.

felt now has its own vault built in: see
[`docs/product/VAULT.md`](../../docs/product/VAULT.md). This folder is for
checking from outside the app. It holds a rehearsal that uses Espresso's tools
to pay a felt address on the private test network, and `read-spend.py`, which
checks a vault's spend without sharing any code with whatever built it.

## What it is, in plain words

**The problem.** Your bitcoin is guarded by a signature that rests on
elliptic-curve maths. A large enough quantum computer could work a private key
out of its public key and forge that signature. The public key shows on the
chain the moment you spend.

**The vault.** A PQSB vault adds a guard of hashes. Hashes are not known to
fall to quantum computers. The vault's script holds the hashes of 79 secrets.
With Espresso's tools the secrets stay in a file on your computer.

**Spending.** Every transaction has a fingerprint. For any transaction that
tries to spend the vault, the script turns that fingerprint into nine slots. A
secret fits a slot only by a fluke of arithmetic, and almost no transaction has
all nine slots filled by secrets you hold.

**The search.** So your computer goes looking for one that does. It changes a
counter in the transaction that has nothing to do with who gets paid, which
reshuffles the slots, and tries again: about 3.7 billion tries on average at
level 80, Espresso's default. The nine secrets that fit are shown with the
transaction.

**Why a thief cannot follow.** Once you spend, everyone can see your nine
secrets. To steal, a thief needs a different transaction whose nine slots are
filled by those same nine. You drew from 79 secrets; they have nine. At
"level 80" each try of theirs has at most a 1 in 2^80 chance, and they only
have until your spend is in a block, about ten minutes.

**The limits.**

- One vault, one spend. Opening boxes twice for two different transactions
  gives a thief more to work with. Every payment gets a fresh vault.
- A spend is about 1,060 vB, roughly seven times a normal payment, so it costs
  about seven times the fee.
- It works on Bitcoin today with no change to the rules. The vault's address
  looks like any `bc1q` address, only longer, and any wallet can pay it.
- The level figures are for ordinary computers, not for a quantum search.
  Espresso's Lean files check much of the paper's mathematics, not the scripts
  themselves.
- The coins are protected while they sit in the vault. Once they land in felt
  they are ordinary bitcoin again.
- It is new and unaudited. Their own README says not to trust it with coins
  you cannot afford to lose.

## What you need

- Espresso's tools, built, in a folder named by `PQSB_HOME`. Their README says
  how.
- felt's private test network: `dev/regtest/regtest.sh up`, with Docker
  running.

## A rehearsal with play money

Two minutes, nothing at stake.

1. Start the test network, and open felt on it (Settings, Network, Regtest).
2. On the Receive tab, tap the address to copy it. It starts `bcrt1`.
3. Run the rehearsal with that address:

   ```sh
   dev/pqsb/try-on-regtest.sh bcrt1...
   ```

   It makes a throwaway vault, pays it 50,000 sat, builds the spend to your
   address (about a second at its level of 72) and broadcasts it. felt shows the
   payment arriving. Press Return in the terminal to mine a block.

## Reading a spend before it is sent

```sh
python3 dev/pqsb/read-spend.py FUND.hex SPEND.hex --expect ADDRESS
```

It says what the transaction takes, pays and costs, runs Bitcoin Core's
consensus code on it, and shows that the same unlocking data is refused when the
payment is changed by one satoshi. It never opens the lock file.

## Rules for real money

- Only what you can afford to lose. Nothing here is audited.
- One payment in and one spend out per vault. For another go, make a new vault.
- Back up the lock file before funding a vault made with their tools, and keep
  it private: whoever has it can spend the vault.
- Never build a second, different spend for a vault that has been funded.
- Looking a transaction up on a public explorer tells that site you are
  interested in it. The chain itself is public either way.
