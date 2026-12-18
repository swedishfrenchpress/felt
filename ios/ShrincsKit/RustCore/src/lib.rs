//! felt's wallet on SHRINCSnet: one Pay-to-Merkle-Root address with two
//! leaves, a SHRINCS key (leaf version 0xc2) and a P-521 key (0xc4), as the
//! Delving design has in mind. Coins are received to it as to any address and
//! spent through the SHRINCS leaf. The core plans, signs and reads the chain;
//! Swift broadcasts, since SHRINCSnet's explorer does not take broadcasts.
//!
//! Swift talks to it through one C function that takes a JSON request and
//! returns a JSON answer (`shrincs_call`), and one that frees the answer.
//!
//! The SHRINCS signing state (the counter of stateful signatures) lives in
//! files in `state_dir`, written before every signature. A key only has state
//! if felt registered it when the wallet's words were made in this app; a key
//! without state signs on the stateless path, as SHRINCS requires of a key
//! restored from a backup.

#[cfg(target_os = "android")]
mod android;

use std::collections::BTreeSet;
use std::ffi::{c_char, CStr, CString};
use std::str::FromStr;

use bdk_esplora::esplora_client::{self, BlockingClient};
use bdk_esplora::EsploraExt;
use bdk_wallet::bitcoin::{Address, Amount, FeeRate, Network, OutPoint, Psbt, Transaction};
use bdk_wallet::chain::ChainPosition;
use bdk_wallet::coin_selection::LargestFirstCoinSelection;
use bdk_wallet::p2mr::{self, p521, MrLeafVersion};
use bdk_wallet::shrincs::{
    self, FileStateStore, FileStateStoreError, KeyState, ShrincsSigner, SignatureKind, StateStore,
    Structure,
};
use bdk_wallet::{KeychainKind, Wallet};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};

/// The stateful tree: one more compact signature than this depth, 65 in all,
/// as SHRINCSnet's own wallet has. The first is 548 bytes, and each after it
/// grows by about 16 bytes, to about 1,563 at the last. After that, every
/// signature is stateless (5,777 bytes).
const TREE_DEPTH: u8 = 64;
const COMPACT_SIGNATURES: u64 = TREE_DEPTH as u64 + 1;

/// What every request carries: the wallet's keys and where its state lives.
#[derive(Deserialize)]
struct Account {
    /// 48 bytes, hex: the seed of the SHRINCS key.
    shrincs_seed: String,
    /// 32 bytes, hex: the seed of the P-521 key.
    p521_seed: String,
    /// The directory of the SHRINCS signing state. Device only, never backed up.
    state_dir: String,
}

#[derive(Deserialize)]
#[serde(tag = "op", rename_all = "snake_case")]
enum Request {
    /// The address and signing state, without asking a server.
    Describe {
        #[serde(flatten)]
        account: Account,
    },
    /// Start keeping state for a key made in this app. Never for a restored one.
    Register {
        #[serde(flatten)]
        account: Account,
    },
    /// Balance and every transaction, from the Esplora server, as facts the
    /// app maps onto its own rows.
    Sync {
        #[serde(flatten)]
        account: Account,
        server: String,
    },
    /// Builds, without signing, one payment to `to` for each fee rate: its
    /// fee and size come from the size of the signatures the key will make.
    /// Nothing is spent: signing is a separate step, for the one chosen.
    Plan {
        #[serde(flatten)]
        account: Account,
        server: String,
        to: String,
        sats: Option<u64>,
        #[serde(default)]
        all: bool,
        sat_per_vb: Vec<f64>,
        /// Coins ("txid:vout") a payment just sent from this phone spends,
        /// which the server may not list as spent yet. Never built from.
        #[serde(default)]
        avoid: Vec<String>,
    },
    /// Signs a planned payment through the SHRINCS leaf. A stateful signature
    /// spends a counter whether or not the payment is ever broadcast.
    SignPsbt {
        #[serde(flatten)]
        account: Account,
        psbt: String,
    },
}

/// One output of a transaction, as the app reads it.
#[derive(Serialize)]
struct Output {
    value: u64,
    address: Option<String>,
    ours: bool,
}

/// What a spend of the wallet's coins put on chain, read from its witness.
#[derive(Serialize)]
struct Spend {
    /// "pqc" (0xc2, SHRINCS), "ecc" (0xc4, P-521), or "other".
    leaf: &'static str,
    /// The signature, with its sighash byte.
    signature_bytes: usize,
    /// "stateful" or "stateless", from the signature's header.
    kind: &'static str,
    /// For a stateful signature, its leaf: how many levels under the root,
    /// and its left-to-right index there. In felt's unbalanced tree, compact
    /// signature n (n up to 64) is the right-hand leaf (index 1) n levels
    /// down, and the 65th is the left-hand leaf (index 0) 64 levels down.
    leaf_depth: Option<u8>,
    leaf_index: Option<u64>,
}

#[derive(Serialize)]
struct Facts {
    txid: String,
    /// Our coins it spends.
    sent: u64,
    /// What it pays to our address.
    received: u64,
    fee: Option<u64>,
    height: Option<u32>,
    /// Unix time of its block.
    confirmed_at: Option<u64>,
    /// Unix time it was first seen, while unconfirmed.
    first_seen: Option<u64>,
    outputs: Vec<Output>,
    vsize: u64,
    /// One entry per input that spent our coins.
    spends: Vec<Spend>,
}

struct Keys {
    shrincs_secret: shrincs::SecretKey,
    shrincs_public: shrincs::PublicKey,
    p521: p521::SecretKey,
}

fn unhex<const N: usize>(text: &str) -> Result<[u8; N], String> {
    if text.len() != 2 * N {
        return Err(format!("expected {N} bytes of hex"));
    }
    let mut out = [0u8; N];
    for (i, byte) in out.iter_mut().enumerate() {
        *byte = u8::from_str_radix(&text[2 * i..2 * i + 2], 16).map_err(|e| e.to_string())?;
    }
    Ok(out)
}

impl Account {
    fn keys(&self) -> Result<Keys, String> {
        let seed: [u8; shrincs::scheme::SEED_SIZE] = unhex(&self.shrincs_seed)?;
        let (shrincs_secret, shrincs_public) =
            shrincs::scheme::keygen(&seed, Structure::unbalanced(TREE_DEPTH))
                .map_err(|e| format!("SHRINCS key: {e:?}"))?;
        let p521_seed: [u8; 32] = unhex(&self.p521_seed)?;
        Ok(Keys {
            shrincs_secret,
            shrincs_public,
            p521: p521::SecretKey::from_seed(&p521_seed),
        })
    }

    fn store(&self) -> Result<FileStateStore, String> {
        FileStateStore::open(&self.state_dir).map_err(|e| e.to_string())
    }
}

fn wallet(keys: &Keys) -> Result<Wallet, String> {
    let descriptor = p2mr::pqc_and_ecc_descriptor(&keys.shrincs_public, &keys.p521.public_key());
    Wallet::create_single(descriptor)
        .network(Network::Signet)
        .create_wallet_no_persist()
        .map_err(|e| e.to_string())
}

fn address(wallet: &Wallet) -> String {
    wallet.peek_address(KeychainKind::External, 0).address.to_string()
}

fn client(server: &str) -> BlockingClient {
    esplora_client::Builder::new(server.trim_end_matches('/'))
        .timeout(20)
        .build_blocking()
}

fn sync(wallet: &mut Wallet, client: &BlockingClient) -> Result<(), String> {
    // SHRINCSnet's explorer now and then answers with a list of newest blocks
    // that does not reach the blocks its own transactions name; the payments
    // then read as unconfirmed. Seen on 2026-12-15. So when a payment the
    // server places in a block does not land in one, it is asked once more.
    for attempt in 0..2 {
        // One address: a gap of one is all there is to look at.
        let update = client
            .full_scan(wallet.start_full_scan(), 1, 2)
            .map_err(|e| format!("server: {e}"))?;
        let anchored: BTreeSet<_> = update.tx_update.anchors.iter().map(|(_, txid)| *txid).collect();
        wallet.apply_update(update).map_err(|e| e.to_string())?;
        let landed = wallet
            .transactions()
            .filter(|t| t.chain_position.is_confirmed() && anchored.contains(&t.tx_node.txid))
            .count();
        if landed == anchored.len() || attempt == 1 {
            break;
        }
    }
    Ok(())
}

fn signing_state(keys: &Keys, store: &FileStateStore) -> Result<Value, String> {
    let structure = keys.shrincs_secret.structure();
    let state = store
        .state(&keys.shrincs_public)
        .map_err(|e: FileStateStoreError| e.to_string())?;
    let usable = state.and_then(|s| s.usable_counter(structure));
    let (kind, used, left) = match (state, usable) {
        (None, _) => ("stateless", None, 0u64),
        (Some(KeyState::Exhausted), _) => ("exhausted", None, 0),
        (Some(KeyState::Next(next)), Some(_)) => ("stateful", Some(next), COMPACT_SIGNATURES.saturating_sub(next)),
        (Some(KeyState::Next(next)), None) => ("exhausted", Some(next), 0),
    };
    Ok(json!({
        "kind": kind,
        "used": used,
        "stateful_left": left,
        "next_signature_bytes": structure.signature_size(usable),
    }))
}

fn next_counter(keys: &Keys, store: &FileStateStore) -> Option<u64> {
    let structure = keys.shrincs_secret.structure();
    store
        .state(&keys.shrincs_public)
        .ok()
        .flatten()
        .and_then(|s| s.usable_counter(structure))
}

fn describe(account: &Account) -> Result<Value, String> {
    let keys = account.keys()?;
    let wallet = wallet(&keys)?;
    let store = account.store()?;
    Ok(json!({
        "address": address(&wallet),
        "descriptor": wallet.public_descriptor(KeychainKind::External).to_string(),
        "signing": signing_state(&keys, &store)?,
    }))
}

fn register(account: &Account) -> Result<Value, String> {
    let keys = account.keys()?;
    let mut store = account.store()?;
    let registered = match store.register(&keys.shrincs_public) {
        Ok(()) => true,
        // Already keeping state: never reset it.
        Err(FileStateStoreError::AlreadyRegistered) => false,
        Err(e) => return Err(e.to_string()),
    };
    Ok(json!({ "registered": registered, "signing": signing_state(&keys, &store)? }))
}

/// The leaf a P2MR input was spent through, and its signature, from the
/// witness: the signature first, then the leaf's script, then the control
/// block, whose first byte (less its low bit) is the leaf version.
fn spend_of(witness: &bdk_wallet::bitcoin::Witness) -> Spend {
    let items: Vec<&[u8]> = witness.iter().collect();
    let leaf = match items.last().and_then(|c| c.first()) {
        Some(b) if b & 0xfe == 0xc2 => "pqc",
        Some(b) if b & 0xfe == 0xc4 => "ecc",
        _ => "other",
    };
    let signature = items.first().copied().unwrap_or_default();
    let signature_bytes = signature.len();
    // The witness carries the signature with its sighash byte; the header
    // read wants the signature alone.
    let parsed = if leaf == "pqc" && !signature.is_empty() {
        shrincs::scheme::signature_kind(&signature[..signature.len() - 1])
            .or_else(|| shrincs::scheme::signature_kind(signature))
    } else {
        None
    };
    let (kind, leaf_depth, leaf_index) = match parsed {
        Some(SignatureKind::Stateless) => ("stateless", None, None),
        Some(SignatureKind::Stateful { leaf_height, leaf_index }) => {
            ("stateful", Some(shrincs::scheme::FXMSS_HEIGHT - leaf_height), Some(leaf_index))
        }
        // Not readable as SHRINCS: fall back to the size. A stateless
        // signature is 5,777 bytes, plus its sighash byte.
        None if leaf == "pqc" && signature_bytes >= shrincs::STATELESS_SIGNATURE_SIZE => ("stateless", None, None),
        None if leaf == "pqc" => ("stateful", None, None),
        None => ("other", None, None),
    };
    Spend { leaf, signature_bytes, kind, leaf_depth, leaf_index }
}

fn facts(wallet: &Wallet) -> Vec<Facts> {
    let ours: BTreeSet<OutPoint> = wallet.list_output().map(|o| o.outpoint).collect();
    wallet
        .transactions()
        .map(|entry| {
            let tx: &Transaction = &entry.tx_node.tx;
            let (sent, received) = wallet.sent_and_received(tx);
            let (height, confirmed_at, first_seen) = match &entry.chain_position {
                ChainPosition::Confirmed { anchor, .. } => {
                    (Some(anchor.block_id.height), Some(anchor.confirmation_time), None)
                }
                ChainPosition::Unconfirmed { first_seen, last_seen, .. } => {
                    (None, None, first_seen.or(*last_seen))
                }
            };
            let outputs = tx
                .output
                .iter()
                .map(|out| Output {
                    value: out.value.to_sat(),
                    address: Address::from_script(&out.script_pubkey, Network::Signet)
                        .ok()
                        .map(|a| a.to_string()),
                    ours: wallet.is_mine(out.script_pubkey.clone()),
                })
                .collect();
            let spends = tx
                .input
                .iter()
                .filter(|input| ours.contains(&input.previous_output))
                .map(|input| spend_of(&input.witness))
                .collect();
            Facts {
                txid: entry.tx_node.txid.to_string(),
                sent: sent.to_sat(),
                received: received.to_sat(),
                fee: wallet.calculate_fee(tx).ok().map(Amount::to_sat),
                height,
                confirmed_at,
                first_seen,
                outputs,
                vsize: tx.vsize() as u64,
                spends,
            }
        })
        .collect()
}

/// The balance as the app counts it: confirmed coins and our own unconfirmed
/// change; a payment on its way in counts from its first block. BDK's own
/// "trusted pending" only trusts change on a separate change keychain, and
/// this wallet has one address for everything, so change is counted here by
/// whether the transaction that made it spent our coins.
fn spendable(wallet: &Wallet) -> u64 {
    let confirmed = wallet.balance().confirmed.to_sat();
    let change: u64 = wallet
        .list_unspent()
        .filter(|o| !o.chain_position.is_confirmed())
        .filter(|o| {
            wallet
                .get_tx(o.outpoint.txid)
                .map(|tx| wallet.sent_and_received(&tx.tx_node.tx).0 > Amount::ZERO)
                .unwrap_or(false)
        })
        .map(|o| o.txout.value.to_sat())
        .sum();
    confirmed + change
}

fn sync_answer(account: &Account, server: &str) -> Result<Value, String> {
    let keys = account.keys()?;
    let mut wallet = wallet(&keys)?;
    sync(&mut wallet, &client(server))?;
    let store = account.store()?;
    Ok(json!({
        "address": address(&wallet),
        "balance": spendable(&wallet),
        "transactions": facts(&wallet),
        "signing": signing_state(&keys, &store)?,
    }))
}

fn plan(
    account: &Account,
    server: &str,
    to: &str,
    sats: Option<u64>,
    all: bool,
    rates: &[f64],
    avoid: &[String],
) -> Result<Value, String> {
    let keys = account.keys()?;
    let mut wallet = wallet(&keys)?;
    sync(&mut wallet, &client(server))?;

    let destination = Address::from_str(to)
        .map_err(|e| format!("address: {e}"))?
        .require_network(Network::Signet)
        .map_err(|_| "wrong network".to_string())?;
    let signer = ShrincsSigner::new(keys.shrincs_secret.clone(), account.store()?);

    // Payments still on their way in are left alone, as in every felt
    // wallet: they could yet be replaced or dropped. Our own change is not.
    let mut left_alone: BTreeSet<OutPoint> = wallet
        .list_unspent()
        .filter(|o| !o.chain_position.is_confirmed())
        .filter(|o| {
            wallet
                .get_tx(o.outpoint.txid)
                .map(|tx| wallet.sent_and_received(&tx.tx_node.tx).0 == Amount::ZERO)
                .unwrap_or(true)
        })
        .map(|o| o.outpoint)
        .collect();
    // Coins a payment sent moments ago already spends: the server may not
    // list that payment yet, and a second one must not be built from them.
    left_alone.extend(avoid.iter().filter_map(|text| OutPoint::from_str(text).ok()));
    let on_its_way: Vec<OutPoint> = left_alone.iter().copied().collect();
    // The fee allows for the largest signature the payment could need: one
    // for every coin it could spend, and no more.
    let inputs = wallet
        .list_unspent()
        .filter(|o| !left_alone.contains(&o.outpoint))
        .count()
        .max(1);
    let signature_size = signer.max_next_signature_size(inputs).map_err(|e| e.to_string())?;

    let mut plans = Vec::new();
    for &rate in rates {
        if !(rate.is_finite() && (0.1..=5_000.0).contains(&rate)) {
            plans.push(json!({ "error": "fee rate out of range" }));
            continue;
        }
        let fee_rate = FeeRate::from_sat_per_kwu((rate * 250.0).ceil() as u64);
        // Largest coins first, so a payment spends as few coins as it can.
        // Every coin spent needs its own SHRINCS signature: large, and for a
        // compact one, a counter used up. It also makes the choice the same
        // at every fee rate, so the speeds differ by their rate alone. BDK's
        // default draws coins partly at random, and one speed could pick
        // two coins where another picked one, and cost twice as much.
        let mut builder = wallet.build_tx().coin_selection(LargestFirstCoinSelection);
        builder
            .fee_rate(fee_rate)
            .shrincs_signature_size(signature_size)
            .unspendable(on_its_way.clone());
        if all {
            builder.drain_wallet().drain_to(destination.script_pubkey());
        } else if let Some(sats) = sats {
            builder.add_recipient(destination.script_pubkey(), Amount::from_sat(sats));
        } else {
            return Err("no amount".into());
        }
        match builder.finish() {
            Ok(psbt) => {
                let fee = psbt.fee().map_err(|e| e.to_string())?.to_sat();
                let to_spk = destination.script_pubkey();
                let amount: u64 = psbt
                    .unsigned_tx
                    .output
                    .iter()
                    .filter(|o| o.script_pubkey == to_spk)
                    .map(|o| o.value.to_sat())
                    .sum();
                plans.push(json!({
                    "psbt": psbt.to_string(),
                    "txid": psbt.unsigned_tx.compute_txid().to_string(),
                    "fee": fee,
                    "amount": if all { amount } else { sats.unwrap_or(amount) },
                    "outputs": psbt.unsigned_tx.output.len(),
                }));
            }
            Err(e) => {
                let text = format!("{e:?}");
                let error = if text.contains("InsufficientFunds") || text.contains("NoUtxosSelected") {
                    "insufficient_funds"
                } else if text.contains("Dust") {
                    "dust"
                } else {
                    "failed"
                };
                plans.push(json!({ "error": error, "detail": text }));
            }
        }
    }
    Ok(json!({ "plans": plans }))
}

fn sign_psbt(account: &Account, psbt: &str) -> Result<Value, String> {
    let keys = account.keys()?;
    let wallet = wallet(&keys)?;
    let mut psbt = Psbt::from_str(psbt).map_err(|e| format!("psbt: {e}"))?;
    let store = account.store()?;
    let first_counter = next_counter(&keys, &store);

    // Store, then sign: the signer records each counter before using it.
    let mut signer = ShrincsSigner::new(keys.shrincs_secret.clone(), store);
    let signed = p2mr::sign_pqc(&mut psbt, &mut signer, None, None)
        .map_err(|e| format!("signing: {e:?}"))?;
    if signed.is_empty() {
        return Err("no input of the payment is the wallet's".into());
    }
    let kinds: Vec<&str> = signed
        .iter()
        .map(|s| match s.shrincs {
            Some(SignatureKind::Stateless) => "stateless",
            Some(_) => "stateful",
            None => "other",
        })
        .collect();
    let stateful = kinds.iter().filter(|k| **k == "stateful").count() as u64;
    let counters: Vec<u64> = first_counter
        .map(|first| (first..first + stateful).collect())
        .unwrap_or_default();
    let signature_bytes: Vec<usize> = signed.iter().map(|s| s.size).collect();

    if !wallet.finalize_psbt(&mut psbt).map_err(|e| e.to_string())? {
        return Err("the payment could not be finalized".into());
    }
    // Check every input against the network's rules before it leaves.
    for index in 0..psbt.inputs.len() {
        let spend = p2mr::verify_finalized_psbt_input(&psbt, index)
            .map_err(|e| format!("verify: {e:?}"))?;
        if spend.leaf.leaf_version() != MrLeafVersion::Pqc {
            return Err("spent through the wrong leaf".into());
        }
    }
    let fee = psbt.fee().map_err(|e| e.to_string())?.to_sat();
    let tx = psbt.extract_tx().map_err(|e| e.to_string())?;
    let inputs: Vec<String> = tx.input.iter().map(|i| i.previous_output.to_string()).collect();
    let store = account.store()?;
    Ok(json!({
        "txid": tx.compute_txid().to_string(),
        "inputs": inputs,
        "hex": bdk_wallet::bitcoin::consensus::encode::serialize_hex(&tx),
        "fee": fee,
        "vsize": tx.vsize(),
        "signatures": kinds,
        "signature_bytes": signature_bytes,
        "counters": counters,
        "signing": signing_state(&keys, &store)?,
    }))
}

/// The same as `shrincs_call`, for Rust callers and tests.
pub fn handle(request: &str) -> Value {
    let parsed: Result<Request, _> = serde_json::from_str(request);
    let result = match parsed {
        Err(e) => Err(format!("request: {e}")),
        Ok(Request::Describe { account }) => describe(&account),
        Ok(Request::Register { account }) => register(&account),
        Ok(Request::Sync { account, server }) => sync_answer(&account, &server),
        Ok(Request::Plan { account, server, to, sats, all, sat_per_vb, avoid }) => {
            plan(&account, &server, &to, sats, all, &sat_per_vb, &avoid)
        }
        Ok(Request::SignPsbt { account, psbt }) => sign_psbt(&account, &psbt),
    };
    match result {
        Ok(value) => json!({ "ok": value }),
        Err(error) => json!({ "error": error }),
    }
}

/// Answers one JSON request. The answer is `{"ok": ...}` or `{"error": "..."}`,
/// and must be freed with `shrincs_free`. Blocks while it asks the server.
///
/// # Safety
/// `request` must be a valid NUL-terminated UTF-8 string.
#[no_mangle]
pub unsafe extern "C" fn shrincs_call(request: *const c_char) -> *mut c_char {
    let answer = if request.is_null() {
        json!({ "error": "no request" })
    } else {
        match CStr::from_ptr(request).to_str() {
            Ok(text) => std::panic::catch_unwind(|| handle(text))
                .unwrap_or_else(|_| json!({ "error": "the SHRINCS core stopped unexpectedly" })),
            Err(_) => json!({ "error": "request is not UTF-8" }),
        }
    };
    CString::new(answer.to_string())
        .unwrap_or_else(|_| CString::new("{\"error\":\"answer\"}").unwrap())
        .into_raw()
}

/// Frees an answer from `shrincs_call`.
///
/// # Safety
/// `answer` must come from `shrincs_call`, and be freed once.
#[no_mangle]
pub unsafe extern "C" fn shrincs_free(answer: *mut c_char) {
    if !answer.is_null() {
        drop(CString::from_raw(answer));
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use bdk_wallet::bitcoin::Witness;

    /// A witness shaped like a P2MR spend through the SHRINCS leaf: a
    /// signature of the given header and size (plus a sighash byte), a script
    /// and a control block starting 0xc2.
    fn witness(signature: Vec<u8>) -> Witness {
        let mut with_sighash = signature;
        with_sighash.push(0x00);
        Witness::from_slice(&[with_sighash, vec![0x51], vec![0xc2, 0x00]])
    }

    fn stateful(depth: u8, index: u64, len: usize) -> Vec<u8> {
        let mut s = vec![0u8; len];
        s[0] = shrincs::scheme::FXMSS_HEIGHT - depth;
        let size = (depth.min(32) as usize).div_ceil(8);
        s[17..17 + size].copy_from_slice(&index.to_be_bytes()[8 - size..]);
        s
    }

    #[test]
    fn reads_the_leaf_from_the_signature() {
        // Compact 1 of 65: one level down, the right-hand leaf, 548 bytes.
        let first = spend_of(&witness(stateful(1, 1, 548)));
        assert_eq!((first.kind, first.leaf_depth, first.leaf_index), ("stateful", Some(1), Some(1)));
        assert_eq!(first.signature_bytes, 549);
        // Compact 30 of 65: 1,015 bytes.
        let thirtieth = spend_of(&witness(stateful(30, 1, 1015)));
        assert_eq!((thirtieth.leaf_depth, thirtieth.leaf_index), (Some(30), Some(1)));
        // Compact 65 of 65: the left-hand leaf 64 levels down.
        let last = spend_of(&witness(stateful(64, 0, 1563)));
        assert_eq!((last.leaf_depth, last.leaf_index), (Some(64), Some(0)));
        // Stateless: 5,777 bytes.
        let mut stateless = vec![0u8; shrincs::STATELESS_SIGNATURE_SIZE];
        stateless[0] = shrincs::scheme::FXMSS_HEIGHT;
        let spend = spend_of(&witness(stateless));
        assert_eq!((spend.kind, spend.leaf_depth), ("stateless", None));
    }
}
