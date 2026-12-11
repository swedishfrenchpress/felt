import { HDKey } from '@scure/bip32';
import { generateMnemonic, mnemonicToSeedSync, validateMnemonic } from '@scure/bip39';
import { wordlist } from '@scure/bip39/wordlists/english';
import * as btc from '@scure/btc-signer';

export const SIGNET_DERIVATION_PATH = "m/84'/1'/0'/0/0";
export const DUST_LIMIT_SATS = 546;

export function createMnemonic() {
  return generateMnemonic(wordlist, 128);
}

export function isValidMnemonic(mnemonic) {
  return typeof mnemonic === 'string' && validateMnemonic(mnemonic.trim(), wordlist);
}

export function deriveFaucetWallet(mnemonic) {
  const normalized = mnemonic.trim();
  if (!isValidMnemonic(normalized)) {
    throw new Error('Invalid BIP39 mnemonic');
  }
  const seed = mnemonicToSeedSync(normalized);
  const root = HDKey.fromMasterSeed(seed);
  const child = root.derive(SIGNET_DERIVATION_PATH);
  if (!child.privateKey || !child.publicKey) {
    throw new Error('Failed to derive faucet signing key');
  }
  const payment = btc.p2wpkh(child.publicKey, btc.TEST_NETWORK);
  return {
    address: payment.address,
    script: payment.script,
    publicKey: child.publicKey,
    privateKey: child.privateKey,
  };
}

export function validateSignetAddress(address, ownAddress) {
  if (typeof address !== 'string') {
    return { ok: false, error: 'invalid_address', message: 'Enter a valid Signet address.' };
  }
  const trimmed = address.trim();
  if (trimmed.length < 14 || trimmed.length > 100) {
    return { ok: false, error: 'invalid_address', message: 'Enter a valid Signet address.' };
  }
  let decoded;
  try {
    decoded = btc.Address(btc.TEST_NETWORK).decode(trimmed);
  } catch {
    return { ok: false, error: 'invalid_address', message: 'Enter a valid Signet address.' };
  }
  if (!decoded || !['wpkh', 'wsh', 'tr', 'pkh', 'sh'].includes(decoded.type)) {
    return { ok: false, error: 'invalid_address', message: 'Unsupported Signet address type.' };
  }
  if (ownAddress && trimmed.toLowerCase() === ownAddress.toLowerCase()) {
    return { ok: false, error: 'invalid_address', message: 'Cannot send to the faucet address.' };
  }
  return { ok: true, address: trimmed, decoded };
}

function estimateOutputVbytes(decodedType) {
  switch (decodedType) {
    case 'wpkh':
      return 31;
    case 'wsh':
    case 'tr':
      return 43;
    case 'pkh':
      return 34;
    case 'sh':
      return 32;
    default:
      return 43;
  }
}

export function buildPayoutTransaction({
  utxos,
  toAddress,
  amountSats,
  feeRateSatPerVb,
  wallet,
}) {
  const validation = validateSignetAddress(toAddress, wallet.address);
  if (!validation.ok) {
    const err = new Error(validation.message);
    err.code = validation.error;
    throw err;
  }

  const targetAmount = Number(amountSats);
  if (!Number.isInteger(targetAmount) || targetAmount < DUST_LIMIT_SATS) {
    throw new Error('Payout amount must be an integer above dust');
  }

  const rate = Math.max(1, Math.min(5, Math.ceil(Number(feeRateSatPerVb) || 1)));

  // Prefer confirmed UTXOs first to keep unconfirmed ancestor chains short,
  // then larger values first to minimize input count and fees.
  const sorted = [...utxos].sort((a, b) => {
    const aConf = a.confirmed ? 1 : 0;
    const bConf = b.confirmed ? 1 : 0;
    if (aConf !== bConf) return bConf - aConf;
    return b.value - a.value;
  });

  const recipientOutVbytes = estimateOutputVbytes(validation.decoded.type);
  const selected = [];
  let totalIn = 0;
  let feeWithChange = 0;
  let feeWithoutChange = 0;

  for (const utxo of sorted) {
    selected.push(utxo);
    totalIn += utxo.value;

    const baseVbytes = 11 + selected.length * 68 + recipientOutVbytes;
    feeWithoutChange = Math.ceil(baseVbytes * rate);
    feeWithChange = Math.ceil((baseVbytes + 31) * rate);

    const change = totalIn - targetAmount - feeWithChange;
    if (change >= DUST_LIMIT_SATS || totalIn >= targetAmount + feeWithoutChange) {
      break;
    }
  }

  if (selected.length === 0 || totalIn < targetAmount + feeWithoutChange) {
    const err = new Error('The faucet is empty right now.');
    err.code = 'empty';
    throw err;
  }

  const change = totalIn - targetAmount - feeWithChange;
  const includeChange = change >= DUST_LIMIT_SATS;
  const feeSats = includeChange ? feeWithChange : totalIn - targetAmount;

  const tx = new btc.Transaction();
  for (const utxo of selected) {
    tx.addInput({
      txid: utxo.txid,
      index: utxo.vout,
      witnessUtxo: {
        script: wallet.script,
        amount: BigInt(utxo.value),
      },
    });
  }

  tx.addOutputAddress(validation.address, BigInt(targetAmount), btc.TEST_NETWORK);
  if (includeChange) {
    tx.addOutputAddress(wallet.address, BigInt(change), btc.TEST_NETWORK);
  }

  tx.sign(wallet.privateKey);
  tx.finalize();

  return {
    txid: tx.id,
    hex: tx.hex,
    feeSats,
    changeSats: includeChange ? change : 0,
    changeVout: includeChange ? 1 : null,
    spentOutpoints: selected.map((u) => `${u.txid}:${u.vout}`),
    maxAncestorDepth: selected.reduce((max, u) => Math.max(max, u.ancestorDepth ?? 0), 0),
  };
}
