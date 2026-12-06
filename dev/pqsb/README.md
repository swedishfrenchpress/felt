# Trying a quantum-safe vault (PQSB) with felt

PQSB is Espresso Systems' "Practical Quantum Safe Bitcoin":
<https://github.com/EspressoSystems/PQSB>. This folder is a test guide for it
with felt as the wallet the coins come back to. Nothing from PQSB is built into
felt. The vault is made and spent by their tools, on your Mac, and felt simply
receives the result.

## What it is, in plain words

**The problem.** Your bitcoin is guarded by a signature that rests on
elliptic-curve maths. A large enough quantum computer could work a private key
out of its public key and forge that signature. The public key shows on the
chain the moment you spend.

**The vault.** A PQSB vault guards coins with hashes instead. Hashes are not
known to fall to quantum computers. The vault's script holds the hashes of 79
secrets. The secrets themselves stay in a file on your Mac.

**Spending.** Every transaction has a fingerprint. For any transaction that
tries to spend the vault, the script turns that fingerprint into nine slots. A
secret fits a slot only by a fluke of arithmetic, and almost no transaction has
all nine slots filled by secrets you hold.

**The search.** So your computer goes looking for one that does. It changes a
counter in the transaction that has nothing to do with who gets paid, which
reshuffles the slots, and tries again: about 3.7 billion tries on average at
the level used here, around 30 seconds on this Mac's graphics chip (one full
run here took 92). The nine secrets that fit, shown with the transaction, are
the signature.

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
- The odds are against ordinary computers. Their figures do not cover a
  quantum search, and there is no machine-checked proof yet.
- The coins are protected while they sit in the vault. Once they land in felt
  they are ordinary bitcoin again.
- It is new and unaudited. Their own README says not to trust it with coins
  you cannot afford to lose.

## What is already set up on this Mac

| Thing | Where |
|---|---|
| Their tools, built, pinned to the version tested here (`944bc93`) | `~/Documents/GitHub/PQSB` |
| A mainnet vault at level 80, not yet funded | `~/pqsb/vault-01` |
| That vault's address | `bc1qk22h05n5y69jze40e8m8sventx4kqec7y9gtq568aezfzqqmvkzqjdvp9f` |
| A one-command rehearsal with play money | `dev/pqsb/try-on-regtest.sh` |
| A reader that says what a built spend does, before you send it | `dev/pqsb/read-spend.py` |

The vault's secrets are in `~/pqsb/vault-01/LOCK.json`, in plain text, which is
how their demo keeps them. Whoever has that file can spend the vault, and if it
is lost the coins are lost. Copy the folder somewhere safe before you fund it.

## Test 1: the real thing, on mainnet

You need a little real bitcoin in any wallet you already use. Fees were at
1 sat/vB when this was written, so the vault's spend costs 1,100 to 2,200 sat.

1. **Open felt on mainnet.** Run it from Xcode on your iPhone or a simulator.
   In Settings, the Network row must say Bitcoin. Create a wallet and write
   down its 12 words: real coins will land in it. If a wallet is already
   there, look at Settings, Backup & Security, Seed phrase first. Words that
   begin "abandon abandon abandon" are the public test wallet felt's automated
   tests use, and anyone can spend from it: delete it and create your own.
2. **Copy felt's address.** On the Receive tab, tap the address. That is where
   the vault will pay.
3. **Fund the vault.** From your own wallet, send one payment of 10,000 to
   20,000 sat to the vault's address above. One payment only, never a second.
4. **Wait for one confirmation.** Watch
   `https://mempool.space/address/` followed by the vault's address.
5. **Build and send the vault's spend.** Pick one:
   - **With Claude.** Paste felt's address and the funding transaction's ID
     and say go. Claude builds the spend, shows it to you, and broadcasts only
     when you confirm.
   - **With their page.** It walks you through the same steps and has a
     "How it works" tab:

     ```sh
     cd ~/Documents/GitHub/PQSB/pqai-btc-everything/implementation-app
     python3 tools/pqsb_app.py
     ```

     Open `vault-01`, give it your payment's transaction ID so it can fetch
     the payment, then felt's address and a fee of 2 sat/vB. Build the spend
     and paste the result into
     <https://mempool.space/tx/push>. These steps are from their documentation;
     the page was started here but not clicked through.
   - **By hand.** The same commands that were run on regtest:

     ```sh
     cd ~/Documents/GitHub/PQSB/pqai-btc-everything/implementation-app
     curl -s https://mempool.space/api/tx/TXID/hex > ~/pqsb/vault-01/FUND.hex
     python3 -m qsb2 p2wsh spend ~/pqsb/vault-01/LOCK.json \
       --outpoint TXID:VOUT --amount SATS_YOU_SENT \
       --to FELT_ADDRESS --fee 2122 --funding ~/pqsb/vault-01/FUND.hex
     ```

     `TXID`, `VOUT` and the amount come from
     `curl -s https://mempool.space/api/address/VAULT_ADDRESS/utxo`. `--fee`
     is the whole fee in sat (2,122 is 2 sat/vB). The spend lands in
     `~/pqsb/vault-01/LOCK.spend.hex`. Once it is written the vault will not
     build a different one, so check the address before you run it.

     Read the spend back before sending it:

     ```sh
     python3 ~/Documents/GitHub/felt/dev/pqsb/read-spend.py \
       ~/pqsb/vault-01/FUND.hex ~/pqsb/vault-01/LOCK.spend.hex --expect FELT_ADDRESS
     ```

     It says what the transaction takes, pays and costs, runs Bitcoin Core's
     consensus code on it, and shows that the same unlocking data is refused
     when the payment is changed by one satoshi. It shares no code with the
     tools that built the spend and never opens `LOCK.json`. Send only if
     every line says `ok`:

     ```sh
     tr -d '\n\r ' < ~/pqsb/vault-01/LOCK.spend.hex \
       | curl -sS -X POST --data-binary @- https://mempool.space/api/tx; echo
     ```

     It prints the spend's ID.
6. **Watch felt.** With the Receive tab open, the QR gives way to "Receiving
   Bitcoin" and "Pending" within about ten seconds of the broadcast. After the
   next block it reads "Bitcoin received" and the balance goes up by what you
   sent less the fee.

**What worked looks like.** On mempool.space the spend has one input with
about 50 witness items and is about 1,060 vB. The vault's address is back to zero. felt
shows the payment like any other.

## Test 2: a rehearsal with play money

Two minutes, nothing at stake. Worth doing once before Test 1.

1. Start Docker Desktop, then the local test network:

   ```sh
   cd ~/Documents/GitHub/felt
   dev/regtest/regtest.sh up
   ```

2. Open felt on that network in the `felt-dev` simulator:

   ```sh
   SIMCTL_CHILD_UITEST_NETWORK=regtest \
   SIMCTL_CHILD_UITEST_SERVER_URL=http://localhost:3000 \
   xcrun simctl launch felt-dev com.swedishfrenchpress.felt
   ```

   Settings, Network, Regtest in a debug build should do the same; that switch
   has not been tried by hand yet.
3. On the Receive tab, tap the address to copy it (it starts `bcrt1`).
4. Run the rehearsal with that address:

   ```sh
   dev/pqsb/try-on-regtest.sh bcrt1...
   ```

   It makes a throwaway vault, pays it 50,000 sat, builds the spend to your
   address (about a second at its level of 72) and broadcasts it. felt shows
   "Receiving Bitcoin, Pending". Press Return in the terminal to mine a block,
   and felt shows 47,800 sat received.

## Rules for real money

- Only what you can afford to lose. Nothing here is audited.
- One payment in and one spend out per vault. For another go, make a new vault
  (their page has a "New vault" button).
- Back up `~/pqsb/vault-01` before funding it, and keep `LOCK.json` private.
- Never build a second, different spend for a vault that has been funded.
- Looking a transaction up on mempool.space tells that site you are interested
  in it. The chain itself is public either way.

## Putting it inside felt

Not done. It cannot go through BDK, which has no way to describe this script,
so it would sit beside the wallet: felt would build the vault and its spend
itself and run the search on the phone's graphics chip. Their repository has
no license yet, so none of their code can be copied into felt until they
publish one or agree to it.
