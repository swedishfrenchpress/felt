use std::ffi::{CStr, CString};
use std::os::raw::c_char;
use std::str::FromStr;
use std::sync::Arc;
use std::time::Instant;

use serde::Serialize;
use sha2::{Digest, Sha256};
use simplicityhl::ast::ElementsJetHinter;
use simplicityhl::elements::{
    bitcoin,
    confidential::{self, AssetBlindingFactor, Nonce, ValueBlindingFactor},
    encode::{deserialize, serialize},
    secp256k1_zkp::{Message, PublicKey, Secp256k1, SecretKey, XOnlyPublicKey},
    sighash::SighashCache,
    taproot::{LeafVersion, TaprootBuilder, TaprootSpendInfo},
    Address, AddressParams, AssetId, BlockHash, EcdsaSighashType, LockTime, OutPoint,
    RangeProofMessage, Script, Sequence, Transaction, TxIn, TxInWitness, TxOut, TxOutSecrets,
    TxOutWitness,
};
use simplicityhl::simplicity::{
    jet::elements::{ElementsEnv, ElementsUtxo},
    BitMachine, Cmr,
};
use simplicityhl::{Arguments, CompiledProgram, WitnessValues};

const TEMPLATE_SIMF: &str = include_str!("shrincs_template.simf");

const LIQUID_TESTNET_GENESIS: &str =
    "a771da8e52ee6ad581ed1e9a99825e5b3b7992225534eaa2ae23244fe26ab1c1";
const LIQUID_MAINNET_GENESIS: &str =
    "1466275836220db2944ca059a3a10ef6fd2ea684b0688d2c379296888a206003";
const LIQUID_TESTNET_LBTC: &str =
    "144c654344aa716d6f3abcc1ca90e5641e4e2a7f633bc09fe3baf64585819a49";
const LIQUID_MAINNET_LBTC: &str =
    "6f0279e9ed041c3d710a9f57d0c02928416460c4b722ae3457a11eec381c526d";

// SHRINCS_L parameters (aligned with shrincs-cpp and shrincs_template.simf)
const N: usize = 16;
const W: usize = 4;
const L: usize = 64;
const SWN: u32 = 140;
const HSF: u32 = 189;
const PAD_COUNT: usize = 700;

const ADRS_SF_WOTS_HASH: u32 = 0x00;
const ADRS_SF_WOTS_PK: u32 = 0x01;
const ADRS_SF_TREE: u32 = 0x02;
const ADRS_SF_WOTS_GRIND: u32 = 0x03;
const ADRS_SF_H_MSG: u32 = 0x04;
const ADRS_SF_WOTS_PRF: u32 = 0x05;
const ADRS_ROOT: u32 = 0x11;

#[derive(Clone, Copy)]
struct Adrs([u8; 32]);

impl Adrs {
    fn zero() -> Self {
        Self([0u8; 32])
    }

    fn set_type_and_clear(&mut self, adrs_type: u32) {
        self.0[16..20].copy_from_slice(&adrs_type.to_be_bytes());
        self.0[20..32].fill(0);
    }

    fn set_keypair(&mut self, kp: u32) {
        self.0[20..24].copy_from_slice(&kp.to_be_bytes());
    }

    fn set_chain(&mut self, chain: u32) {
        self.0[24..28].copy_from_slice(&chain.to_be_bytes());
    }

    fn set_hash(&mut self, hash: u32) {
        self.0[28..32].copy_from_slice(&hash.to_be_bytes());
    }

    fn set_tree_height(&mut self, height: u32) {
        self.0[24..28].copy_from_slice(&height.to_be_bytes());
    }

    fn set_tree_index(&mut self, idx: u32) {
        self.0[28..32].copy_from_slice(&idx.to_be_bytes());
    }
}

fn midstate_for(pk_seed: &[u8; N]) -> Sha256 {
    let mut h = Sha256::new();
    h.update(pk_seed);
    h.update([0u8; 48]);
    h
}

fn sha256_trunc16(h: Sha256) -> [u8; N] {
    let out = h.finalize();
    let mut res = [0u8; N];
    res.copy_from_slice(&out[..N]);
    res
}

fn base4_digits(digest16: &[u8; N]) -> [u8; L] {
    let mut out = [0u8; L];
    for (i, &b) in digest16.iter().enumerate() {
        out[i * 4] = (b >> 6) & 0x03;
        out[i * 4 + 1] = (b >> 4) & 0x03;
        out[i * 4 + 2] = (b >> 2) & 0x03;
        out[i * 4 + 3] = b & 0x03;
    }
    out
}

fn wots_chain(
    start_val: &[u8; N],
    start: u32,
    steps: u32,
    midstate: &Sha256,
    adrs: &mut Adrs,
) -> [u8; N] {
    let mut cur = *start_val;
    for i in start..(start + steps) {
        adrs.set_hash(i);
        let mut h = midstate.clone();
        h.update(adrs.0);
        h.update(cur);
        cur = sha256_trunc16(h);
    }
    cur
}

fn wots_pk_gen(sk_seed: &[u8; N], midstate: &Sha256, keypair: u32) -> [u8; N] {
    let mut adrs = Adrs::zero();
    let mut pk_elems = [[0u8; N]; L];
    for i in 0..L {
        adrs.set_type_and_clear(ADRS_SF_WOTS_PRF);
        adrs.set_keypair(keypair);
        adrs.set_chain(i as u32);
        let mut h = midstate.clone();
        h.update(adrs.0);
        h.update(sk_seed);
        let sk_i = sha256_trunc16(h);

        adrs.set_type_and_clear(ADRS_SF_WOTS_HASH);
        adrs.set_keypair(keypair);
        adrs.set_chain(i as u32);
        pk_elems[i] = wots_chain(&sk_i, 0, (W - 1) as u32, midstate, &mut adrs);
    }

    adrs.set_type_and_clear(ADRS_SF_WOTS_PK);
    adrs.set_keypair(keypair);
    let mut h = midstate.clone();
    h.update(adrs.0);
    for elem in &pk_elems {
        h.update(elem);
    }
    sha256_trunc16(h)
}

fn hash_tree_node(midstate: &Sha256, height: u32, left: &[u8; N], right: &[u8; N]) -> [u8; N] {
    let mut adrs = Adrs::zero();
    adrs.set_type_and_clear(ADRS_SF_TREE);
    adrs.set_tree_height(height);
    adrs.set_tree_index(0);
    let mut h = midstate.clone();
    h.update(adrs.0);
    h.update(left);
    h.update(right);
    sha256_trunc16(h)
}

struct ShrincsKey {
    sk_seed: [u8; N],
    sk_prf: [u8; N],
    pk_seed: [u8; N],
    sf_root: [u8; N],
    sl_root: [u8; N],
    pk_root: [u8; N],
    /// Precomputed WOTS public keys for keypairs `1..=(HSF + 1)` (`1..=190`).
    leaf_pks: Vec<[u8; N]>,
    /// Precomputed right-spine subtree roots `subtree[level]` for `level = 0..HSF`.
    subtrees: Vec<[u8; N]>,
}

impl ShrincsKey {
    fn from_seed(seed: &[u8; 48]) -> Self {
        let mut sk_seed = [0u8; N];
        let mut sk_prf = [0u8; N];
        let mut pk_seed = [0u8; N];
        sk_seed.copy_from_slice(&seed[0..16]);
        sk_prf.copy_from_slice(&seed[16..32]);
        pk_seed.copy_from_slice(&seed[32..48]);

        let midstate = midstate_for(&pk_seed);

        // Compute all 190 WOTS leaf public keys once (takes ~15 ms in release).
        let mut leaf_pks = Vec::with_capacity((HSF + 1) as usize);
        for kp in 1..=(HSF + 1) {
            leaf_pks.push(wots_pk_gen(&sk_seed, &midstate, kp));
        }

        // Bottom-up unbalanced XMSS treehash:
        // subtrees[level] = hash(leaf_pks[level], subtrees[level+1]) with height = HSF - level.
        let mut subtrees = vec![[0u8; N]; HSF as usize];
        let mut right = leaf_pks[HSF as usize]; // keypair HSF + 1
        for level in (0..HSF as usize).rev() {
            let left = leaf_pks[level]; // keypair level + 1
            let node = hash_tree_node(&midstate, HSF - level as u32, &left, &right);
            subtrees[level] = node;
            right = node;
        }
        let sf_root = subtrees[0];

        // Deterministic 16-byte stateless subtree root placeholder for stateful-path vault.
        let mut sl_h = Sha256::new();
        sl_h.update(b"felt-shrincs-sl-root-v1");
        sl_h.update(sk_seed);
        sl_h.update(pk_seed);
        let sl_root = sha256_trunc16(sl_h);

        let mut adrs = Adrs::zero();
        adrs.set_type_and_clear(ADRS_ROOT);
        let mut root_h = midstate.clone();
        root_h.update(adrs.0);
        root_h.update(sf_root);
        root_h.update(sl_root);
        let pk_root = sha256_trunc16(root_h);

        Self {
            sk_seed,
            sk_prf,
            pk_seed,
            sf_root,
            sl_root,
            pk_root,
            leaf_pks,
            subtrees,
        }
    }

    fn auth_path(&self, q: u32) -> Vec<[u8; N]> {
        let mut path = Vec::new();
        if q <= HSF {
            if q == HSF {
                path.push(self.leaf_pks[HSF as usize]);
            } else {
                path.push(self.subtrees[q as usize]);
            }
            for i in 1..q {
                path.push(self.leaf_pks[(q - i - 1) as usize]);
            }
        } else {
            for i in 0..HSF {
                path.push(self.leaf_pks[(HSF - i - 1) as usize]);
            }
        }
        path
    }

    fn sign_stateful(&self, q: u32, message: &[u8; 32]) -> Result<StatefulSig, String> {
        if q < 1 || q > HSF + 1 {
            return Err(format!("leaf index q={} out of range 1..={}", q, HSF + 1));
        }
        let midstate = midstate_for(&self.pk_seed);

        // Deterministic 32-byte randomizer r = SHA256(sk_prf || pk_seed || q || message)
        let mut r_h = Sha256::new();
        r_h.update(self.sk_prf);
        r_h.update(self.pk_seed);
        r_h.update(q.to_be_bytes());
        r_h.update(message);
        let r_out = r_h.finalize();
        let mut r = [0u8; 32];
        r.copy_from_slice(&r_out);

        // H_MSG
        let mut adrs = Adrs::zero();
        adrs.set_type_and_clear(ADRS_SF_H_MSG);
        let mut h_msg = midstate.clone();
        h_msg.update(adrs.0);
        h_msg.update(r);
        h_msg.update(self.pk_root);
        h_msg.update(message);
        let digest = sha256_trunc16(h_msg);

        // WOTS+C grind until sum(base_4(res)) == SWN (140)
        adrs.set_type_and_clear(ADRS_SF_WOTS_GRIND);
        adrs.set_keypair(q);
        let mut grind_base = midstate.clone();
        grind_base.update(adrs.0);
        grind_base.update(digest);

        let mut ctr: u32 = 0;
        let digits = loop {
            let mut h = grind_base.clone();
            h.update(ctr.to_be_bytes());
            let candidate = sha256_trunc16(h);
            let d = base4_digits(&candidate);
            let sum: u32 = d.iter().map(|&x| x as u32).sum();
            if sum == SWN {
                break d;
            }
            ctr = ctr
                .checked_add(1)
                .ok_or_else(|| "WOTS+C grind exhausted u32".to_string())?;
        };

        let mut wots_sig = [[0u8; N]; L];
        for i in 0..L {
            adrs.set_type_and_clear(ADRS_SF_WOTS_PRF);
            adrs.set_keypair(q);
            adrs.set_chain(i as u32);
            let mut h = midstate.clone();
            h.update(adrs.0);
            h.update(self.sk_seed);
            let sk_i = sha256_trunc16(h);

            adrs.set_type_and_clear(ADRS_SF_WOTS_HASH);
            adrs.set_keypair(q);
            adrs.set_chain(i as u32);
            wots_sig[i] = wots_chain(&sk_i, 0, digits[i] as u32, &midstate, &mut adrs);
        }

        Ok(StatefulSig {
            r,
            counter: ctr,
            wots_sig,
            auth_path: self.auth_path(q),
            q,
            root_part: self.sl_root,
            chain_steps: digits.to_vec(),
        })
    }
}

struct StatefulSig {
    r: [u8; 32],
    counter: u32,
    wots_sig: [[u8; N]; L],
    auth_path: Vec<[u8; N]>,
    q: u32,
    root_part: [u8; N],
    chain_steps: Vec<u8>,
}

impl StatefulSig {
    fn to_witness_values(&self) -> Result<WitnessValues, String> {
        let wots_list = self
            .wots_sig
            .iter()
            .map(|b| format!("0x{}", hex::encode(b)))
            .collect::<Vec<_>>()
            .join(", ");
        let auth_list = self
            .auth_path
            .iter()
            .map(|b| format!("0x{}", hex::encode(b)))
            .collect::<Vec<_>>()
            .join(", ");
        let pad_zeros = vec!["0"; PAD_COUNT].join(", ");

        let sig_val = format!(
            "(Left(((0x{}, {}, [{}]), list![{}], {})), 0x{})",
            hex::encode(self.r),
            self.counter,
            wots_list,
            auth_list,
            self.q,
            hex::encode(self.root_part),
        );
        let json = serde_json::json!({
            "SIG": {
                "type": "(Either<((u256, u32, [u128; 64]), List<u128, 512>, u32), ((u256, ([(u128, [u128; 22]); 4], [(u128, [u128; 22]); 1])), [((u256, u32, [u128; 64]), [u128; 12]); 2])>, u128)",
                "value": sig_val,
            },
            "PAD": {
                "type": format!("[u256; {}]", PAD_COUNT),
                "value": format!("[{}]", pad_zeros),
            }
        });
        let json_str = serde_json::to_string(&json).map_err(|e| e.to_string())?;
        serde_json::from_str(&json_str).map_err(|e| format!("WitnessValues parse: {}", e))
    }
}

fn nums_internal_key() -> XOnlyPublicKey {
    XOnlyPublicKey::from_slice(&[
        0x50, 0x92, 0x9b, 0x74, 0xc1, 0xa0, 0x49, 0x54,
        0xb7, 0x8b, 0x4b, 0x60, 0x35, 0xe9, 0x7a, 0x5e,
        0x07, 0x8a, 0x5a, 0x0f, 0x28, 0xec, 0x96, 0xd5,
        0x47, 0xbf, 0xee, 0x9a, 0xce, 0x80, 0x3a, 0xc0,
    ])
    .unwrap()
}

fn network_params(network: u8) -> (&'static AddressParams, &'static str, &'static str) {
    if network == 1 {
        (
            &AddressParams::LIQUID,
            LIQUID_MAINNET_GENESIS,
            LIQUID_MAINNET_LBTC,
        )
    } else {
        (
            &AddressParams::LIQUID_TESTNET,
            LIQUID_TESTNET_GENESIS,
            LIQUID_TESTNET_LBTC,
        )
    }
}

struct StagingKeys {
    spend_sk: SecretKey,
    spend_pk: bitcoin::PublicKey,
    blind_sk: SecretKey,
    blind_pk: PublicKey,
}

fn derive_staging_keys(seed: &[u8; 48]) -> Result<StagingKeys, String> {
    let secp = Secp256k1::new();
    let mut spend_h = Sha256::new();
    spend_h.update(b"felt-shrincs-staging-spend-v1");
    spend_h.update(seed);
    let spend_bytes: [u8; 32] = spend_h.finalize().into();
    let spend_sk = SecretKey::from_slice(&spend_bytes).map_err(|e| e.to_string())?;
    let spend_pk = bitcoin::PublicKey::new(PublicKey::from_secret_key(&secp, &spend_sk));

    let mut blind_h = Sha256::new();
    blind_h.update(b"felt-shrincs-staging-blind-v1");
    blind_h.update(seed);
    let blind_bytes: [u8; 32] = blind_h.finalize().into();
    let blind_sk = SecretKey::from_slice(&blind_bytes).map_err(|e| e.to_string())?;
    let blind_pk = PublicKey::from_secret_key(&secp, &blind_sk);

    Ok(StagingKeys {
        spend_sk,
        spend_pk,
        blind_sk,
        blind_pk,
    })
}

fn derive_change_keys(seed: &[u8; 48]) -> Result<StagingKeys, String> {
    let secp = Secp256k1::new();
    let mut spend_h = Sha256::new();
    spend_h.update(b"felt-shrincs-change-spend-v1");
    spend_h.update(seed);
    let spend_bytes: [u8; 32] = spend_h.finalize().into();
    let spend_sk = SecretKey::from_slice(&spend_bytes).map_err(|e| e.to_string())?;
    let spend_pk = bitcoin::PublicKey::new(PublicKey::from_secret_key(&secp, &spend_sk));

    let mut blind_h = Sha256::new();
    blind_h.update(b"felt-shrincs-change-blind-v1");
    blind_h.update(seed);
    let blind_bytes: [u8; 32] = blind_h.finalize().into();
    let blind_sk = SecretKey::from_slice(&blind_bytes).map_err(|e| e.to_string())?;
    let blind_pk = PublicKey::from_secret_key(&secp, &blind_sk);

    Ok(StagingKeys {
        spend_sk,
        spend_pk,
        blind_sk,
        blind_pk,
    })
}

fn staging_addresses(keys: &StagingKeys, params: &'static AddressParams) -> (Address, Address) {
    let conf = Address::p2wpkh(&keys.spend_pk, Some(keys.blind_pk), params);
    let unconf = Address::p2wpkh(&keys.spend_pk, None, params);
    (conf, unconf)
}

fn compile_for_key(key: &ShrincsKey) -> Result<CompiledProgram, String> {
    let src = TEMPLATE_SIMF
        .replace("__PK_SEED__", &format!("0x{}", hex::encode(key.pk_seed)))
        .replace("__PK_ROOT__", &format!("0x{}", hex::encode(key.pk_root)));
    CompiledProgram::new(src, Arguments::default(), false, Box::new(ElementsJetHinter))
}

fn taproot_info(cmr: Cmr, params: &'static AddressParams) -> (TaprootSpendInfo, Address) {
    let secp = Secp256k1::verification_only();
    let leaf_ver = LeafVersion::from_u8(0xbe).unwrap();
    let script = Script::from(cmr.as_ref().to_vec());
    let spend_info = TaprootBuilder::new()
        .add_leaf_with_ver(0, script, leaf_ver)
        .unwrap()
        .finalize(&secp, nums_internal_key())
        .unwrap();
    let addr = Address::p2tr(
        &secp,
        spend_info.internal_key(),
        spend_info.merkle_root(),
        None,
        params,
    );
    (spend_info, addr)
}

#[derive(Serialize)]
struct VaultInfoResponse {
    ok: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    error: Option<String>,
    pk_seed: String,
    pk_root: String,
    sf_root: String,
    sl_root: String,
    cmr: String,
    address: String,
    staging_address: String,
    staging_unconfidential_address: String,
}

#[derive(Serialize)]
struct SweepResponse {
    ok: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    error: Option<String>,
    txid: String,
    raw_hex: String,
    amount_in: u64,
    amount_out: u64,
    fee: u64,
    vsize: usize,
}

#[derive(Serialize)]
struct SpendResponse {
    ok: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    error: Option<String>,
    txid: String,
    raw_hex: String,
    vsize: usize,
    weight: usize,
    pruned_program_bytes: usize,
    witness_bytes: usize,
    cost_mwu: u64,
    signing_ms: u64,
    chain_steps: Vec<u8>,
}

fn vault_info_impl(seed: &[u8; 48], network: u8) -> Result<VaultInfoResponse, String> {
    let key = ShrincsKey::from_seed(seed);
    let prog = compile_for_key(&key)?;
    let cmr = prog.commit().cmr();
    let (params, _, _) = network_params(network);
    let (_, addr) = taproot_info(cmr, params);
    let staging_keys = derive_staging_keys(seed)?;
    let (staging_conf, staging_unconf) = staging_addresses(&staging_keys, params);
    Ok(VaultInfoResponse {
        ok: true,
        error: None,
        pk_seed: hex::encode(key.pk_seed),
        pk_root: hex::encode(key.pk_root),
        sf_root: hex::encode(key.sf_root),
        sl_root: hex::encode(key.sl_root),
        cmr: cmr.to_string(),
        address: addr.to_string(),
        staging_address: staging_conf.to_string(),
        staging_unconfidential_address: staging_unconf.to_string(),
    })
}

#[derive(Serialize)]
struct UnblindResponse {
    ok: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    error: Option<String>,
    value: u64,
    is_lbtc: bool,
    confidential: bool,
}

const CHANGE_BALANCER_SATS: u64 = 546;

/// Build a standard confidential output (`min_value = 1`) whose blinding factors close
/// the Elements Pedersen commitment equation (`sum(inputs) == sum(outputs)`).
/// Never uses `OP_RETURN` or `min_value = 0`, matching Liquid Mainnet functionary policy.
fn make_closing_confidential_output(
    secp: &Secp256k1<simplicityhl::elements::secp256k1_zkp::All>,
    lbtc: AssetId,
    amount: u64,
    script_pubkey: Script,
    blinding_pk: PublicKey,
    input_secrets: &[TxOutSecrets],
    other_outputs: &[(u64, AssetBlindingFactor, ValueBlindingFactor)],
) -> Result<TxOut, String> {
    if amount == 0 {
        return Err("confidential output amount must be > 0".to_string());
    }
    let mut rng = rand::thread_rng();
    let out_abf = AssetBlindingFactor::new(&mut rng);
    let (out_asset, surj_proof) = confidential::Asset::Explicit(lbtc)
        .blind(&mut rng, secp, out_abf, input_secrets)
        .map_err(|e| format!("closing asset blind: {:?}", e))?;
    let inp_tuples: Vec<(u64, AssetBlindingFactor, ValueBlindingFactor)> = input_secrets
        .iter()
        .map(|s| (s.value, s.asset_bf, s.value_bf))
        .collect();
    let out_vbf = ValueBlindingFactor::last(secp, amount, out_abf, &inp_tuples, other_outputs);
    let eph_sk = SecretKey::new(&mut rng);
    let msg = RangeProofMessage::new(lbtc, out_abf);
    let (out_value, nonce, rangeproof) = confidential::Value::Explicit(amount)
        .blind(secp, out_vbf, blinding_pk, eph_sk, &script_pubkey, &msg)
        .map_err(|e| format!("closing value blind: {:?}", e))?;

    Ok(TxOut {
        asset: out_asset,
        value: out_value,
        nonce,
        script_pubkey,
        witness: TxOutWitness {
            surjection_proof: surj_proof,
            rangeproof,
        },
    })
}

fn unblind_output_impl(
    seed: &[u8; 48],
    tx_hex: &str,
    vout: u32,
    network: u8,
) -> Result<UnblindResponse, String> {
    let secp = Secp256k1::new();
    let (_, _, lbtc_str) = network_params(network);
    let expected_lbtc = AssetId::from_str(lbtc_str).map_err(|e| e.to_string())?;
    let staging_keys = derive_staging_keys(seed)?;

    let tx_bytes = hex::decode(tx_hex.trim()).map_err(|e| e.to_string())?;
    let tx: Transaction = deserialize(&tx_bytes).map_err(|e| e.to_string())?;
    let out = tx
        .output
        .get(vout as usize)
        .ok_or_else(|| "vout out of range".to_string())?;

    if out.value.is_confidential() || out.asset.is_confidential() {
        let s = out
            .unblind(&secp, staging_keys.blind_sk)
            .map_err(|e| format!("failed to unblind output: {:?}", e))?;
        Ok(UnblindResponse {
            ok: true,
            error: None,
            value: s.value,
            is_lbtc: s.asset == expected_lbtc,
            confidential: true,
        })
    } else {
        let value = out
            .value
            .explicit()
            .ok_or_else(|| "missing explicit value".to_string())?;
        let asset = out
            .asset
            .explicit()
            .ok_or_else(|| "missing explicit asset".to_string())?;
        Ok(UnblindResponse {
            ok: true,
            error: None,
            value,
            is_lbtc: asset == expected_lbtc,
            confidential: false,
        })
    }
}

fn sweep_staging_impl(
    seed: &[u8; 48],
    funding_tx_hex: &str,
    vout: u32,
    fee_sats: u64,
    network: u8,
) -> Result<SweepResponse, String> {
    let secp = Secp256k1::new();
    let key = ShrincsKey::from_seed(seed);
    let prog = compile_for_key(&key)?;
    let cmr = prog.commit().cmr();
    let (params, _, lbtc_str) = network_params(network);
    let (_, vault_addr) = taproot_info(cmr, params);
    let staging_keys = derive_staging_keys(seed)?;
    let (_, staging_unconf) = staging_addresses(&staging_keys, params);
    let expected_lbtc = AssetId::from_str(lbtc_str).map_err(|e| e.to_string())?;

    let funding_bytes = hex::decode(funding_tx_hex.trim()).map_err(|e| e.to_string())?;
    let funding_tx: Transaction = deserialize(&funding_bytes).map_err(|e| e.to_string())?;
    let funding_txid = funding_tx.txid();
    let prev_out = funding_tx
        .output
        .get(vout as usize)
        .ok_or_else(|| "vout out of range".to_string())?
        .clone();
    if prev_out.script_pubkey != staging_unconf.script_pubkey() {
        return Err("funding output does not pay to this vault's staging address".to_string());
    }

    let (secrets, was_confidential) = if prev_out.value.is_confidential() || prev_out.asset.is_confidential() {
        let s = prev_out
            .unblind(&secp, staging_keys.blind_sk)
            .map_err(|e| format!("failed to unblind staging UTXO: {:?}", e))?;
        (s, true)
    } else {
        let value = prev_out
            .value
            .explicit()
            .ok_or_else(|| "missing explicit value".to_string())?;
        let asset = prev_out
            .asset
            .explicit()
            .ok_or_else(|| "missing explicit asset".to_string())?;
        (
            TxOutSecrets::new(
                asset,
                AssetBlindingFactor::zero(),
                value,
                ValueBlindingFactor::zero(),
            ),
            false,
        )
    };

    if secrets.asset != expected_lbtc {
        return Err("staging UTXO is not L-BTC".to_string());
    }
    if secrets.value <= fee_sats {
        return Err("staging UTXO does not cover sweep fee".to_string());
    }
    let amount_out = secrets.value - fee_sats;

    // When funded confidentially, lock into our SHRINCS Simplicity Taproot vault as a
    // standard confidential `v1_p2tr` output (1 confidential in -> 1 confidential out + fee,
    // zero OP_RETURN, zero extra change output).
    let vault_out = if was_confidential {
        make_closing_confidential_output(
            &secp,
            expected_lbtc,
            amount_out,
            vault_addr.script_pubkey(),
            staging_keys.blind_pk,
            &[secrets],
            &[(fee_sats, AssetBlindingFactor::zero(), ValueBlindingFactor::zero())],
        )?
    } else {
        TxOut {
            asset: confidential::Asset::Explicit(expected_lbtc),
            value: confidential::Value::Explicit(amount_out),
            nonce: Nonce::Null,
            script_pubkey: vault_addr.script_pubkey(),
            witness: TxOutWitness::default(),
        }
    };
    let outputs = vec![vault_out, TxOut::new_fee(fee_sats, expected_lbtc)];

    let mut tx = Transaction {
        version: 2,
        lock_time: LockTime::ZERO,
        input: vec![TxIn {
            previous_output: OutPoint::new(funding_txid, vout),
            is_pegin: false,
            script_sig: Script::new(),
            sequence: Sequence::ENABLE_RBF_NO_LOCKTIME,
            asset_issuance: Default::default(),
            witness: TxInWitness::default(),
        }],
        output: outputs,
    };

    // Standard P2WPKH SegWit v0 script code: OP_DUP OP_HASH160 <pubkey_hash> OP_EQUALVERIFY OP_CHECKSIG
    let pkh = staging_keys.spend_pk.pubkey_hash();
    let script_code = Script::new_p2pkh(&pkh);
    let sighash = SighashCache::new(&tx).segwitv0_sighash(
        0,
        &script_code,
        prev_out.value,
        EcdsaSighashType::All,
    );
    let msg = Message::from_digest_slice(sighash.as_byte_array()).map_err(|e| e.to_string())?;
    let ecdsa_sig = secp.sign_ecdsa(&msg, &staging_keys.spend_sk);
    let mut sig_bytes = ecdsa_sig.serialize_der().to_vec();
    sig_bytes.push(EcdsaSighashType::All as u8);
    tx.input[0].witness.script_witness = vec![sig_bytes, staging_keys.spend_pk.to_bytes()].into();

    let raw = serialize(&tx);
    Ok(SweepResponse {
        ok: true,
        error: None,
        txid: tx.txid().to_string(),
        raw_hex: hex::encode(&raw),
        amount_in: secrets.value,
        amount_out,
        fee: fee_sats,
        vsize: tx.vsize(),
    })
}

fn vault_spend_impl(
    seed: &[u8; 48],
    q: u32,
    funding_tx_hex: &str,
    vout: u32,
    dest_addr_str: &str,
    fee_sats: u64,
    network: u8,
) -> Result<SpendResponse, String> {
    let start = Instant::now();
    let secp = Secp256k1::new();
    let key = ShrincsKey::from_seed(seed);
    let prog = compile_for_key(&key)?;
    let cmr = prog.commit().cmr();
    let (params, genesis_str, _) = network_params(network);
    let (spend_info, vault_addr) = taproot_info(cmr, params);
    let staging_keys = derive_staging_keys(seed)?;
    let leaf_ver = LeafVersion::from_u8(0xbe).unwrap();
    let script = Script::from(cmr.as_ref().to_vec());
    let control_block = spend_info
        .control_block(&(script, leaf_ver))
        .ok_or_else(|| "missing control block".to_string())?;

    let funding_bytes = hex::decode(funding_tx_hex.trim()).map_err(|e| e.to_string())?;
    let funding_tx: Transaction = deserialize(&funding_bytes).map_err(|e| e.to_string())?;
    let funding_txid = funding_tx.txid();
    let prev_out = funding_tx
        .output
        .get(vout as usize)
        .ok_or_else(|| "vout out of range".to_string())?
        .clone();
    if prev_out.script_pubkey != vault_addr.script_pubkey() {
        return Err("funding output does not pay to this SHRINCS vault".to_string());
    }
    let (inp_secret, input_was_confidential) =
        if prev_out.value.is_confidential() || prev_out.asset.is_confidential() {
            let s = prev_out
                .unblind(&secp, staging_keys.blind_sk)
                .map_err(|e| format!("failed to unblind vault UTXO: {:?}", e))?;
            (s, true)
        } else {
            let amount = prev_out
                .value
                .explicit()
                .ok_or_else(|| "funding output must have explicit value".to_string())?;
            let explicit_asset = prev_out
                .asset
                .explicit()
                .ok_or_else(|| "funding output must have explicit asset".to_string())?;
            (
                TxOutSecrets::new(
                    explicit_asset,
                    AssetBlindingFactor::zero(),
                    amount,
                    ValueBlindingFactor::zero(),
                ),
                false,
            )
        };
    let amount = inp_secret.value;
    let explicit_asset = inp_secret.asset;
    if amount <= fee_sats {
        return Err("funding amount does not cover fee".to_string());
    }
    let dest_addr = Address::from_str(dest_addr_str.trim()).map_err(|e| e.to_string())?;
    let send_amount = amount - fee_sats;

    // Confidential vault -> confidential destination (normal Liquid Mainnet SideSwap flow):
    // 1 confidential input -> 1 confidential output + explicit fee (zero OP_RETURN, zero change).
    // Mixed explicit/confidential flows balance with a standard 546-sat confidential P2WPKH change
    // output (`min_value = 1`) — never an OP_RETURN balancer.
    let outputs = match (input_was_confidential, dest_addr.blinding_pubkey) {
        (true, Some(dest_blind_pk)) => {
            let out0 = make_closing_confidential_output(
                &secp,
                explicit_asset,
                send_amount,
                dest_addr.script_pubkey(),
                dest_blind_pk,
                &[inp_secret],
                &[(fee_sats, AssetBlindingFactor::zero(), ValueBlindingFactor::zero())],
            )?;
            vec![out0, TxOut::new_fee(fee_sats, explicit_asset)]
        }
        (false, Some(dest_blind_pk)) => {
            if send_amount <= CHANGE_BALANCER_SATS {
                return Err("funding amount too small for confidential change output".to_string());
            }
            let dest_amount = send_amount - CHANGE_BALANCER_SATS;
            let mut rng = rand::thread_rng();
            let abf0 = AssetBlindingFactor::new(&mut rng);
            let vbf0 = ValueBlindingFactor::new(&mut rng);
            let (out0_asset, out0_surj) = confidential::Asset::Explicit(explicit_asset)
                .blind(&mut rng, &secp, abf0, &[inp_secret])
                .map_err(|e| format!("dest asset blind: {:?}", e))?;
            let eph_sk0 = SecretKey::new(&mut rng);
            let msg0 = RangeProofMessage::new(explicit_asset, abf0);
            let (out0_value, out0_nonce, out0_rp) = confidential::Value::Explicit(dest_amount)
                .blind(
                    &secp,
                    vbf0,
                    dest_blind_pk,
                    eph_sk0,
                    &dest_addr.script_pubkey(),
                    &msg0,
                )
                .map_err(|e| format!("dest value blind: {:?}", e))?;
            let out0 = TxOut {
                asset: out0_asset,
                value: out0_value,
                nonce: out0_nonce,
                script_pubkey: dest_addr.script_pubkey(),
                witness: TxOutWitness {
                    surjection_proof: out0_surj,
                    rangeproof: out0_rp,
                },
            };
            let change_keys = derive_change_keys(seed)?;
            let (_, change_unconf) = staging_addresses(&change_keys, params);
            let change_out = make_closing_confidential_output(
                &secp,
                explicit_asset,
                CHANGE_BALANCER_SATS,
                change_unconf.script_pubkey(),
                change_keys.blind_pk,
                &[inp_secret],
                &[
                    (dest_amount, abf0, vbf0),
                    (fee_sats, AssetBlindingFactor::zero(), ValueBlindingFactor::zero()),
                ],
            )?;
            vec![out0, change_out, TxOut::new_fee(fee_sats, explicit_asset)]
        }
        (true, None) => {
            if send_amount <= CHANGE_BALANCER_SATS {
                return Err("funding amount too small for confidential change output".to_string());
            }
            let dest_amount = send_amount - CHANGE_BALANCER_SATS;
            let out0 = TxOut {
                asset: confidential::Asset::Explicit(explicit_asset),
                value: confidential::Value::Explicit(dest_amount),
                nonce: Nonce::Null,
                script_pubkey: dest_addr.script_pubkey(),
                witness: TxOutWitness::default(),
            };
            let change_keys = derive_change_keys(seed)?;
            let (_, change_unconf) = staging_addresses(&change_keys, params);
            let change_out = make_closing_confidential_output(
                &secp,
                explicit_asset,
                CHANGE_BALANCER_SATS,
                change_unconf.script_pubkey(),
                change_keys.blind_pk,
                &[inp_secret],
                &[
                    (dest_amount, AssetBlindingFactor::zero(), ValueBlindingFactor::zero()),
                    (fee_sats, AssetBlindingFactor::zero(), ValueBlindingFactor::zero()),
                ],
            )?;
            vec![out0, change_out, TxOut::new_fee(fee_sats, explicit_asset)]
        }
        (false, None) => {
            vec![
                TxOut {
                    asset: confidential::Asset::Explicit(explicit_asset),
                    value: confidential::Value::Explicit(send_amount),
                    nonce: Nonce::Null,
                    script_pubkey: dest_addr.script_pubkey(),
                    witness: TxOutWitness::default(),
                },
                TxOut::new_fee(fee_sats, explicit_asset),
            ]
        }
    };

    let mut tx = Transaction {
        version: 2,
        lock_time: LockTime::ZERO,
        input: vec![TxIn {
            previous_output: OutPoint::new(funding_txid, vout),
            is_pegin: false,
            script_sig: Script::new(),
            sequence: Sequence::ENABLE_RBF_NO_LOCKTIME,
            asset_issuance: Default::default(),
            witness: TxInWitness::default(),
        }],
        output: outputs,
    };

    let utxos = vec![ElementsUtxo {
        script_pubkey: prev_out.script_pubkey.clone(),
        asset: prev_out.asset,
        value: prev_out.value,
    }];
    let genesis_hash = BlockHash::from_str(genesis_str).map_err(|e| e.to_string())?;
    let env = ElementsEnv::new(
        Arc::new(tx.clone()),
        utxos,
        0,
        cmr,
        control_block.clone(),
        None,
        genesis_hash,
    );
    let sighash = env.c_tx_env().sighash_all();
    let msg: [u8; 32] = *sighash.as_ref();

    let sign_start = Instant::now();
    let sig = key.sign_stateful(q, &msg)?;
    let signing_ms = sign_start.elapsed().as_millis() as u64;

    let wit_vals = sig.to_witness_values()?;
    let satisfied = prog.satisfy_with_env(wit_vals, Some(&env))?;
    let redeem = satisfied.redeem();
    let (prog_bytes, wit_bytes) = redeem.to_vec_with_witness();
    let stack = vec![
        wit_bytes.clone(),
        prog_bytes.clone(),
        cmr.as_ref().to_vec(),
        control_block.serialize(),
    ];

    if let Some(annex) = redeem.bounds().cost.get_padding(&stack) {
        return Err(format!(
            "budget shortfall: would require {} B annex",
            annex.len()
        ));
    }

    // Verify 100% locally on the Simplicity BitMachine before returning.
    let mut mac = BitMachine::for_program(redeem).map_err(|e| format!("BitMachine init: {}", e))?;
    mac.exec(redeem, &env)
        .map_err(|e| format!("BitMachine exec failed: {}", e))?;

    tx.input[0].witness.script_witness = stack.into();
    let raw = serialize(&tx);
    let _total_ms = start.elapsed().as_millis();

    Ok(SpendResponse {
        ok: true,
        error: None,
        txid: tx.txid().to_string(),
        raw_hex: hex::encode(&raw),
        vsize: tx.vsize(),
        weight: tx.weight(),
        pruned_program_bytes: prog_bytes.len(),
        witness_bytes: wit_bytes.len(),
        cost_mwu: redeem.bounds().cost.to_string().parse::<u64>().unwrap_or(0),
        signing_ms,
        chain_steps: sig.chain_steps,
    })
}

fn to_c_string(json: String) -> *mut c_char {
    CString::new(json).unwrap_or_else(|_| CString::new("{\"ok\":false}").unwrap()).into_raw()
}

#[no_mangle]
pub unsafe extern "C" fn shrincs_vault_info(seed_48: *const u8, network: u8) -> *mut c_char {
    if seed_48.is_null() {
        return to_c_string(r#"{"ok":false,"error":"null seed"}"#.to_string());
    }
    let slice = std::slice::from_raw_parts(seed_48, 48);
    let mut seed = [0u8; 48];
    seed.copy_from_slice(slice);
    match vault_info_impl(&seed, network) {
        Ok(resp) => to_c_string(serde_json::to_string(&resp).unwrap()),
        Err(e) => to_c_string(serde_json::json!({"ok": false, "error": e}).to_string()),
    }
}

#[no_mangle]
pub unsafe extern "C" fn shrincs_vault_spend(
    seed_48: *const u8,
    q: u32,
    funding_tx_hex: *const c_char,
    vout: u32,
    dest_addr: *const c_char,
    fee_sats: u64,
    network: u8,
) -> *mut c_char {
    if seed_48.is_null() || funding_tx_hex.is_null() || dest_addr.is_null() {
        return to_c_string(r#"{"ok":false,"error":"null pointer"}"#.to_string());
    }
    let slice = std::slice::from_raw_parts(seed_48, 48);
    let mut seed = [0u8; 48];
    seed.copy_from_slice(slice);
    let funding_str = match CStr::from_ptr(funding_tx_hex).to_str() {
        Ok(s) => s,
        Err(_) => return to_c_string(r#"{"ok":false,"error":"invalid funding hex utf8"}"#.to_string()),
    };
    let dest_str = match CStr::from_ptr(dest_addr).to_str() {
        Ok(s) => s,
        Err(_) => return to_c_string(r#"{"ok":false,"error":"invalid dest addr utf8"}"#.to_string()),
    };
    match vault_spend_impl(&seed, q, funding_str, vout, dest_str, fee_sats, network) {
        Ok(resp) => to_c_string(serde_json::to_string(&resp).unwrap()),
        Err(e) => to_c_string(serde_json::json!({"ok": false, "error": e}).to_string()),
    }
}

#[no_mangle]
pub unsafe extern "C" fn shrincs_sweep_staging(
    seed_48: *const u8,
    funding_tx_hex: *const c_char,
    vout: u32,
    fee_sats: u64,
    network: u8,
) -> *mut c_char {
    if seed_48.is_null() || funding_tx_hex.is_null() {
        return to_c_string(r#"{"ok":false,"error":"null pointer"}"#.to_string());
    }
    let slice = std::slice::from_raw_parts(seed_48, 48);
    let mut seed = [0u8; 48];
    seed.copy_from_slice(slice);
    let funding_str = match CStr::from_ptr(funding_tx_hex).to_str() {
        Ok(s) => s,
        Err(_) => return to_c_string(r#"{"ok":false,"error":"invalid funding hex utf8"}"#.to_string()),
    };
    match sweep_staging_impl(&seed, funding_str, vout, fee_sats, network) {
        Ok(resp) => to_c_string(serde_json::to_string(&resp).unwrap()),
        Err(e) => to_c_string(serde_json::json!({"ok": false, "error": e}).to_string()),
    }
}

#[no_mangle]
pub unsafe extern "C" fn shrincs_unblind_output(
    seed_48: *const u8,
    tx_hex: *const c_char,
    vout: u32,
    network: u8,
) -> *mut c_char {
    if seed_48.is_null() || tx_hex.is_null() {
        return to_c_string(r#"{"ok":false,"error":"null pointer"}"#.to_string());
    }
    let slice = std::slice::from_raw_parts(seed_48, 48);
    let mut seed = [0u8; 48];
    seed.copy_from_slice(slice);
    let hex_str = match CStr::from_ptr(tx_hex).to_str() {
        Ok(s) => s,
        Err(_) => return to_c_string(r#"{"ok":false,"error":"invalid tx hex utf8"}"#.to_string()),
    };
    match unblind_output_impl(&seed, hex_str, vout, network) {
        Ok(resp) => to_c_string(serde_json::to_string(&resp).unwrap()),
        Err(e) => to_c_string(serde_json::json!({"ok": false, "error": e}).to_string()),
    }
}

#[no_mangle]
pub unsafe extern "C" fn shrincs_free_string(ptr: *mut c_char) {
    if !ptr.is_null() {
        let _ = CString::from_raw(ptr);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn pure_rust_shrincs_passes_simplicity_bitmachine() {
        let mut seed = [0u8; 48];
        for (i, b) in seed.iter_mut().enumerate() {
            *b = i as u8;
        }
        let info = vault_info_impl(&seed, 0).expect("vault_info");
        assert!(info.address.starts_with("tex1p"));

        // Build a synthetic funding tx paying 100,000 sat L-BTC to our vault address
        let vault_addr = Address::from_str(&info.address).unwrap();
        let lbtc_asset = simplicityhl::elements::AssetId::from_str(
            "144c654344aa716d6f3abcc1ca90e5641e4e2a7f633bc09fe3baf64585819a49",
        )
        .unwrap();
        let funding_tx = Transaction {
            version: 2,
            lock_time: LockTime::ZERO,
            input: vec![],
            output: vec![TxOut {
                asset: confidential::Asset::Explicit(lbtc_asset),
                value: confidential::Value::Explicit(100_000),
                nonce: confidential::Nonce::Null,
                script_pubkey: vault_addr.script_pubkey(),
                witness: TxOutWitness::default(),
            }],
        };
        let funding_hex = hex::encode(serialize(&funding_tx));
        let dest = "tlq1qq2tmze58e74rl0tw9cx23j47zxk0ddas95gdy0j2wzkcuejxwj8yypv93ju8yay2s3r4y6fwpuw0l322965qvse6u6zdd5mf5";

        let spend = vault_spend_impl(&seed, 1, &funding_hex, 0, dest, 5_000, 0).expect("spend");
        assert!(spend.ok);
        assert_eq!(spend.chain_steps.len(), 64);
        assert_eq!(spend.chain_steps.iter().map(|&x| x as u32).sum::<u32>(), SWN);
        println!(
            "PURE RUST SHRINCS PASSED BITMACHINE! addr={} vsize={} sign_ms={} cost_mwu={}",
            info.address, spend.vsize, spend.signing_ms, spend.cost_mwu
        );
    }

    #[test]
    fn pure_rust_shrincs_mainnet_passes_simplicity_bitmachine() {
        let mut seed = [0u8; 48];
        for (i, b) in seed.iter_mut().enumerate() {
            *b = (i as u8).wrapping_mul(7).wrapping_add(3);
        }
        let info = vault_info_impl(&seed, 1).expect("mainnet vault_info");
        assert!(info.address.starts_with("ex1p"), "got {}", info.address);

        let vault_addr = Address::from_str(&info.address).unwrap();
        // Liquid Mainnet policy asset (L-BTC)
        let lbtc_asset = simplicityhl::elements::AssetId::from_str(
            "6f0279e9ed041c3d710a9f57d0c02928416460c4b722ae3457a11eec381c526d",
        )
        .unwrap();
        let funding_tx = Transaction {
            version: 2,
            lock_time: LockTime::ZERO,
            input: vec![],
            output: vec![TxOut {
                asset: confidential::Asset::Explicit(lbtc_asset),
                value: confidential::Value::Explicit(30_000),
                nonce: confidential::Nonce::Null,
                script_pubkey: vault_addr.script_pubkey(),
                witness: TxOutWitness::default(),
            }],
        };
        let funding_hex = hex::encode(serialize(&funding_tx));
        // Real Liquid Mainnet confidential SideSwap peg_addr format
        let dest = "lq1qq2panjsnlxrcxnjhzp657wd58ej99afa3vwy0xxhc96gx6chgrsr0fll5zdvagk9058ue0ry72jwsxq9jwj6szkpm02dgjgz9";

        let spend = vault_spend_impl(&seed, 1, &funding_hex, 0, dest, 1_500, 1).expect("mainnet spend");
        assert!(spend.ok);
        assert_eq!(spend.chain_steps.len(), 64);
        assert_eq!(spend.chain_steps.iter().map(|&x| x as u32).sum::<u32>(), SWN);
        println!(
            "MAINNET SHRINCS PASSED BITMACHINE! addr={} staging={} vsize={} sign_ms={} cost_mwu={}",
            info.address, info.staging_address, spend.vsize, spend.signing_ms, spend.cost_mwu
        );
        assert!(info.staging_address.starts_with("lq1q"), "got {}", info.staging_address);
        assert!(info.staging_unconfidential_address.starts_with("ex1q"));

        // Also test full confidential staging -> confidential vault -> confidential destination round-trip:
        // 1) Spend explicit vault UTXO -> our own confidential staging address (produces a real confidential UTXO)
        let to_staging = vault_spend_impl(&seed, 2, &funding_hex, 0, &info.staging_address, 1_500, 1)
            .expect("spend to confidential staging");
        assert!(to_staging.ok);
        // 2) Sweep that confidential UTXO from lq1q... -> confidential v1_p2tr SHRINCS vault!
        let sweep = sweep_staging_impl(&seed, &to_staging.raw_hex, 0, 300, 1)
            .expect("sweep confidential staging");
        assert!(sweep.ok);
        let expected_staged = 30_000 - 1_500 - CHANGE_BALANCER_SATS;
        assert_eq!(sweep.amount_in, expected_staged);
        assert_eq!(sweep.amount_out, expected_staged - 300);

        // Verify sweep has ONLY 2 outputs (confidential v1_p2tr + fee) and zero OP_RETURN!
        let sweep_tx: Transaction = deserialize(&hex::decode(&sweep.raw_hex).unwrap()).unwrap();
        assert_eq!(sweep_tx.output.len(), 2);
        assert!(sweep_tx.output[0].value.is_confidential());
        assert!(sweep_tx.output[0].asset.is_confidential());
        assert!(!sweep_tx.output[0].script_pubkey.is_op_return());

        // Verify shrincs_unblind_output recovers the exact vault amount
        let unblinded = unblind_output_impl(&seed, &sweep.raw_hex, 0, 1).expect("unblind vault");
        assert!(unblinded.ok);
        assert!(unblinded.is_lbtc);
        assert!(unblinded.confidential);
        assert_eq!(unblinded.value, sweep.amount_out);

        // 3) Spend the CONFIDENTIAL v1_p2tr SHRINCS vault UTXO -> confidential SideSwap destination!
        let conf_spend = vault_spend_impl(&seed, 3, &sweep.raw_hex, 0, dest, 1_500, 1)
            .expect("spend confidential vault to confidential dest");
        assert!(conf_spend.ok);
        let conf_spend_tx: Transaction = deserialize(&hex::decode(&conf_spend.raw_hex).unwrap()).unwrap();
        assert_eq!(conf_spend_tx.output.len(), 2);
        assert!(conf_spend_tx.output[0].value.is_confidential());
        assert!(conf_spend_tx.output[0].asset.is_confidential());
        assert!(!conf_spend_tx.output[0].script_pubkey.is_op_return());
        println!(
            "CONFIDENTIAL VAULT ROUND-TRIP PASSED! sweep_out={} conf_spend_vsize={} sign_ms={}",
            sweep.amount_out, conf_spend.vsize, conf_spend.signing_ms
        );
    }
}
