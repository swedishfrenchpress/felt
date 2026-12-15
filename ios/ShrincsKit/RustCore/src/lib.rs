//! felt's quantum account on SHRINCSnet: one Pay-to-Merkle-Root address with
//! two leaves, a SHRINCS key (leaf version 0xc2) and a P-521 key (0xc4), as
//! the Delving design has in mind. Coins are moved in with an ordinary
//! payment and spent through the SHRINCS leaf. The core signs; Swift
//! broadcasts, since SHRINCSnet's explorer does not take broadcasts.
//!
//! Swift talks to it through one C function that takes a JSON request and
//! returns a JSON answer (`shrincs_call`), and one that frees the answer.
//!
//! The SHRINCS signing state (the counter of stateful signatures) lives in
//! files in `state_dir`, written before every signature. A key only has state
//! if felt registered it when the wallet's words were made in this app; a key
//! without state signs on the stateless path, as SHRINCS requires of a key
//! restored from a backup.

use std::ffi::{c_char, CStr, CString};
use std::str::FromStr;

use bdk_esplora::esplora_client::{self, BlockingClient};
use bdk_esplora::EsploraExt;
use bdk_wallet::bitcoin::{Address, Amount, FeeRate, Network, Transaction};
use bdk_wallet::chain::ChainPosition;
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

/// What every request carries: the account's keys and where its state lives.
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
    /// Balance, coins and payments, from the Esplora server.
    Sync {
        #[serde(flatten)]
        account: Account,
        server: String,
    },
    /// Build and sign a payment to `to` through the SHRINCS leaf. With `all`,
    /// everything goes, less the fee. Signing spends a counter whether or not
    /// the payment is ever broadcast.
    Sign {
        #[serde(flatten)]
        account: Account,
        server: String,
        to: String,
        sats: Option<u64>,
        #[serde(default)]
        all: bool,
        sat_per_vb: f64,
    },
}

#[derive(Serialize)]
struct Payment {
    txid: String,
    /// Sats into the account less sats out of it; negative for a spend.
    net: i64,
    fee: Option<u64>,
    height: Option<u32>,
    /// Unix time: the block's for a confirmed payment, first seen otherwise.
    time: Option<u64>,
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

fn client(server: &str) -> Result<BlockingClient, String> {
    esplora_client::Builder::new(server.trim_end_matches('/'))
        .timeout(20)
        .build_blocking()
        .pipe(Ok)
}

trait Pipe: Sized {
    fn pipe<T>(self, f: impl FnOnce(Self) -> T) -> T {
        f(self)
    }
}
impl<T> Pipe for T {}

fn sync(wallet: &mut Wallet, client: &BlockingClient) -> Result<(), String> {
    // One address: a gap of one is all there is to look at.
    let update = client
        .full_scan(wallet.start_full_scan(), 1, 2)
        .map_err(|e| format!("server: {e}"))?;
    wallet.apply_update(update).map_err(|e| e.to_string())
}

fn signing_state(keys: &Keys, store: &FileStateStore) -> Result<Value, String> {
    let structure = keys.shrincs_secret.structure();
    let state = store
        .state(&keys.shrincs_public)
        .map_err(|e: FileStateStoreError| e.to_string())?;
    let (kind, used, left) = match state {
        None => ("stateless", None, 0u64),
        Some(KeyState::Exhausted) => ("exhausted", None, 0),
        Some(KeyState::Next(next)) => {
            let total = u64::from(TREE_DEPTH) + 1;
            match state.and_then(|s| s.usable_counter(structure)) {
                Some(_) => ("stateful", Some(next), total.saturating_sub(next)),
                None => ("exhausted", Some(next), 0),
            }
        }
    };
    let next_size = structure.signature_size(state.and_then(|s| s.usable_counter(structure)));
    Ok(json!({
        "kind": kind,
        "used": used,
        "stateful_left": left,
        "next_signature_bytes": next_size,
    }))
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

fn payments(wallet: &Wallet) -> Vec<Payment> {
    let mut list: Vec<Payment> = wallet
        .transactions()
        .map(|entry| {
            let tx: &Transaction = &entry.tx_node.tx;
            let (sent, received) = wallet.sent_and_received(tx);
            let (height, time) = match &entry.chain_position {
                ChainPosition::Confirmed { anchor, .. } => {
                    (Some(anchor.block_id.height), Some(anchor.confirmation_time))
                }
                ChainPosition::Unconfirmed { first_seen, last_seen, .. } => {
                    (None, first_seen.or(*last_seen))
                }
            };
            Payment {
                txid: entry.tx_node.txid.to_string(),
                net: received.to_sat() as i64 - sent.to_sat() as i64,
                fee: wallet.calculate_fee(tx).ok().map(Amount::to_sat),
                height,
                time,
            }
        })
        .collect();
    // Waiting payments first, then newest block first.
    list.sort_by_key(|p| std::cmp::Reverse(p.height.unwrap_or(u32::MAX)));
    list
}

fn sync_answer(account: &Account, server: &str) -> Result<Value, String> {
    let keys = account.keys()?;
    let mut wallet = wallet(&keys)?;
    let client = client(server)?;
    sync(&mut wallet, &client)?;
    let balance = wallet.balance();
    let store = account.store()?;
    Ok(json!({
        "address": address(&wallet),
        "confirmed": balance.confirmed.to_sat(),
        "pending": (balance.trusted_pending + balance.untrusted_pending).to_sat(),
        "coins": wallet.list_unspent().count(),
        "payments": payments(&wallet),
        "signing": signing_state(&keys, &store)?,
    }))
}

fn sign(
    account: &Account,
    server: &str,
    to: &str,
    sats: Option<u64>,
    all: bool,
    sat_per_vb: f64,
) -> Result<Value, String> {
    let keys = account.keys()?;
    let mut wallet = wallet(&keys)?;
    let client = client(server)?;
    sync(&mut wallet, &client)?;

    let destination = Address::from_str(to)
        .map_err(|e| format!("address: {e}"))?
        .require_network(Network::Signet)
        .map_err(|_| "This address is for another network".to_string())?;
    if !(sat_per_vb.is_finite() && sat_per_vb >= 1.0 && sat_per_vb <= 5_000.0) {
        return Err("fee rate out of range".into());
    }
    let fee_rate = FeeRate::from_sat_per_kwu((sat_per_vb * 250.0).ceil() as u64);

    let mut signer = ShrincsSigner::new(keys.shrincs_secret.clone(), account.store()?);
    let inputs = wallet.list_unspent().count().max(1);
    let signature_size = signer
        .max_next_signature_size(inputs)
        .map_err(|e| e.to_string())?;

    let mut builder = wallet.build_tx();
    builder.fee_rate(fee_rate).shrincs_signature_size(signature_size);
    if all {
        builder.drain_wallet().drain_to(destination.script_pubkey());
    } else {
        let sats = sats.ok_or("no amount")?;
        builder.add_recipient(destination.script_pubkey(), Amount::from_sat(sats));
    }
    let mut psbt = builder.finish().map_err(|e| e.to_string())?;

    // Store, then sign: the signer records each counter before using it.
    let signed = p2mr::sign_pqc(&mut psbt, &mut signer, None, None)
        .map_err(|e| format!("signing: {e:?}"))?;
    if signed.is_empty() {
        return Err("no input of the payment is the account's".into());
    }
    let kinds: Vec<&str> = signed
        .iter()
        .map(|s| match s.shrincs {
            Some(SignatureKind::Stateless) => "stateless",
            Some(_) => "stateful",
            None => "other",
        })
        .collect();
    let signature_bytes: usize = signed.iter().map(|s| s.size).sum();

    let finalized = wallet
        .finalize_psbt(&mut psbt)
        .map_err(|e| e.to_string())?;
    if !finalized {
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
    let txid = tx.compute_txid().to_string();
    let vsize = tx.vsize();
    let store = account.store()?;
    Ok(json!({
        "txid": txid,
        "fee": fee,
        "vsize": vsize,
        "signatures": kinds,
        "signature_bytes": signature_bytes,
        "hex": bdk_wallet::bitcoin::consensus::encode::serialize_hex(&tx),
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
        Ok(Request::Sign { account, server, to, sats, all, sat_per_vb }) => {
            sign(&account, &server, &to, sats, all, sat_per_vb)
        }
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
