//! felt's wallet on SHRINCSnet: one Pay-to-Merkle-Root address with one
//! leaf, a SHRINCS key, under the network's Hashstone rules (`hashstone.rs`).
//! Coins are received to it as to any address and spent through that leaf.
//! The core plans, signs and reads the chain; Swift broadcasts, since
//! SHRINCSnet's explorer does not take broadcasts.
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
mod hashstone;

use std::collections::{BTreeSet, HashSet};
use std::ffi::{c_char, CStr, CString};
use std::str::FromStr;
use std::sync::Arc;
use std::time::{SystemTime, UNIX_EPOCH};

use bdk_esplora::esplora_client::{self, BlockingClient, Tx};
use bdk_esplora::EsploraExt;
use bdk_wallet::bitcoin::absolute::LockTime;
use bdk_wallet::bitcoin::constants::genesis_block;
use bdk_wallet::bitcoin::hashes::{sha256, Hash};
use bdk_wallet::bitcoin::transaction::Version;
use bdk_wallet::bitcoin::{
    Address, Amount, FeeRate, Network, OutPoint, Psbt, ScriptBuf, Sequence, Transaction, TxIn, TxOut,
    Txid, Weight, Witness,
};
use bdk_wallet::chain::indexer::spk_txout::SpkTxOutIndex;
use bdk_wallet::chain::local_chain::LocalChain;
use bdk_wallet::chain::spk_client::SyncRequest;
use bdk_wallet::chain::{
    BlockId, CanonicalizationParams, ChainPosition, ConfirmationBlockTime, FullTxOut, IndexedTxGraph,
    TxUpdate,
};
use bdk_wallet::shrincs::{
    self, FileStateStore, FileStateStoreError, KeyState, SignatureKind, StateStore, Structure,
};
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
    /// "pqc" (a SHRINCS key's leaf, 0xc2) or "other".
    leaf: &'static str,
    /// The signature, with its sighash byte if it has one.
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
        Ok(Keys { shrincs_secret, shrincs_public })
    }

    fn store(&self) -> Result<FileStateStore, String> {
        FileStateStore::open(&self.state_dir).map_err(|e| e.to_string())
    }
}

/// What the chain holds for the wallet's one address. It starts from nothing
/// at every look.
struct Wallet {
    script_pubkey: ScriptBuf,
    chain: LocalChain,
    graph: IndexedTxGraph<ConfirmationBlockTime, SpkTxOutIndex<()>>,
}

type Coin = FullTxOut<ConfirmationBlockTime>;

impl Wallet {
    fn new(keys: &Keys) -> Self {
        let script_pubkey = hashstone::script_pubkey(&keys.shrincs_public);
        let mut index = SpkTxOutIndex::default();
        index.insert_spk((), script_pubkey.clone());
        // SHRINCSnet shares Signet's first block.
        let (chain, _) = LocalChain::from_genesis_hash(genesis_block(Network::Signet).block_hash());
        Wallet { script_pubkey, chain, graph: IndexedTxGraph::new(index) }
    }

    fn address(&self) -> String {
        Address::from_script(&self.script_pubkey, Network::Signet)
            .expect("a witness program has an address")
            .to_string()
    }

    fn sent_and_received(&self, tx: &Transaction) -> (Amount, Amount) {
        self.graph.index.sent_and_received(tx, ..)
    }

    fn unspent(&self) -> Vec<Coin> {
        let tip = self.chain.tip().block_id();
        self.graph
            .graph()
            .filter_chain_unspents(
                &self.chain,
                tip,
                CanonicalizationParams::default(),
                self.graph.index.outpoints().iter().cloned(),
            )
            .map(|(_, coin)| coin)
            .filter(|coin| coin.is_mature(tip.height))
            .collect()
    }

    /// Confirmed, or the wallet's own unconfirmed change. A payment on its
    /// way in could yet be replaced or dropped, so it counts from its first
    /// block, as in every felt wallet. There is one address for everything,
    /// so change is told by whether its transaction spent our coins.
    fn is_settled(&self, coin: &Coin) -> bool {
        coin.chain_position.is_confirmed()
            || self
                .graph
                .graph()
                .get_tx(coin.outpoint.txid)
                .is_some_and(|tx| self.sent_and_received(&tx).0 > Amount::ZERO)
    }
}

fn client(server: &str) -> BlockingClient {
    esplora_client::Builder::new(server.trim_end_matches('/'))
        .timeout(20)
        .build_blocking()
}

/// Reads the newest blocks, then every payment of the wallet's address.
///
/// BDK reads the blocks, but not the payments: it takes a page shorter than
/// 25, as Blockstream's Esplora fills them, for the last, and SHRINCSnet's
/// explorer sends 10 and pages by a query of its own. Without the rest, a
/// coin's payment in or its spend goes missing and the balance is wrong. So
/// the pages are read here until an empty one, whatever their size, and a
/// history that cannot be read to its end is an error: the app then keeps the
/// last balance it knew.
///
/// Asked by script hash, never by address: the explorer keeps its answers
/// about an address for a while, so a payment that just came in is missing
/// from them and a coin just spent looks unspent.
fn sync(wallet: &mut Wallet, client: &BlockingClient) -> Result<(), String> {
    let blocks = client
        .sync(SyncRequest::<()>::builder().chain_tip(wallet.chain.tip()).build(), 1)
        .map_err(|e| format!("server: {e}"))?;
    if let Some(tip) = blocks.chain_update {
        wallet.chain.apply_update(tip).map_err(|e| e.to_string())?;
    }

    let history = (0..3)
        .find_map(|_| history(client, &wallet.script_pubkey).transpose())
        .unwrap_or_else(|| Err("server: the history kept changing while it was read".into()))?;
    let now = SystemTime::now().duration_since(UNIX_EPOCH).map_err(|e| e.to_string())?.as_secs();
    let mut update = TxUpdate::<ConfirmationBlockTime>::default();
    for tx in history {
        for (input, prevout) in tx.vin.iter().zip(tx.previous_outputs()) {
            if let Some(prevout) = prevout {
                update.txouts.insert(OutPoint::new(input.txid, input.vout), prevout);
            }
        }
        let landed = match (tx.status.block_height, tx.status.block_hash, tx.status.block_time) {
            (Some(height), Some(hash), Some(confirmation_time)) => {
                // Its block joins the chain by the payment's own word,
                // since the explorer's list of newest blocks does not
                // always reach it. One that names another block at that
                // height wins, and the payment waits.
                let block_id = BlockId { height, hash };
                update.anchors.insert((ConfirmationBlockTime { block_id, confirmation_time }, tx.txid));
                wallet.chain.insert_block(block_id).is_ok()
            }
            _ => false,
        };
        if !landed {
            update.seen_ats.insert((tx.txid, now));
        }
        update.txs.push(Arc::new(tx.to_tx()));
    }
    let _ = wallet.graph.apply_update(update);
    Ok(())
}

/// Every payment of the address, newest first, or none when the history moved
/// between two pages: the explorer answers with the newest page again when it
/// no longer has the payment it was asked to start from.
fn history(client: &BlockingClient, script_pubkey: &ScriptBuf) -> Result<Option<Vec<Tx>>, String> {
    let mut history: Vec<Tx> = Vec::new();
    let mut seen = HashSet::new();
    let mut page = client.scripthash_txs(script_pubkey, None).map_err(|e| format!("server: {e}"))?;
    while let Some(oldest) = page.last().map(|tx| tx.txid) {
        if !page.iter().all(|tx| seen.insert(tx.txid)) {
            return Ok(None);
        }
        history.append(&mut page);
        page = older_page(client, script_pubkey, oldest)?;
        // Asked what is older than a wallet's only payment, the explorer
        // sends that payment again instead of an empty page. It is still
        // first in the list, so the history did not move: only what follows
        // it is older.
        if page.first().is_some_and(|tx| tx.txid == oldest) {
            page.remove(0);
        }
    }
    Ok(Some(history))
}

fn older_page(client: &BlockingClient, script_pubkey: &ScriptBuf, after: Txid) -> Result<Vec<Tx>, String> {
    let script_hash = sha256::Hash::hash(script_pubkey.as_bytes());
    let response = client
        .get_request(&format!("/scripthash/{script_hash:x}/txs?after_txid={after}"))
        .map_err(|e| format!("server: {e}"))?
        .send()
        .map_err(|e| format!("server: {e}"))?;
    if response.status_code != 200 {
        return Err(format!("server: HTTP {}", response.status_code));
    }
    serde_json::from_slice(response.as_bytes()).map_err(|e| format!("server: {e}"))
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
        "next_signature_bytes": hashstone::signature_size(structure, usable),
    }))
}

/// The largest among the next `count` signatures, so a fee allows for it.
fn largest_signature(keys: &Keys, store: &FileStateStore, count: usize) -> Result<usize, String> {
    let structure = keys.shrincs_secret.structure();
    let next = store
        .state(&keys.shrincs_public)
        .map_err(|e| e.to_string())?
        .and_then(|s| s.usable_counter(structure));
    Ok((0..count.max(1) as u64)
        .map(|n| hashstone::signature_size(structure, next.map(|first| first + n)))
        .max()
        .unwrap_or(shrincs::STATELESS_SIGNATURE_SIZE))
}

fn describe(account: &Account) -> Result<Value, String> {
    let keys = account.keys()?;
    let wallet = Wallet::new(&keys);
    let store = account.store()?;
    Ok(json!({
        "address": wallet.address(),
        // How the address is made, in the notation of SHRINCSnet's BDK:
        // `pk_mux` is `<key> OP_CHECKSIG` in a leaf of version 0xc2.
        "descriptor": format!("mr(pk_mux(shrincs({})))", keys.shrincs_public),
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

/// How a coin of ours was spent, from the witness.
fn spend_of(witness: &Witness) -> Spend {
    let signature_bytes = witness.nth(0).map_or(0, <[u8]>::len);
    let (leaf, kind, leaf_depth, leaf_index) = match hashstone::spend_kind(witness) {
        Some(SignatureKind::Stateless) => ("pqc", "stateless", None, None),
        Some(SignatureKind::Stateful { leaf_height, leaf_index }) => {
            ("pqc", "stateful", Some(shrincs::scheme::FXMSS_HEIGHT - leaf_height), Some(leaf_index))
        }
        None => ("other", "other", None, None),
    };
    Spend { leaf, signature_bytes, kind, leaf_depth, leaf_index }
}

fn facts(wallet: &Wallet) -> Vec<Facts> {
    let graph = wallet.graph.graph();
    let tip = wallet.chain.tip().block_id();
    graph
        .list_canonical_txs(&wallet.chain, tip, CanonicalizationParams::default())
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
                    ours: out.script_pubkey == wallet.script_pubkey,
                })
                .collect();
            let spends = tx
                .input
                .iter()
                .filter(|input| wallet.graph.index.txout(input.previous_output).is_some())
                .map(|input| spend_of(&input.witness))
                .collect();
            Facts {
                txid: entry.tx_node.txid.to_string(),
                sent: sent.to_sat(),
                received: received.to_sat(),
                fee: graph.calculate_fee(tx).ok().map(Amount::to_sat),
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
/// change.
fn spendable(wallet: &Wallet) -> u64 {
    wallet
        .unspent()
        .iter()
        .filter(|coin| wallet.is_settled(coin))
        .map(|coin| coin.txout.value.to_sat())
        .sum()
}

fn sync_answer(account: &Account, server: &str) -> Result<Value, String> {
    let keys = account.keys()?;
    let mut wallet = Wallet::new(&keys);
    sync(&mut wallet, &client(server))?;
    let store = account.store()?;
    Ok(json!({
        "address": wallet.address(),
        "balance": spendable(&wallet),
        "transactions": facts(&wallet),
        "signing": signing_state(&keys, &store)?,
    }))
}

/// Why a payment could not be built.
#[derive(Debug, PartialEq)]
enum Refusal {
    InsufficientFunds,
    Dust,
}

/// An unsigned payment and what it pays.
struct Payment {
    tx: Transaction,
    prevouts: Vec<TxOut>,
    amount: u64,
}

/// Builds one payment from `coins`, which are in the order to spend them.
/// `sats` nil sends them all, less the fee. `signature_size` is the largest
/// of the next n signatures.
fn build(
    coins: &[Coin],
    change_to: &ScriptBuf,
    to: &ScriptBuf,
    sats: Option<u64>,
    rate: FeeRate,
    tip: u32,
    signature_size: impl Fn(usize) -> Result<usize, String>,
) -> Result<Result<Payment, Refusal>, String> {
    let dust = |script: &ScriptBuf| script.minimal_non_dust().to_sat();
    if sats.is_some_and(|sats| sats < dust(to)) {
        return Ok(Err(Refusal::Dust));
    }
    let make = |coins: &[Coin], output: Vec<TxOut>| Transaction {
        version: Version::TWO,
        // As Bitcoin Core does: only for the next block, never an older one.
        lock_time: LockTime::from_height(tip).unwrap_or(LockTime::ZERO),
        input: coins
            .iter()
            .map(|coin| TxIn {
                previous_output: coin.outpoint,
                script_sig: ScriptBuf::new(),
                sequence: Sequence::ENABLE_RBF_NO_LOCKTIME,
                witness: Witness::new(),
            })
            .collect(),
        output,
    };
    let pay = |script: &ScriptBuf, sats: u64| TxOut {
        value: Amount::from_sat(sats),
        script_pubkey: script.clone(),
    };
    // The frame and the outputs, the two bytes that mark a witness, and the
    // inputs with their signatures.
    let fee_of = |count: usize, output: &[TxOut]| -> Result<u64, String> {
        let bare = make(&[], output.to_vec());
        let frame = 4 * bare.base_size() as u64 + 2 + if count >= 0xfd { 8 } else { 0 };
        let inputs = count as u64 * hashstone::input_weight(signature_size(count)?);
        // By whole vbytes, as nodes count, so it is never a sat under the rate.
        rate.fee_vb(Weight::from_wu(frame + inputs).to_vbytes_ceil())
            .map(Amount::to_sat)
            .ok_or_else(|| "fee rate out of range".into())
    };
    let done = |coins: &[Coin], output: Vec<TxOut>, amount: u64| Payment {
        tx: make(coins, output),
        prevouts: coins.iter().map(|coin| coin.txout.clone()).collect(),
        amount,
    };

    let Some(sats) = sats else {
        let total: u64 = coins.iter().map(|coin| coin.txout.value.to_sat()).sum();
        let fee = fee_of(coins.len(), &[pay(to, total)])?;
        let Some(amount) = total.checked_sub(fee).filter(|_| !coins.is_empty()) else {
            return Ok(Err(Refusal::InsufficientFunds));
        };
        if amount < dust(to) {
            return Ok(Err(Refusal::InsufficientFunds));
        }
        return Ok(Ok(done(coins, vec![pay(to, amount)], amount)));
    };

    let mut total = 0u64;
    for count in 1..=coins.len() {
        total += coins[count - 1].txout.value.to_sat();
        let alone = vec![pay(to, sats)];
        let Some(left) = total.checked_sub(sats) else { continue };
        if left < fee_of(count, &alone)? {
            continue;
        }
        // Change comes back to the same address, unless it is too little to
        // be worth an output: then it goes to the fee.
        let mut both = vec![pay(to, sats), pay(change_to, 0)];
        let change = left.saturating_sub(fee_of(count, &both)?);
        if change < dust(change_to) {
            return Ok(Ok(done(&coins[..count], alone, sats)));
        }
        both[1].value = Amount::from_sat(change);
        return Ok(Ok(done(&coins[..count], both, sats)));
    }
    Ok(Err(Refusal::InsufficientFunds))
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
    let mut wallet = Wallet::new(&keys);
    sync(&mut wallet, &client(server))?;

    let destination = Address::from_str(to)
        .map_err(|e| format!("address: {e}"))?
        .require_network(Network::Signet)
        .map_err(|_| "wrong network".to_string())?;
    let store = account.store()?;

    // Coins a payment sent moments ago already spends: the server may not
    // list that payment yet, and a second one must not be built from them.
    let left_alone: BTreeSet<OutPoint> = avoid.iter().filter_map(|text| OutPoint::from_str(text).ok()).collect();
    let mut coins: Vec<Coin> = wallet
        .unspent()
        .into_iter()
        .filter(|coin| wallet.is_settled(coin) && !left_alone.contains(&coin.outpoint))
        .collect();
    // Largest coins first, so a payment spends as few coins as it can. Every
    // coin spent needs its own SHRINCS signature: large, and for a compact
    // one, a counter used up. It also makes the choice the same at every fee
    // rate, so the speeds differ by their rate alone.
    coins.sort_by_key(|coin| (std::cmp::Reverse(coin.txout.value), coin.outpoint));
    if !all && sats.is_none() {
        return Err("no amount".into());
    }
    let sats = if all { None } else { sats };
    let to_spk = destination.script_pubkey();
    let tip = wallet.chain.tip().height();

    let mut plans = Vec::new();
    for &rate in rates {
        if !(rate.is_finite() && (0.1..=5_000.0).contains(&rate)) {
            plans.push(json!({ "error": "fee rate out of range" }));
            continue;
        }
        let fee_rate = FeeRate::from_sat_per_kwu((rate * 250.0).ceil() as u64);
        let built = build(&coins, &wallet.script_pubkey, &to_spk, sats, fee_rate, tip, |count| {
            largest_signature(&keys, &store, count)
        })?;
        match built {
            Ok(payment) => {
                let mut psbt = Psbt::from_unsigned_tx(payment.tx).map_err(|e| e.to_string())?;
                for (input, prevout) in psbt.inputs.iter_mut().zip(payment.prevouts) {
                    input.witness_utxo = Some(prevout);
                }
                plans.push(json!({
                    "psbt": psbt.to_string(),
                    "txid": psbt.unsigned_tx.compute_txid().to_string(),
                    "fee": psbt.fee().map_err(|e| e.to_string())?.to_sat(),
                    "amount": payment.amount,
                    "outputs": psbt.unsigned_tx.output.len(),
                }));
            }
            Err(Refusal::InsufficientFunds) => plans.push(json!({ "error": "insufficient_funds" })),
            Err(Refusal::Dust) => plans.push(json!({ "error": "dust" })),
        }
    }
    Ok(json!({ "plans": plans }))
}

fn sign_psbt(account: &Account, psbt: &str) -> Result<Value, String> {
    let keys = account.keys()?;
    let psbt = Psbt::from_str(psbt).map_err(|e| format!("psbt: {e}"))?;
    let ours = hashstone::script_pubkey(&keys.shrincs_public);
    let prevouts: Vec<TxOut> = psbt
        .inputs
        .iter()
        .map(|input| input.witness_utxo.clone().filter(|prevout| prevout.script_pubkey == ours))
        .collect::<Option<_>>()
        .ok_or("an input of the payment is not the wallet's")?;
    if prevouts.is_empty() {
        return Err("the payment spends nothing".into());
    }
    let fee = psbt.fee().map_err(|e| e.to_string())?.to_sat();
    let mut tx = psbt.unsigned_tx;
    let mut store = account.store()?;
    let structure = keys.shrincs_secret.structure();

    let mut counters: Vec<u64> = Vec::new();
    for index in 0..tx.input.len() {
        // Store, then sign: the counter is on disk as used before the key is.
        let counter = store.reserve(&keys.shrincs_public, structure).map_err(|e| e.to_string())?;
        let witness = hashstone::sign(&tx, index, &prevouts, &keys.shrincs_secret, counter)?;
        tx.input[index].witness = witness;
        counters.extend(counter);
    }
    // Check every input against the network's rules before it leaves.
    let kinds = (0..tx.input.len())
        .map(|index| {
            Ok(match hashstone::verify(&tx, index, &prevouts, &keys.shrincs_public)? {
                SignatureKind::Stateless => "stateless",
                SignatureKind::Stateful { .. } => "stateful",
            })
        })
        .collect::<Result<Vec<&str>, String>>()?;
    let signature_bytes: Vec<usize> =
        tx.input.iter().map(|i| i.witness.nth(0).map_or(0, <[u8]>::len)).collect();

    let inputs: Vec<String> = tx.input.iter().map(|i| i.previous_output.to_string()).collect();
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
mod tests;
