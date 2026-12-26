use super::*;
use bdk_wallet::bitcoin::hashes::Hash;
use bdk_wallet::bitcoin::Txid;

fn account(name: &str) -> Account {
    let dir = std::env::temp_dir().join(format!("shrincs-core-{name}-{}", std::process::id()));
    let _ = std::fs::remove_dir_all(&dir);
    Account { shrincs_seed: "07".repeat(48), state_dir: dir.to_str().unwrap().into() }
}

fn coin(n: u8, sats: u64, script_pubkey: &ScriptBuf) -> Coin {
    FullTxOut {
        chain_position: ChainPosition::Unconfirmed { first_seen: None, last_seen: None },
        outpoint: OutPoint::new(Txid::from_byte_array([n; 32]), 0),
        txout: TxOut { value: Amount::from_sat(sats), script_pubkey: script_pubkey.clone() },
        spent_by: None,
        is_on_coinbase: false,
    }
}

fn rate(sat_per_vb: u64) -> FeeRate {
    FeeRate::from_sat_per_vb(sat_per_vb).unwrap()
}

fn psbt(payment: &Payment) -> String {
    let mut psbt = Psbt::from_unsigned_tx(payment.tx.clone()).unwrap();
    for (input, prevout) in psbt.inputs.iter_mut().zip(&payment.prevouts) {
        input.witness_utxo = Some(prevout.clone());
    }
    psbt.to_string()
}

fn signed(answer: &Value) -> Transaction {
    let hex = answer["hex"].as_str().unwrap();
    bdk_wallet::bitcoin::consensus::encode::deserialize_hex(hex).unwrap()
}

/// The address SHRINCSnet's own rules give: `OP_2 <hash of the 0xc2 leaf>`.
#[test]
fn the_address_is_one_shrincs_leaf() {
    let answer = describe(&account("address")).unwrap();
    assert!(answer["address"].as_str().unwrap().starts_with("tb1z"));
    let keys = account("address").keys().unwrap();
    let script = hashstone::leaf_script(&keys.shrincs_public);
    // The key alone, 48 bytes: its length is what makes it a SHRINCS key.
    assert_eq!((script.len(), script.as_bytes()[0], script.as_bytes()[49]), (50, 48, 0xac));
}

/// Every compact signature the key can make, then a stateless one: each
/// passes the check, has the size it was planned at, and reads back as
/// itself. Compact ones past the 32nd are where the library's encoding and
/// BIP 363's part.
#[test]
fn every_signature_signs_checks_and_reads_back() {
    let account = account("every");
    let keys = account.keys().unwrap();
    register(&account).unwrap();
    let ours = hashstone::script_pubkey(&keys.shrincs_public);
    let coins = [coin(1, 100_000, &ours)];
    for n in 1..=66u64 {
        let state = signing_state(&keys, &account.store().unwrap()).unwrap();
        let planned = state["next_signature_bytes"].as_u64().unwrap();
        let payment = build(&coins, &ours, &ours, Some(10_000), rate(2), 300, |_| Ok(planned as usize))
            .unwrap()
            .unwrap();
        let answer = sign_psbt(&account, &psbt(&payment)).unwrap();
        let tx = signed(&answer);
        assert_eq!(answer["signature_bytes"], json!([planned]), "signature {n}");
        assert_eq!(answer["fee"].as_u64().unwrap(), tx.vsize() as u64 * 2, "signature {n}");
        let spend = spend_of(&tx.input[0].witness);
        assert_eq!(spend.leaf, "pqc");
        if n <= 65 {
            assert_eq!(answer["counters"], json!([n - 1]));
            let place = if n == 65 { (64, 0) } else { (n as u8, 1) };
            assert_eq!((spend.leaf_depth, spend.leaf_index), (Some(place.0), Some(place.1)));
            // BIP 363: 548 bytes for the first, 16 a level, and an index of
            // one byte for every 8 levels, up to 4.
            let depth = place.0 as u64;
            assert_eq!(planned, 531 + depth.min(32).div_ceil(8) + 16 * depth);
        } else {
            assert_eq!((spend.kind, planned), ("stateless", 5_777));
            assert_eq!(answer["counters"], json!([]));
        }
    }
}

#[test]
fn a_changed_payment_does_not_pass() {
    let account = account("changed");
    let keys = account.keys().unwrap();
    register(&account).unwrap();
    let ours = hashstone::script_pubkey(&keys.shrincs_public);
    let payment = build(&[coin(1, 100_000, &ours)], &ours, &ours, Some(10_000), rate(1), 300, |_| Ok(548))
        .unwrap()
        .unwrap();
    let mut tx = signed(&sign_psbt(&account, &psbt(&payment)).unwrap());
    assert!(hashstone::verify(&tx, 0, &payment.prevouts, &keys.shrincs_public).is_ok());
    tx.output[0].value = Amount::from_sat(10_001);
    assert!(hashstone::verify(&tx, 0, &payment.prevouts, &keys.shrincs_public).is_err());
}

/// A coin that is not the wallet's is refused before a counter is used.
#[test]
fn a_strangers_coin_costs_no_counter() {
    let account = account("stranger");
    let keys = account.keys().unwrap();
    register(&account).unwrap();
    let ours = hashstone::script_pubkey(&keys.shrincs_public);
    let theirs = ScriptBuf::from_bytes([vec![0x52, 32], vec![9; 32]].concat());
    let payment = build(&[coin(1, 100_000, &theirs)], &ours, &ours, Some(10_000), rate(1), 300, |_| Ok(548))
        .unwrap()
        .unwrap();
    assert!(sign_psbt(&account, &psbt(&payment)).is_err());
    assert_eq!(signing_state(&keys, &account.store().unwrap()).unwrap()["used"], json!(0));
}

#[test]
fn payments_spend_the_fewest_coins_and_never_make_dust() {
    let ours = hashstone::script_pubkey(&account("build").keys().unwrap().shrincs_public);
    let coins = [coin(1, 50_000, &ours), coin(2, 20_000, &ours), coin(3, 1_000, &ours)];
    let make = |sats| build(&coins, &ours, &ours, sats, rate(1), 300, |_| Ok(548)).unwrap();
    let total = |p: &Payment| p.prevouts.iter().map(|o| o.value.to_sat()).sum::<u64>();
    let out = |p: &Payment| p.tx.output.iter().map(|o| o.value.to_sat()).sum::<u64>();

    let one = make(Some(30_000)).unwrap();
    assert_eq!((one.tx.input.len(), one.tx.output.len(), one.amount), (1, 2, 30_000));
    let two = make(Some(60_000)).unwrap();
    assert_eq!((two.tx.input.len(), two.tx.output.len()), (2, 2));
    // What is left is too little for an output: it goes to the fee.
    let near = make(Some(49_700)).unwrap();
    assert_eq!((near.tx.input.len(), near.tx.output.len(), total(&near) - out(&near)), (1, 1, 300));
    let all = make(None).unwrap();
    assert_eq!((all.tx.input.len(), all.tx.output.len()), (3, 1));
    assert_eq!(all.amount, out(&all));
    assert!(all.amount < 71_000);

    assert_eq!(make(Some(71_000)).err(), Some(Refusal::InsufficientFunds));
    assert_eq!(make(Some(100)).err(), Some(Refusal::Dust));
    let none = build(&[], &ours, &ours, None, rate(1), 300, |_| Ok(548)).unwrap();
    assert_eq!(none.err(), Some(Refusal::InsufficientFunds));
}

/// A spend the wallet made under the network's earlier rules, or anyone
/// else's script, is not read as a SHRINCS one.
#[test]
fn another_leaf_is_not_read_as_shrincs() {
    let witness = Witness::from_slice(&[vec![0u8; 549], vec![0x51], vec![0xc3]]);
    assert_eq!((spend_of(&witness).leaf, spend_of(&witness).signature_bytes), ("other", 549));
}
