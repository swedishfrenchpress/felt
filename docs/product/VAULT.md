# The quantum vault in felt

This is the source of truth for what the vault does in the app, for anyone
writing about it (the website, a guide, release notes). It describes the iPhone
and Android apps as of 7 December 2026.

## In one paragraph

felt has a quantum vault built in. You move bitcoin from your felt balance into
the vault, and later move it back. While it is in the vault it is locked mostly by
hashes. Its one ordinary signature stays hidden until the bitcoin is moved back,
and a quantum computer that forged it would still need nine of the vault's
secrets to fit another transaction. Everything happens
on the phone: felt makes the vault, and felt finds and sends the spend that
opens it. No computer, no terminal, and none of Espresso's tools are needed.

The vault's design is PQSB, Practical Quantum Safe Bitcoin, by Espresso
Systems (<https://github.com/EspressoSystems/PQSB>): a standard P2WSH script
that today's nodes relay and mine, so it needs no change to Bitcoin. felt does
not contain Espresso's code. Its engine (`ios/VaultKit`, and the same engine in Kotlin in
`android/vaultkit`) was written for felt
from their published design, and its output is checked against their tools and
against Bitcoin Core's consensus library.

## What a person does

1. **Open the vault.** On the Wallet tab, tap **Quantum vault**. The row is
   always there.
2. **Choose a strength and move bitcoin in.** On the empty vault screen, choose
   **Level 72** (default, opens in seconds) or **Level 80** (Espresso's default,
   opens in minutes — 256× the work, shown as 1 square vs. 256). Both pay the
   exact same network fee, and the level is fixed once the vault is funded. Tap
   **Move bitcoin in**, type an amount (10,000 sat or more) and send. This is
   felt's ordinary Send screen with "Quantum vault" as the recipient.
3. **Wait for one block,** about ten minutes. The vault screen goes from
   "Moving in" to "Protected".
4. **Move it back.** Tap **Move back to wallet**. The phone searches for the
   one transaction that opens the vault, then sends it. The search stays on
   the vault screen: the vault's card grows to show the tries so far, the
   phone's own speed and the average for the level (14.5 million tries at
   Level 72, 3.7 billion at Level 80). **Details for nerds**, above the
   button, adds the work itself: at Level 72, one lane for each of the phone's
   cores (each square is 262,144 tries); at Level 80, a 256-square ledger
   (each square is one Level 72 search, 14.5 million tries) with live core
   strips below. The nine secrets light green once the spend is found. Keep
   felt open while it searches; at Level 80 you can
   tap **Pause** (or leave the app) and resume from your saved checkpoint later.
   The screen says "Sending to the network" until the network has taken it; if
   the network cannot be reached, the vault stays as it was and the same
   transaction is sent the next time.
5. **Wait for one more block.** The bitcoin is back in the wallet, less the
   network fee.

The vault screen shows the amount, one line about it, and a card where the
vault's payment sits beside the newest blocks on the chain. Each stage says
itself there: the payment in filling as its block nears, the vault's own block
with a lock on it while the bitcoin is protected (once four newer blocks have
come, a grid of the vault's 79 secrets with a padlock drawn in it, which
blinks once each time a block arrives), the search through the
vault's 79 secrets, the spend waiting for its block, and the spend's block in
green once the bitcoin is back. Under the card are the payment's details while
a block is waited for, and what is happening in plain words.

## Espresso's check

Once the bitcoin is moving back out, the vault screen has a section, "Checked
by Espresso", that opens. Espresso Systems, who designed the vault, list every
vault spend they find on Bitcoin and check each one again with their own
tools; felt reads their public list and shows what it says about this vault:
each check in plain words, the strength they measured, the block and the
miner, and Statistics for nerds with everything their list holds. Their
sunburst glows behind it in their colours once they have checked it. The same
section is on the receipts of the payment out and, once checked, the payment in.

It cannot come sooner. A vault's lock is written out on the chain only when it
is spent, so while the bitcoin is protected no one can inspect it, Espresso
included; the screen says so. Their list is rebuilt about once a block, so a
spend can take a few minutes after its block to appear. Bitcoin's main network
only. felt downloads the whole list, so nothing tells Espresso which vault is
yours, unless you open their explorer from the link.

The section shows Espresso's logo. Ask them before shipping it, as with
presenting the vault as theirs (below).

## Things a person should know

- **It moves in and back out all at once.** A vault is used once. felt makes a
  new one for the next time, by itself.
- **Moving back costs more.** The vault's spend is about 1,060 vB, seven times
  an ordinary payment: about 2,120 sat at 2 sat/vB. felt never pays less than
  2 sat/vB for it, because the fee cannot be raised afterwards. The fee is
  decided at the tap from the going fees the vault screen's estimate came
  from, while those are no more than ten minutes old; older, the server is
  asked again. Until the search starts, the button shows it is working.
- **The least it takes is 10,000 sat,** so that what comes back is worth the
  fee. When fees are high the least rises with them: three times the estimated
  fee of moving back.
- **A used vault is never paid again.** Moving in is offered only once the
  wallet's own payments show the vault empty, and Send refuses the address of
  a vault already used ("This vault was used already").
- **Moving back takes a moment.** The search is the phone trying transactions
  until one fits nine of the vault's 79 secrets.
- **Moves are not payments.** In Recent activity and History the two
  payments read "Moved into vault" and "Moved out of vault", with the vault's
  mark and no plus sign, and a move back is never announced as bitcoin
  received. Each receipt shows the vault's padlock and opens the other half;
  the move out adds up what went in, the fee, and what came back. Earlier
  moves are found from the words too.
- **Your 12 words cover the vault.** Its secrets are worked out from the words,
  and what it holds is read from the wallet's own payments. Nothing else is
  backed up.
- **Coins are protected only while they are in the vault.** In the wallet they
  are ordinary bitcoin.
- **Experimental.** New, unaudited, for research. Only use an amount you could
  lose.

## Numbers

| | |
|---|---|
| Vault | PQSB SegWit lock with pins: 79 commitments, 9 positions, 4 pins, script of 1,985 bytes |
| Spend | about 1,060 vB, 51 witness items, one input, one output |
| Strength in felt | **Level 72** (default) or **Level 80** (Espresso's default), chosen before moving bitcoin in. Someone who has seen the spend succeeds with a chance of at most 2^-72 or 2^-80 for each transaction they try, and only until the spend is in a block (unless miners delay it or the chain is reorganised). A classical figure |
| Espresso's default | level 80. Level 72 opens in seconds on a phone; Level 80 opens in minutes and supports pause/resume checkpoints. Both are experimental and unaudited, and both pay the exact same network fee |
| Level 72 in their documents | not in the paper's parameter tables; it is in appendix E of the paper, in their `pins.md`, and in their Lean files, which check its target of 72.093 bits. `pins.md` lists it under "What is open": counted and tested, not spent on regtest at its real lengths |
| Search at level 72 | about 14.5 million tries on average; under a second on a Mac's processor. Not yet timed on an iPhone |
| Search at level 80 | about 3.7 billion tries on average; two to four minutes on a Mac's processor in two runs here |

## Where felt differs from the paper

Say these when writing about how strong the vault is.

- **The nonce.** The paper's formal signing algorithm puts a uniform 256-bit
  nonce in an `OP_RETURN` output. felt, like Espresso's own implementation,
  varies the locktime and then the sequence number instead. The paper says such
  runs are outside the nonce model of its proof, and that its stated bound
  applies to the formal algorithm. For the distance predicate its authors see no
  gain to an attacker from the difference, an estimate they mark unverified.
- **The secrets.** The paper's figure for coins at rest, about 150 bits, is for
  the lock. felt works each vault's secrets out from the wallet's 12 words,
  which carry 128 bits.
- **The level.** The paper writes that about 90 bits "may be enough for some
  Bitcoin uses", and that it has not formally established when a level is
  sufficient. felt offers level 72 (default) and level 80 (Espresso's default).
- **Review.** The paper says the construction has not been reviewed
  independently, and Espresso's repository says nothing there has been audited.

The website's "How the vault works" has a Nerd mode that sets all of this out in
Espresso's terms, linked to their paper and documents at commit `4fac166`.

## Espresso's newer lock

Since 7 December 2026 Espresso's tools no longer make the lock with pins that
felt builds. New vaults made with their tools use a lock with tags over groups
(their `docs/tags.md`): at the same level it needs 7 to 20 times fewer tries to
sign, and its spend is about 1,180 vB instead of about 1,060 vB. Their paper on
their main branch now describes that lock. Their tools still spend a lock with
pins that is already funded, and their explorer still checks it.

felt stays on the lock with pins on purpose. It is the lock felt has funded and
spent on mainnet, and that Espresso's explorer has passed. When this was
written, Espresso's own notes said no lock with tags had been funded on mainnet.
Switching would also mean keeping both locks, so vaults that already hold
bitcoin keep working and a restore from the 12 words finds both kinds.

Look at this again once a lock with tags has been funded and spent on mainnet
and Espresso's explorer checks it. The main gain would be speed at level 80,
which would open in seconds instead of minutes.

## What has been shown, and what has not

Shown:

- Vault spends made by felt's engine are accepted by Bitcoin Core's consensus
  library at levels 72 and 80, and refused when changed by one satoshi.
- Espresso's own tool can spend a vault made by felt's engine.
- The whole flow in the app, in an iPhone simulator on a private test network
  (regtest), twice: 20,000 sat moved in, a block, the spend found by the app,
  relayed and mined by a real node, 17,878 sat back in the wallet.
- The whole flow on a real iPhone on Bitcoin mainnet, on 6 December 2026:
  17,866 sat moved into a vault in block 978,957
  (`45c7beaccb49d0bb63608f7a1d45d9e191c72dc6d0813a9ce1c2321ab384f9d2`) and
  back out in block 978,959
  (`28968c13bb8b774b37125fb3805c62f81e406d366b1f4a09466c29059ce9e2fd`):
  1,061 vB, 51 witness items, a fee of 2,454 sat, 15,412 sat back in the wallet.
- Espresso's own explorer (<https://quantum.espressosys.com>) lists that spend
  as "Spend, SegWit 72 bits" and passes it on every check it runs: the script,
  the relay limits, its model, Bitcoin Core's consensus library, the rebuilt
  script, the arrangements and the lengths.

- The whole flow in the Android app, on an emulator on regtest, four times:
  20,000 sat moved in, a block, the spend found on the device in 1 to 3
  seconds, 17,878 sat back in the wallet. A spend found with no network was
  kept, not shown as sent, and sent again unchanged once the network was back.
  Bitcoin Core's consensus library accepted the spends.
- Two full level 72 cycles on Bitcoin mainnet from a real Android phone
  (OnePlus 15, Android 17), on 8 December 2026: moving in (121 vB), waiting for
  Protected, moving back (1,060 vB), then moving into the next vault,
  uninstalling while that move-in was still unconfirmed, restoring from the 12
  words alone, finding the spend in 0.26 seconds (10.1 million tries on 8
  cores), and moving back. Both move-backs passed Espresso's consensus verifier
  (`qsb2.check.consensus`), and Espresso's explorer listed the first as
  `p2wsh-pins`, level 72 (72.09 bits).

Not shown yet:

- How long the search takes on an iPhone. Nobody timed the first one.
- Trying again on mainnet after a send that did not go through (tested on
  regtest on Android, not yet on mainnet).

## What it is not

- **Not Espresso's tool.** Their tool makes a vault on a computer, is paid from
  any wallet, and spends to any address. In felt the vault lives inside the
  wallet: it is paid from the felt balance and pays back to the felt wallet.
- **Not audited, and not endorsed by Espresso.** Since 7 December 2026 their
  implementation and Lean proofs are MIT licensed; their paper and explorer are
  not. felt copies none of it. Ask them before presenting felt's vault to other
  people as theirs or as endorsed by them.
