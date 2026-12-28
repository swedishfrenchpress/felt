use super::*;
use bdk_wallet::bitcoin::BlockHash;
use std::io::{BufRead, BufReader, Write};
use std::net::TcpListener;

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

/// SHRINCSnet's explorer as felt meets it, for one address: `history`, newest
/// first, ten to a page. The next page is asked for by the last payment of the
/// one before, and one it does not have gets the first page again. `forgets`
/// is a payment it does not have the first few times it is asked for.
fn explorer(history: Vec<(Transaction, u32)>, mut forgets: Option<(Txid, u8)>) -> String {
    fn block(height: u32) -> BlockHash {
        match height {
            0 => genesis_block(Network::Signet).block_hash(),
            _ => BlockHash::from_byte_array([height as u8; 32]),
        }
    }
    let outputs: std::collections::HashMap<OutPoint, TxOut> = history
        .iter()
        .flat_map(|(tx, _)| {
            let txid = tx.compute_txid();
            tx.output.iter().enumerate().map(move |(n, o)| (OutPoint::new(txid, n as u32), o.clone()))
        })
        .collect();
    let output = |o: &TxOut| json!({"value": o.value.to_sat(), "scriptpubkey": o.script_pubkey.to_hex_string()});
    let listed: Vec<(String, Value)> = history
        .iter()
        .map(|(tx, height)| {
            let txid = tx.compute_txid().to_string();
            let vin: Vec<Value> = tx
                .input
                .iter()
                .map(|i| json!({
                    "txid": i.previous_output.txid.to_string(), "vout": i.previous_output.vout,
                    "prevout": outputs.get(&i.previous_output).map(output),
                    "scriptsig": "", "sequence": i.sequence.0, "is_coinbase": false,
                }))
                .collect();
            let row = json!({
                "txid": txid, "version": 2, "locktime": 0, "vin": vin,
                "vout": tx.output.iter().map(output).collect::<Vec<_>>(),
                "size": 100, "weight": 400, "fee": 0,
                "status": {"confirmed": true, "block_height": height,
                           "block_hash": block(*height).to_string(), "block_time": 1_797_000_000 + height},
            });
            (txid, row)
        })
        .collect();
    let blocks: Vec<Value> = (90..=100u32)
        .rev()
        .map(|height| json!({
            "id": block(height).to_string(), "height": height, "version": 1, "timestamp": 0, "tx_count": 1,
            "size": 1, "weight": 4, "merkle_root": "00".repeat(32), "previousblockhash": null,
            "mediantime": 0, "nonce": 0, "bits": 0, "difficulty": 1.0,
        }))
        .collect();
    let listener = TcpListener::bind("127.0.0.1:0").unwrap();
    let url = format!("http://{}", listener.local_addr().unwrap());
    std::thread::spawn(move || {
        for stream in listener.incoming() {
            let mut stream = stream.unwrap();
            let mut lines = BufReader::new(stream.try_clone().unwrap()).lines().map_while(Result::ok);
            let request = lines.next().unwrap_or_default();
            lines.take_while(|line| !line.is_empty()).for_each(drop);
            let path = request.split(' ').nth(1).unwrap_or_default().to_string();
            let mut page = |after: Option<&str>| {
                let mut has = |after: &&str| match &mut forgets {
                    Some((gone, times)) if *times > 0 && gone.to_string() == **after => {
                        *times -= 1;
                        false
                    }
                    _ => true,
                };
                let start = after
                    .filter(&mut has)
                    .and_then(|after| listed.iter().position(|(txid, _)| txid == after))
                    // As the explorer does: the newest payment, at 0, counts
                    // as not found, and the page starts from it again.
                    .map_or(0, |n| if n == 0 { 0 } else { n + 1 });
                json!(listed.iter().skip(start).take(10).map(|(_, row)| row).collect::<Vec<_>>()).to_string()
            };
            let body = if path == "/blocks" {
                json!(blocks).to_string()
            } else if let Some(height) = path.strip_prefix("/block-height/") {
                block(height.parse().unwrap()).to_string()
            } else if let Some((asked, after)) = path.split_once("/txs?after_txid=") {
                assert!(asked.starts_with("/scripthash/"), "asked for {path}");
                page(Some(after))
            } else {
                assert!(path.starts_with("/scripthash/") && path.ends_with("/txs"), "asked for {path}");
                page(None)
            };
            let head = format!("HTTP/1.1 200 OK\r\nContent-Length: {}\r\nConnection: close\r\n\r\n", body.len());
            let _ = stream.write_all((head + &body).as_bytes());
        }
    });
    url
}

/// `count` payments in of 1,000 sat, one to a block, then one that spends the
/// first of them and pays 400 back. Newest first.
fn history(count: u8, ours: &ScriptBuf) -> Vec<(Transaction, u32)> {
    let payment = |from: OutPoint, sats: u64| Transaction {
        version: Version::TWO,
        lock_time: LockTime::ZERO,
        input: vec![TxIn { previous_output: from, sequence: Sequence::MAX, ..Default::default() }],
        output: vec![TxOut { value: Amount::from_sat(sats), script_pubkey: ours.clone() }],
    };
    let mut all: Vec<_> = (1..=count)
        .map(|n| (payment(OutPoint::new(Txid::from_byte_array([n; 32]), 0), 1_000), n as u32))
        .collect();
    if all.is_empty() {
        return all;
    }
    let first = OutPoint::new(all[0].0.compute_txid(), 0);
    all.push((payment(first, 400), 101));
    all.reverse();
    all
}

/// The explorer's pages hold ten payments. The newest payment here spends the
/// oldest coin, and its block is one the list of newest blocks does not reach.
#[test]
fn a_long_history_is_read_to_its_end() {
    let account = account("history");
    let ours = hashstone::script_pubkey(&account.keys().unwrap().shrincs_public);
    // One page, exactly one page, one over, and several.
    for count in [0u8, 1, 9, 10, 19, 33] {
        let answer = sync_answer(&account, &explorer(history(count, &ours), None)).unwrap();
        if count == 0 {
            assert_eq!((answer["balance"].as_u64(), answer["transactions"].as_array().unwrap().len()), (Some(0), 0));
            continue;
        }
        let rows = answer["transactions"].as_array().unwrap();
        assert_eq!(rows.len(), count as usize + 1);
        assert!(rows.iter().all(|row| row["height"].is_u64()), "every payment is in its block");
        assert_eq!(answer["balance"], (count as u64 - 1) * 1_000 + 400, "{count} payments in");
    }
}

/// A new wallet's first payment. Asked for older ones, the explorer sends the
/// same one again, which must not be taken for a history that moved.
#[test]
fn a_wallet_with_one_payment_is_read() {
    let account = account("one");
    let ours = hashstone::script_pubkey(&account.keys().unwrap().shrincs_public);
    let first = history(1, &ours).pop().unwrap();
    let answer = sync_answer(&account, &explorer(vec![first], None)).unwrap();
    assert_eq!((answer["balance"].as_u64(), answer["transactions"].as_array().unwrap().len()), (Some(1_000), 1));
}

/// A page that starts over means the history moved. It is read again, and one
/// that keeps moving is an error: better no answer than a wrong balance.
#[test]
fn a_history_that_moves_while_it_is_read_is_read_again() {
    let account = account("moves");
    let ours = hashstone::script_pubkey(&account.keys().unwrap().shrincs_public);
    let history = history(19, &ours);
    let gone = history[9].0.compute_txid();
    let answer = sync_answer(&account, &explorer(history.clone(), Some((gone, 2)))).unwrap();
    assert_eq!((answer["balance"].as_u64(), answer["transactions"].as_array().unwrap().len()), (Some(18_400), 20));
    assert!(sync_answer(&account, &explorer(history, Some((gone, 3)))).is_err());
}
