// Makes the QR codes on the website's donation page (website/donate).
//
// The page draws each code in felt's cells from a grid of dark and light
// modules, so it needs no QR library. This script works those grids out once
// and prints them as the CODES block to paste into the page's script.
//
// It needs Kazuhiko Arase's qrcode-generator (MIT), version 1.4.4:
//   curl -o /tmp/qrcode.js https://cdnjs.cloudflare.com/ajax/libs/qrcode-generator/1.4.4/qrcode.js
//   node dev/donate/make-codes.mjs /tmp/qrcode.js
//
// Run it again whenever an address changes, and check each code with a
// scanner before it goes live.

import { createRequire } from 'node:module';

const lib = process.argv[2];
if (!lib) { console.error('Give the path to qrcode.js.'); process.exit(1); }
const qrcode = createRequire(import.meta.url)(lib);

// A Lightning address in a code is read by more wallets as its LNURL: the
// address's well-known URL, bech32-encoded (LUD-01 and LUD-16).
function lnurl(address) {
  const [user, domain] = address.split('@');
  const url = `https://${domain}/.well-known/lnurlp/${user}`;
  const CH = 'qpzry9x8gf2tvdw0s3jn54khce6mua7l';
  const G = [0x3b6a57b2, 0x26508e6d, 0x1ea119fa, 0x3d4233dd, 0x2a1462b3];
  const poly = v => { let c = 1; for (const x of v) { const b = c >>> 25; c = ((c & 0x1ffffff) << 5) ^ x; for (let i = 0; i < 5; i++) if ((b >>> i) & 1) c ^= G[i]; } return c; };
  const hrp = 'lnurl';
  const d = []; let acc = 0, bits = 0;
  for (const b of Buffer.from(url)) { acc = ((acc << 8) | b) & 0xffff; bits += 8; while (bits >= 5) { bits -= 5; d.push((acc >> bits) & 31); } }
  if (bits) d.push((acc << (5 - bits)) & 31);
  const ex = [...hrp].map(c => c.charCodeAt(0) >> 5).concat([0], [...hrp].map(c => c.charCodeAt(0) & 31));
  const p = poly(ex.concat(d, [0, 0, 0, 0, 0, 0])) ^ 1;
  for (let i = 0; i < 6; i++) d.push((p >>> (5 * (5 - i))) & 31);
  return (hrp + '1' + d.map(x => CH[x]).join('')).toUpperCase();
}

// What each code holds. Upper case where the text allows it, so the code
// uses QR's smaller alphanumeric mode.
const codes = {
  chain: ['BITCOIN:BC1Q7ZVSTEWKCWQ253KFG2KU90RZZFTFZR2PDRSCMV', 'Alphanumeric'],
  ln: ['LIGHTNING:' + lnurl('erik@primal.net'), 'Alphanumeric'],
  sp: ['sp1qqgede3axzgp2euylwvyv0mg0nwn892lya8g5s5pzhsxpeffez4hqvqugct8504pymcdman5cx3jv8v0lw2y59tqd0mzgf0sqf630plcvrc59ndap', 'Byte'],
  xmr: ['monero:8BE2NgxmUJBCwJ93tWCuRSRgRvLPLtRPE7GxszdeY8gSMM5c6ydUysE4bTbb5gNYcgAZKgqhdW6qH7XUPqQCZJL95uaMB39', 'Byte'],
  eth: ['ethereum:0xC2351579069dc05891184881293ba2FE004d61EC', 'Byte'],
  sol: ['solana:GXboDukz2N1asuLP63aYRm2Za3eUgAjV1Ucge7fVVNek', 'Byte'],
};

// Each grid is its modules row by row, one bit each, written in hex.
const out = [];
for (const [id, [text, mode]] of Object.entries(codes)) {
  const q = qrcode(0, 'M');
  q.addData(text, mode);
  q.make();
  const n = q.getModuleCount();
  let bits = '';
  for (let r = 0; r < n; r++) for (let c = 0; c < n; c++) bits += q.isDark(r, c) ? '1' : '0';
  bits = bits.padEnd(Math.ceil(bits.length / 4) * 4, '0');
  let hex = '';
  for (let i = 0; i < bits.length; i += 4) hex += parseInt(bits.slice(i, i + 4), 2).toString(16);
  out.push(`    ${id}: [${n}, "${hex}"],`);
}
console.log('  const CODES = {\n' + out.join('\n') + '\n  };');
