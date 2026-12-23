//! The rules of Hashstone, which SHRINCSnet has run since its restart on
//! 2026-12-23, as far as felt uses them: a Pay-to-Merkle-Root output (BIP 360)
//! whose tree is one leaf of version 0xc2 (bip-tapscript-c2), the script
//! `<SHRINCS key> OP_CHECKSIG`. A leaf runs at every depth of the tree, so a
//! tree of one leaf is locked like any other.
//!
//! SHRINCSnet's fork of BDK still follows the network's earlier rules, which
//! must not be used on the new chain, so its own P2MR descriptors, signers
//! and checks are not used here.

use bdk_wallet::bitcoin::hashes::{Hash, HashEngine};
use bdk_wallet::bitcoin::sighash::{Prevouts, SighashCache};
use bdk_wallet::bitcoin::taproot::{LeafVersion, TapLeafHash};
use bdk_wallet::bitcoin::{ScriptBuf, TapSighash, TapSighashType, Transaction, TxOut, Witness};
use bdk_wallet::shrincs::scheme::{self, FXMSS_HEIGHT};
use bdk_wallet::shrincs::{PublicKey, SecretKey, SignatureKind, Structure, PUBLIC_KEY_SIZE};

const LEAF_VERSION: u8 = 0xc2;
/// The first byte of a P2MR control block: the leaf version, its low bit set.
const CONTROL_BYTE: u8 = LEAF_VERSION | 1;
/// `key_version` in the signature message, for a 48-byte (SHRINCS) key.
const KEY_VERSION: u8 = 0x03;
const CONTEXT: &[u8] = b"bitcoin/tapscript";
const OP_CHECKSIG: u8 = 0xac;
const OP_2: u8 = 0x52;

/// `<SHRINCS key> OP_CHECKSIG`.
pub fn leaf_script(key: &PublicKey) -> ScriptBuf {
    let mut script = Vec::with_capacity(PUBLIC_KEY_SIZE + 2);
    script.push(PUBLIC_KEY_SIZE as u8);
    script.extend_from_slice(key.as_bytes());
    script.push(OP_CHECKSIG);
    ScriptBuf::from_bytes(script)
}

fn leaf_hash(key: &PublicKey) -> TapLeafHash {
    let version = LeafVersion::from_consensus(LEAF_VERSION).expect("0xc2 is a leaf version");
    TapLeafHash::from_script(&leaf_script(key), version)
}

/// `OP_2 <Merkle root>`. The root of a one-leaf tree is the leaf's hash.
pub fn script_pubkey(key: &PublicKey) -> ScriptBuf {
    let mut script = vec![OP_2, 32];
    script.extend_from_slice(leaf_hash(key).as_byte_array());
    ScriptBuf::from_bytes(script)
}

/// How many bytes longer the library writes a stateful signature than BIP 363
/// allows. Both write the leaf's index in as many bytes as its depth needs,
/// but the BIP stops at 4 (32 bits) and the library at 8. The index is hashed
/// at a fixed width by both, so only the encoding differs.
fn surplus(indicator: u8) -> usize {
    let depth = (FXMSS_HEIGHT - indicator) as usize;
    depth.min(64).div_ceil(8) - depth.min(32).div_ceil(8)
}

/// Where the index starts in a stateful signature: after the indicator byte
/// and the 16-byte randomizer.
const INDEX_AT: usize = 17;

/// The library's encoding of a signature to BIP 363's. `None` when the index
/// does not fit, which felt's tree (indexes 0 and 1) never reaches.
fn to_bip363(mut signature: Vec<u8>) -> Option<Vec<u8>> {
    let extra = INDEX_AT..INDEX_AT + surplus(*signature.first()?);
    if signature.get(extra.clone())?.iter().any(|b| *b != 0) {
        return None;
    }
    signature.drain(extra);
    Some(signature)
}

/// BIP 363's encoding to the library's, to read or check it there.
fn from_bip363(signature: &[u8]) -> Option<Vec<u8>> {
    let extra = surplus(*signature.first()?);
    if signature.len() < INDEX_AT {
        return None;
    }
    let mut out = signature[..INDEX_AT].to_vec();
    out.resize(INDEX_AT + extra, 0);
    out.extend_from_slice(&signature[INDEX_AT..]);
    Some(out)
}

/// The size of the signature made with `counter`, or without one.
pub fn signature_size(structure: Structure, counter: Option<u64>) -> usize {
    let size = structure.signature_size(counter);
    match counter.and_then(|c| structure.leaf_position(c)) {
        Some((_, leaf_height)) => size - surplus(leaf_height),
        None => size,
    }
}

/// Splits a witness element into the signature and its sighash type, and says
/// what kind of signature it is, from its header and length.
fn parse(element: &[u8]) -> Option<(Vec<u8>, SignatureKind, TapSighashType)> {
    let read = |signature: &[u8]| {
        let signature = from_bip363(signature)?;
        let kind = scheme::signature_kind(&signature)?;
        Some((signature, kind))
    };
    if let Some((signature, kind)) = read(element) {
        return Some((signature, kind, TapSighashType::Default));
    }
    let (last, rest) = element.split_last()?;
    let sighash_type = TapSighashType::from_consensus_u8(*last).ok()?;
    if sighash_type == TapSighashType::Default {
        return None;
    }
    let (signature, kind) = read(rest)?;
    Some((signature, kind, sighash_type))
}

/// The kind of signature a witness carries, when it spends a leaf such as
/// felt's: signature, `<48-byte key> OP_CHECKSIG`, control block.
pub fn spend_kind(witness: &Witness) -> Option<SignatureKind> {
    let items: Vec<&[u8]> = witness.iter().collect();
    let [signature, script, control] = items[..] else { return None };
    let ours = control.first() == Some(&CONTROL_BYTE)
        && script.len() == PUBLIC_KEY_SIZE + 2
        && script[0] as usize == PUBLIC_KEY_SIZE
        && script[PUBLIC_KEY_SIZE + 1] == OP_CHECKSIG;
    if !ours {
        return None;
    }
    parse(signature).map(|(_, kind, _)| kind)
}

/// BIP 342's signature message, with the leaf's version in its hash and the
/// SHRINCS key version in place of zero.
fn sighash(
    tx: &Transaction,
    index: usize,
    prevouts: &[TxOut],
    key: &PublicKey,
    sighash_type: TapSighashType,
) -> Result<TapSighash, String> {
    let mut message = Vec::with_capacity(256);
    SighashCache::new(tx)
        .taproot_encode_signing_data_to(
            &mut message,
            index,
            &Prevouts::All(prevouts),
            None,
            Some((leaf_hash(key), 0xffff_ffff)),
            sighash_type,
        )
        .map_err(|e| format!("signature message: {e}"))?;
    // It ends with the leaf's hash (32), key_version (1) and the code
    // separator's position (4).
    let at = message.len() - 5;
    debug_assert_eq!(message[at], 0);
    message[at] = KEY_VERSION;
    let mut engine = TapSighash::engine();
    engine.input(&message);
    Ok(TapSighash::from_engine(engine))
}

/// The weight of an input spending felt's address with a signature of `size`
/// bytes: outpoint, empty script and sequence, then the witness.
pub fn input_weight(size: usize) -> u64 {
    let length = |n: usize| if n < 0xfd { 1 } else { 3 };
    let script = PUBLIC_KEY_SIZE + 2;
    let witness = 1 + length(size) + size + 1 + script + 1 + 1;
    (4 * (36 + 1 + 4) + witness) as u64
}

/// Signs input `index`. `counter` must already be recorded as used.
pub fn sign(
    tx: &Transaction,
    index: usize,
    prevouts: &[TxOut],
    secret: &SecretKey,
    counter: Option<u64>,
) -> Result<Witness, String> {
    let key = secret.public_key();
    let message = sighash(tx, index, prevouts, &key, TapSighashType::Default)?;
    let signature = scheme::sign(message.as_byte_array(), CONTEXT, secret, counter, None)
        .map_err(|e| format!("signing: {e}"))?;
    let signature = to_bip363(signature).ok_or("signing: the leaf's index does not fit")?;
    Ok(Witness::from_slice(&[signature, leaf_script(&key).into_bytes(), vec![CONTROL_BYTE]]))
}

/// Checks input `index` against the network's rules, from its witness alone,
/// and says what kind of signature it carries.
pub fn verify(
    tx: &Transaction,
    index: usize,
    prevouts: &[TxOut],
    key: &PublicKey,
) -> Result<SignatureKind, String> {
    let items: Vec<&[u8]> = tx.input[index].witness.iter().collect();
    let [element, script, control] = items[..] else {
        return Err("verify: not a spend of one leaf".into());
    };
    if control != [CONTROL_BYTE] || script != leaf_script(key).as_bytes() {
        return Err("verify: not the wallet's leaf".into());
    }
    if prevouts[index].script_pubkey != script_pubkey(key) {
        return Err("verify: not the wallet's coin".into());
    }
    let (signature, kind, sighash_type) = parse(element).ok_or("verify: not a SHRINCS signature")?;
    let message = sighash(tx, index, prevouts, key, sighash_type)?;
    if !scheme::verify(message.as_byte_array(), &signature, CONTEXT, key) {
        return Err("verify: the signature does not match".into());
    }
    Ok(kind)
}
