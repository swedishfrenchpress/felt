import qrcode from 'qrcode-generator';

function escapeHtml(value) {
  return String(value)
    .replaceAll('&', '&amp;')
    .replaceAll('<', '&lt;')
    .replaceAll('>', '&gt;')
    .replaceAll('"', '&quot;')
    .replaceAll("'", '&#39;');
}

function formatNumber(n) {
  if (typeof n !== 'number' || !Number.isFinite(n)) return '—';
  return n.toLocaleString('en-US');
}

/**
 * Generates the exact [moduleCount, hexBitmap] format used by website/donate.
 * Upper-case BIP21 uses QR's compact alphanumeric mode (ECC M).
 */
export function buildDepositQrGrid(address) {
  const qr = qrcode(0, 'M');
  qr.addData(`BITCOIN:${address.toUpperCase()}`, 'Alphanumeric');
  qr.make();
  const n = qr.getModuleCount();
  let bits = '';
  for (let r = 0; r < n; r += 1) {
    for (let c = 0; c < n; c += 1) {
      bits += qr.isDark(r, c) ? '1' : '0';
    }
  }
  bits = bits.padEnd(Math.ceil(bits.length / 4) * 4, '0');
  let hex = '';
  for (let i = 0; i < bits.length; i += 4) {
    hex += parseInt(bits.slice(i, i + 4), 2).toString(16);
  }
  return [n, hex];
}

function renderGroupedAddressHtml(address) {
  const parts = address.match(/.{1,4}/g) ?? [address];
  return `<span>${parts
    .map((part, i) => `${i ? '<wbr>' : ''}<span>${escapeHtml(part)}</span>`)
    .join('')}</span>`;
}

function renderHistoryCellsHtml(cells, currentStatus) {
  const list =
    Array.isArray(cells) && cells.length > 0
      ? cells
      : Array.from({ length: 36 }, (_, i) => ({
          status: i === 35 ? currentStatus : 'idle',
          checks: i === 35 ? 1 : 0,
        }));

  // Ensure the rightmost cell reflects the live status just measured.
  const copy = list.map((c) => ({ ...c }));
  if (copy.length > 0 && copy[copy.length - 1].status === 'idle') {
    copy[copy.length - 1].status = currentStatus;
  }

  return copy
    .map((cell) => {
      const status = cell.status;
      const cls =
        status === 'up'
          ? 'cell-sq up'
          : status === 'down'
            ? 'cell-sq down'
            : status === 'empty'
              ? 'cell-sq empty'
              : 'cell-sq idle';
      const label =
        status === 'up'
          ? 'Up'
          : status === 'down'
            ? 'Down'
            : status === 'empty'
              ? 'Empty'
              : 'No data yet';
      return `<span class="${cls}" title="${label}" aria-hidden="true"></span>`;
    })
    .join('');
}

export function renderStatusPage(health) {
  const status = health.status || (health.available ? 'up' : health.esploraOk ? 'empty' : 'down');
  const address = health.depositAddress || '';
  const [qrSide, qrHex] = address ? buildDepositQrGrid(address) : [29, ''];

  const headlineWord =
    status === 'up' ? 'up.' : status === 'empty' ? 'empty.' : 'down.';
  const headlineClass =
    status === 'up' ? 'state-word up' : status === 'empty' ? 'state-word empty' : 'state-word down';
  const lede =
    status === 'up'
      ? `Dispensing ${formatNumber(health.payoutSats)} test sats to felt wallets on Signet. Checked every five minutes.`
      : status === 'empty'
        ? 'The Signet wallet needs a refill before it can send the next payout. Send test coins below.'
        : 'The Signet server could not be reached on the last check. Checking again in five minutes.';

  const uptimeLabel =
    typeof health.uptimePct === 'number'
      ? `${health.uptimePct.toFixed(1)}% up`
      : status === 'up'
        ? 'Live now'
        : status === 'empty'
          ? 'Needs refill'
          : 'Unreachable';

  const balanceHtml =
    typeof health.balanceSats === 'number'
      ? `${formatNumber(health.balanceSats)}<small>sats</small>`
      : '—';
  const payoutsLeftText =
    typeof health.payoutsLeft === 'number' ? formatNumber(health.payoutsLeft) : '—';

  const cellsHtml = renderHistoryCellsHtml(health.history, status);
  const addrGroupsHtml = renderGroupedAddressHtml(address);

  return `<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover">
<title>Signet faucet: felt</title>
<meta name="description" content="Live status, balance and refill address for felt's Bitcoin Signet test faucet.">
<meta name="color-scheme" content="dark">
<meta name="theme-color" content="#f5f5f7">
<link rel="icon" href="https://feltwallet.com/img/favicon.png" type="image/png">
<link rel="apple-touch-icon" href="https://feltwallet.com/img/icon.png">
<script>document.documentElement.classList.add("js");</script>
<style>
:root {
  color-scheme: dark;
  --bg: #000;
  --ink: #f5f5f7;
  --ink-2: #a1a1a6;
  --ink-3: rgba(245, 245, 247, 0.28);
  --green: #30d158;
  --red: #ff453a;
  --signet: #DCF729;
  --gutter: max(22px, env(safe-area-inset-left), env(safe-area-inset-right));
  --notice: 34px;
  --sans: -apple-system, BlinkMacSystemFont, "SF Pro Text", "Helvetica Neue", "Segoe UI", Roboto, sans-serif;
  --display: -apple-system, BlinkMacSystemFont, "SF Pro Display", "Helvetica Neue", "Segoe UI", Roboto, sans-serif;
  --mono: "SF Mono", ui-monospace, Menlo, monospace;
  --ease-out: cubic-bezier(0.23, 1, 0.32, 1);
  font-family: var(--sans);
  -webkit-text-size-adjust: 100%;
  text-size-adjust: 100%;
}
* { box-sizing: border-box; }
html { background: var(--bg); }
body {
  margin: 0;
  background: var(--bg);
  color: var(--ink);
  font-size: 17px;
  line-height: 1.5;
  letter-spacing: -0.022em;
  -webkit-font-smoothing: antialiased;
  -moz-osx-font-smoothing: grayscale;
  -webkit-tap-highlight-color: transparent;
  text-rendering: optimizeLegibility;
}
::selection { background: rgba(245, 245, 247, 0.26); color: var(--ink); }
a {
  color: inherit;
  text-decoration: underline;
  text-decoration-color: var(--ink-3);
  text-underline-offset: 0.2em;
  text-decoration-thickness: 1px;
  transition: text-decoration-color 160ms ease;
}
@media (hover: hover) and (pointer: fine) { a:hover { text-decoration-color: currentColor; } }
a:focus-visible, button:focus-visible { outline: 2px solid var(--ink); outline-offset: 3px; border-radius: 6px; }
.btn:focus-visible { border-radius: 999px; outline-offset: 4px; }
a, button, .btn { touch-action: manipulation; }
.btn, button { -webkit-user-select: none; user-select: none; -webkit-touch-callout: none; }

.wrap { width: 100%; max-width: 66rem; margin: 0 auto; padding-inline: var(--gutter); }
.sprite { position: absolute; width: 0; height: 0; overflow: hidden; }

.top { position: sticky; top: 0; z-index: 50; background: var(--bg); }
.top::after { content: ""; position: absolute; left: 0; right: 0; top: 100%; height: 28px; background: linear-gradient(var(--bg), transparent); pointer-events: none; }
.top .notice {
  box-sizing: border-box;
  min-height: var(--notice);
  margin: 0;
  padding: calc(9px + env(safe-area-inset-top, 0px)) var(--gutter) 9px;
  background: var(--ink);
  color: #3a3a3c;
  font-size: 12px;
  line-height: 1.4;
  letter-spacing: -0.005em;
  text-align: center;
  text-wrap: balance;
}
.top .notice strong { color: #000; font-weight: 600; }
.top .bar { display: grid; grid-template-columns: minmax(0, 1fr) auto minmax(0, 1fr); align-items: center; height: 64px; }
.top .side { display: flex; align-items: center; gap: clamp(18px, 3vw, 36px); }
.top .side.end { justify-content: flex-end; }
.top .side a { font-size: 16px; font-weight: 600; letter-spacing: -0.016em; text-decoration: none; transition: opacity 160ms ease; }
@media (hover: hover) and (pointer: fine) { .top .side a:hover { opacity: 0.7; } }
@media (max-width: 380px) { .top .side { gap: 12px; } .top .side a { font-size: 15px; } }
.top .home { display: flex; align-items: center; justify-content: center; width: 44px; height: 44px; }
.icon { display: block; border-radius: 22.37%; box-shadow: 0 0 0 1px rgba(245, 245, 247, 0.14); }
.top .home .icon { width: 36px; height: 36px; transition: transform 160ms var(--ease-out); }
.top .home:active .icon { transform: scale(0.94); }

.hero { text-align: center; padding-block: clamp(44px, 7vh, 72px) 0; }
.kicker {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  margin: 0 0 14px;
  font-size: 14px;
  font-weight: 500;
  letter-spacing: -0.01em;
  color: var(--ink-2);
}
.kicker-cell {
  width: 9px;
  height: 9px;
  border-radius: 2.5px;
  background: var(--signet);
}
h1, h2 { font-family: var(--display); font-weight: 600; margin: 0; text-wrap: balance; }
.hero h1 {
  font-size: clamp(44px, 7vw, 76px);
  line-height: 1.05;
  letter-spacing: -0.015em;
}
.state-word.up { color: var(--green); }
.state-word.empty { color: var(--ink-2); }
.state-word.down { color: var(--red); }
.lede {
  font-size: clamp(18px, 1.8vw, 21px);
  line-height: 1.42;
  letter-spacing: 0.004em;
  color: var(--ink-2);
  text-wrap: balance;
  max-width: 32em;
  margin: 0.85em auto 0;
}

.status-body { max-width: 56rem; margin: clamp(40px, 6vh, 64px) auto 0; }

.strip-head {
  display: flex;
  justify-content: space-between;
  align-items: baseline;
  gap: 12px;
  margin-bottom: 12px;
  font-size: 14px;
  letter-spacing: -0.016em;
  color: var(--ink-2);
}
.strip-head strong { color: var(--ink); font-weight: 600; font-variant-numeric: tabular-nums; }

.cell-grid {
  display: grid;
  grid-template-columns: repeat(36, minmax(0, 1fr));
  gap: clamp(3px, 0.8vw, 7px);
  margin-bottom: 10px;
}
.cell-sq {
  display: block;
  aspect-ratio: 1;
  border-radius: 28%;
}
.cell-sq.up { background: var(--green); }
.cell-sq.empty { background: rgba(245, 245, 247, 0.34); }
.cell-sq.down { background: var(--red); }
.cell-sq.idle { background: rgba(245, 245, 247, 0.13); }

.strip-foot {
  display: flex;
  justify-content: space-between;
  font-size: 13px;
  color: rgba(245, 245, 247, 0.38);
}

.numbers {
  margin: clamp(32px, 5vh, 48px) 0 0;
  padding-top: clamp(24px, 4vh, 36px);
  border-top: 0.5px solid rgba(245, 245, 247, 0.14);
  display: grid;
  grid-template-columns: repeat(3, minmax(max-content, 1fr));
  gap: 2rem 1.5rem;
}
.numbers div { margin: 0; display: grid; gap: 4px; align-content: start; min-width: 0; }
.numbers dt { font-size: 14px; line-height: 1.43; letter-spacing: -0.016em; color: var(--ink-2); }
.numbers dd {
  order: -1;
  white-space: nowrap;
  margin: 0;
  font-family: var(--display);
  font-size: clamp(28px, 3.2vw, 38px);
  line-height: 1.1;
  font-weight: 600;
  letter-spacing: 0;
  font-variant-numeric: tabular-nums;
}
.numbers dd small {
  font-family: var(--sans);
  font-size: 17px;
  font-weight: 400;
  letter-spacing: -0.022em;
  color: var(--ink-2);
  margin-left: 5px;
}
@media (max-width: 720px) {
  .numbers {
    grid-template-columns: repeat(2, minmax(max-content, 1fr));
    gap: 1.5rem 1.25rem;
  }
  .numbers .num-balance { grid-column: 1 / -1; }
  .numbers dd { font-size: clamp(22px, 6.2vw, 26px); }
  .numbers dd small { font-size: 15px; }
  .numbers .num-balance dd { font-size: clamp(28px, 7.6vw, 34px); }
  .numbers .num-balance dd small { font-size: 17px; }
}

/* Exact match to website/donate's .give-card, .give-code, .give-addr, and .give-copy */
.give-card {
  display: grid;
  grid-template-columns: minmax(0, 300px) minmax(0, 1fr);
  gap: clamp(28px, 5vw, 56px);
  align-items: center;
  max-width: 56rem;
  margin: clamp(40px, 6vh, 60px) auto 0;
  padding: clamp(24px, 4vw, 44px);
  border-radius: 32px;
  background: #101012;
}
.give-side { display: grid; justify-items: start; align-self: start; padding-top: 6px; }
.give-name { font-size: clamp(24px, 3vw, 30px); line-height: 1.14; letter-spacing: -0.012em; }
.give-desc { margin: 8px 0 0; font-size: 15px; line-height: 1.45; color: var(--ink-2); max-width: 34ch; }
.give-addr { margin: 18px 0 0; font: 15px/1.6 var(--mono); letter-spacing: 0; overflow-wrap: anywhere; text-wrap: balance; }
.give-addr > span > span { margin-right: 0.5em; }
.give-addr > span > span:nth-child(even) { color: var(--ink-2); }
html:not(.js) .give-code { display: none; }
html:not(.js) .give-card { grid-template-columns: minmax(0, 1fr); }
html:not(.js) .give-copy { display: none; }
.give-code { border-radius: 7.5%; background: var(--ink); overflow: hidden; forced-color-adjust: none; }
.give-code canvas { display: block; width: 100%; height: auto; aspect-ratio: 1; }
.btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-height: 50px;
  padding: 0 1.6rem;
  border-radius: 999px;
  background: var(--ink);
  color: var(--bg);
  font-size: 17px;
  font-weight: 600;
  letter-spacing: -0.022em;
  text-decoration: none;
  transition: transform 160ms var(--ease-out), opacity 160ms ease;
}
@media (hover: hover) and (pointer: fine) { .btn:hover { opacity: 0.88; } }
.btn:active { transform: scale(0.97); }
.give-copy {
  display: inline-grid;
  min-height: 44px;
  margin-top: 24px;
  padding: 0 20px;
  border: 0;
  font-size: 15px;
  letter-spacing: -0.016em;
  cursor: pointer;
}
.give-copy > span { grid-area: 1 / 1; transition: opacity 150ms ease, filter 150ms ease, visibility 150ms; }
.give-copy .done, .give-copy.copied .say { visibility: hidden; opacity: 0; filter: blur(2px); }
.give-copy.copied .done { visibility: visible; opacity: 1; filter: none; }

@media (max-width: 720px) {
  .give-card { display: grid; grid-template-columns: minmax(0, 1fr); gap: 0; }
  .give-side { display: contents; }
  .give-code { grid-area: 1 / 1; width: 100%; max-width: 280px; margin: 0 auto; }
  .give-name { grid-area: 2 / 1; margin-top: 24px; }
  .give-desc { grid-area: 3 / 1; }
  .give-copy { grid-area: 4 / 1; justify-self: start; margin-top: 20px; }
  .give-addr { grid-area: 5 / 1; margin-top: 20px; }
}
@media (max-width: 380px) {
  .give-card { padding: 20px 16px; border-radius: 28px; }
}
@media (prefers-reduced-motion: reduce) {
  .give-copy > span { transition: opacity 150ms ease, visibility 150ms; filter: none !important; }
  .btn:active, .top .home:active .icon { transform: none; }
  .btn, .top .home .icon { transition: opacity 160ms ease; }
}

footer {
  margin-top: clamp(64px, 10vh, 104px);
  padding: 36px 0 max(48px, env(safe-area-inset-bottom));
  border-top: 0.5px solid rgba(245, 245, 247, 0.12);
  color: var(--ink-2);
  font-size: 14px;
}
.foot-row {
  display: flex;
  flex-wrap: wrap;
  justify-content: space-between;
  align-items: center;
  gap: 12px 24px;
}
.foot-links { display: flex; flex-wrap: wrap; gap: 12px 22px; }
</style>
</head>
<body>

<svg class="sprite" aria-hidden="true" focusable="false"><symbol id="felt-icon" viewBox="0 0 1024 1024"><rect width="1024" height="1024" fill="#000"/><g fill="#fff" fill-opacity=".16"><rect x="141.3" y="141.3" width="53.3" height="53.3" rx="14.9"/><rect x="227.3" y="141.3" width="53.3" height="53.3" rx="14.9"/><rect x="313.3" y="141.3" width="53.3" height="53.3" rx="14.9"/><rect x="399.3" y="141.3" width="53.3" height="53.3" rx="14.9"/><rect x="485.3" y="141.3" width="53.3" height="53.3" rx="14.9"/><rect x="571.3" y="141.3" width="53.3" height="53.3" rx="14.9"/><rect x="657.3" y="141.3" width="53.3" height="53.3" rx="14.9"/><rect x="743.3" y="141.3" width="53.3" height="53.3" rx="14.9"/><rect x="829.3" y="141.3" width="53.3" height="53.3" rx="14.9"/><rect x="141.3" y="227.3" width="53.3" height="53.3" rx="14.9"/><rect x="227.3" y="227.3" width="53.3" height="53.3" rx="14.9"/><rect x="313.3" y="227.3" width="53.3" height="53.3" rx="14.9"/><rect x="399.3" y="227.3" width="53.3" height="53.3" rx="14.9"/><rect x="485.3" y="227.3" width="53.3" height="53.3" rx="14.9"/><rect x="571.3" y="227.3" width="53.3" height="53.3" rx="14.9"/><rect x="657.3" y="227.3" width="53.3" height="53.3" rx="14.9"/><rect x="743.3" y="227.3" width="53.3" height="53.3" rx="14.9"/><rect x="829.3" y="227.3" width="53.3" height="53.3" rx="14.9"/><rect x="141.3" y="313.3" width="53.3" height="53.3" rx="14.9"/><rect x="227.3" y="313.3" width="53.3" height="53.3" rx="14.9"/><rect x="313.3" y="313.3" width="53.3" height="53.3" rx="14.9"/><rect x="399.3" y="313.3" width="53.3" height="53.3" rx="14.9"/><rect x="485.3" y="313.3" width="53.3" height="53.3" rx="14.9"/><rect x="571.3" y="313.3" width="53.3" height="53.3" rx="14.9"/><rect x="657.3" y="313.3" width="53.3" height="53.3" rx="14.9"/><rect x="743.3" y="313.3" width="53.3" height="53.3" rx="14.9"/><rect x="829.3" y="313.3" width="53.3" height="53.3" rx="14.9"/><rect x="141.3" y="399.3" width="53.3" height="53.3" rx="14.9"/><rect x="227.3" y="399.3" width="53.3" height="53.3" rx="14.9"/><rect x="313.3" y="399.3" width="53.3" height="53.3" rx="14.9"/><rect x="399.3" y="399.3" width="53.3" height="53.3" rx="14.9"/><rect x="485.3" y="399.3" width="53.3" height="53.3" rx="14.9"/><rect x="571.3" y="399.3" width="53.3" height="53.3" rx="14.9"/><rect x="657.3" y="399.3" width="53.3" height="53.3" rx="14.9"/><rect x="743.3" y="399.3" width="53.3" height="53.3" rx="14.9"/><rect x="829.3" y="399.3" width="53.3" height="53.3" rx="14.9"/><rect x="141.3" y="485.3" width="53.3" height="53.3" rx="14.9"/><rect x="227.3" y="485.3" width="53.3" height="53.3" rx="14.9"/><rect x="313.3" y="485.3" width="53.3" height="53.3" rx="14.9"/><rect x="399.3" y="485.3" width="53.3" height="53.3" rx="14.9"/><rect x="485.3" y="485.3" width="53.3" height="53.3" rx="14.9"/><rect x="571.3" y="485.3" width="53.3" height="53.3" rx="14.9"/><rect x="657.3" y="485.3" width="53.3" height="53.3" rx="14.9"/><rect x="743.3" y="485.3" width="53.3" height="53.3" rx="14.9"/><rect x="829.3" y="485.3" width="53.3" height="53.3" rx="14.9"/><rect x="141.3" y="571.3" width="53.3" height="53.3" rx="14.9"/><rect x="227.3" y="571.3" width="53.3" height="53.3" rx="14.9"/><rect x="313.3" y="571.3" width="53.3" height="53.3" rx="14.9"/><rect x="399.3" y="571.3" width="53.3" height="53.3" rx="14.9"/><rect x="485.3" y="571.3" width="53.3" height="53.3" rx="14.9"/><rect x="571.3" y="571.3" width="53.3" height="53.3" rx="14.9"/><rect x="657.3" y="571.3" width="53.3" height="53.3" rx="14.9"/><rect x="743.3" y="571.3" width="53.3" height="53.3" rx="14.9"/><rect x="829.3" y="571.3" width="53.3" height="53.3" rx="14.9"/><rect x="141.3" y="657.3" width="53.3" height="53.3" rx="14.9"/><rect x="227.3" y="657.3" width="53.3" height="53.3" rx="14.9"/><rect x="313.3" y="657.3" width="53.3" height="53.3" rx="14.9"/><rect x="399.3" y="657.3" width="53.3" height="53.3" rx="14.9"/><rect x="485.3" y="657.3" width="53.3" height="53.3" rx="14.9"/><rect x="571.3" y="657.3" width="53.3" height="53.3" rx="14.9"/><rect x="657.3" y="657.3" width="53.3" height="53.3" rx="14.9"/><rect x="743.3" y="657.3" width="53.3" height="53.3" rx="14.9"/><rect x="829.3" y="657.3" width="53.3" height="53.3" rx="14.9"/><rect x="141.3" y="743.3" width="53.3" height="53.3" rx="14.9"/><rect x="227.3" y="743.3" width="53.3" height="53.3" rx="14.9"/><rect x="313.3" y="743.3" width="53.3" height="53.3" rx="14.9"/><rect x="399.3" y="743.3" width="53.3" height="53.3" rx="14.9"/><rect x="485.3" y="743.3" width="53.3" height="53.3" rx="14.9"/><rect x="571.3" y="743.3" width="53.3" height="53.3" rx="14.9"/><rect x="657.3" y="743.3" width="53.3" height="53.3" rx="14.9"/><rect x="743.3" y="743.3" width="53.3" height="53.3" rx="14.9"/><rect x="829.3" y="743.3" width="53.3" height="53.3" rx="14.9"/><rect x="141.3" y="829.3" width="53.3" height="53.3" rx="14.9"/><rect x="227.3" y="829.3" width="53.3" height="53.3" rx="14.9"/><rect x="313.3" y="829.3" width="53.3" height="53.3" rx="14.9"/><rect x="399.3" y="829.3" width="53.3" height="53.3" rx="14.9"/><rect x="485.3" y="829.3" width="53.3" height="53.3" rx="14.9"/><rect x="571.3" y="829.3" width="53.3" height="53.3" rx="14.9"/><rect x="657.3" y="829.3" width="53.3" height="53.3" rx="14.9"/><rect x="743.3" y="829.3" width="53.3" height="53.3" rx="14.9"/><rect x="829.3" y="829.3" width="53.3" height="53.3" rx="14.9"/></g><g fill="#fff"><rect x="386.4" y="214.4" width="79.1" height="595.1" rx="22.2"/><rect x="386.4" y="214.4" width="337.1" height="79.1" rx="22.2"/><rect x="644.4" y="214.4" width="79.1" height="165.1" rx="22.2"/><rect x="300.4" y="386.4" width="251.1" height="79.1" rx="22.2"/></g></symbol></svg>

<header class="top" id="top">
  <p class="notice"><strong>Signet faucet.</strong> Test coins only, worth nothing on Bitcoin mainnet.</p>
  <div class="wrap bar">
    <nav class="side" aria-label="Sections">
      <a href="https://feltwallet.com/#experiments">Experiments</a>
    </nav>
    <a class="home" href="https://feltwallet.com/" aria-label="felt, home"><svg class="icon" viewBox="0 0 1024 1024" aria-hidden="true" focusable="false"><use href="#felt-icon"/></svg></a>
    <nav class="side end" aria-label="More">
      <a href="https://github.com/swedishfrenchpress/felt">GitHub</a>
      <a href="https://feltwallet.com/donate">Donate</a>
    </nav>
  </div>
</header>

<main class="wrap">
  <section class="hero">
    <p class="kicker"><span class="kicker-cell" aria-hidden="true"></span>Signet faucet</p>
    <h1>Faucet is <span class="${headlineClass}">${headlineWord}</span></h1>
    <p class="lede">${escapeHtml(lede)}</p>
  </section>

  <section class="status-body" aria-label="Faucet status">
    <div class="strip-head">
      <span>Last 24 hours</span>
      <strong>${escapeHtml(uptimeLabel)}</strong>
    </div>
    <div class="cell-grid" role="img" aria-label="Faucet uptime over the last 24 hours, ${escapeHtml(uptimeLabel)}">
      ${cellsHtml}
    </div>
    <div class="strip-foot">
      <span>24 hours ago</span>
      <span>Now</span>
    </div>

    <dl class="numbers">
      <div class="num-balance">
        <dt>Balance</dt>
        <dd>${balanceHtml}</dd>
      </div>
      <div>
        <dt>Per claim</dt>
        <dd>${formatNumber(health.payoutSats)}<small>sats</small></dd>
      </div>
      <div>
        <dt>Payouts left</dt>
        <dd>${payoutsLeftText}</dd>
      </div>
    </dl>

    <div class="give-card">
      <div class="give-code"><canvas id="give-code" role="img" aria-label="QR code for Signet refill address"></canvas></div>
      <div class="give-side">
        <h2 class="give-name">Refill the faucet</h2>
        <p class="give-desc">Send Signet test coins here to keep the faucet stocked for felt users.</p>
        <p class="give-addr" id="give-addr">${addrGroupsHtml}</p>
        <button type="button" class="btn give-copy" id="give-copy"><span class="say">Copy address</span><span class="done">Copied</span></button>
      </div>
    </div>
  </section>
</main>

<footer>
  <div class="wrap foot-row">
    <span>felt Signet faucet</span>
    <div class="foot-links">
      <a href="/health">JSON health</a>
      <a href="https://mempool.space/signet/address/${encodeURIComponent(address)}" target="_blank" rel="noopener noreferrer">Explorer</a>
      <a href="https://feltwallet.com/">feltwallet.com</a>
    </div>
  </div>
</footer>

<script>
(function () {
  var ADDRESS = ${JSON.stringify(address)};
  var CODE = [${qrSide}, ${JSON.stringify(qrHex)}];
  var canvas = document.getElementById("give-code");
  var addrEl = document.getElementById("give-addr");
  var copy = document.getElementById("give-copy");
  var still = matchMedia("(prefers-reduced-motion: reduce)");

  // Cell-QR renderer aligned with website/donate: cached offscreen lattice,
  // radial entrance starting from scale(0.9) + opacity, and <= 300ms total.
  if (canvas && CODE[1]) {
    var ctx = canvas.getContext("2d");
    var QUIET = 4, CELL = 0.84, ROUND = 0.25, FAINT = 0.07;
    var GROW = 220, SPREAD = 80;
    var n = CODE[0], hex = CODE[1], lit = [];
    function inEye(r, c) { return (r < 7 && c < 7) || (r < 7 && c >= n - 7) || (r >= n - 7 && c < 7); }
    for (var r = 0; r < n; r++) for (var c = 0; c < n; c++) {
      if (inEye(r, c)) continue;
      var idx = r * n + c;
      if ((parseInt(hex[idx >> 2], 16) >> (3 - (idx & 3))) & 1) lit.push(r, c);
    }
    var k = lit.length / 2, p = 1 / (n + 2 * QUIET);
    var xs = new Float32Array(k), ys = new Float32Array(k), ranks = new Float32Array(k);
    for (var i = 0; i < k; i++) {
      var x = xs[i] = (lit[2 * i + 1] + QUIET + 0.5) * p;
      var y = ys[i] = (lit[2 * i] + QUIET + 0.5) * p;
      ranks[i] = Math.sqrt((x - 0.5) * (x - 0.5) + (y - 0.5) * (y - 0.5)) / (n * p * Math.SQRT1_2);
    }
    function square(path, x, y, s, rad) {
      path.moveTo(x + rad, y);
      path.arcTo(x + s, y, x + s, y + s, rad);
      path.arcTo(x + s, y + s, x, y + s, rad);
      path.arcTo(x, y + s, x, y, rad);
      path.arcTo(x, y, x + s, y, rad);
      path.closePath();
    }
    // Pre-render the static faint lattice and corner eyes once per canvas size
    // so animation frames never rebuild ~700 rounded-rect paths.
    var backdrop = document.createElement("canvas");
    function buildBackdrop(W) {
      backdrop.width = backdrop.height = W;
      var bctx = backdrop.getContext("2d");
      var step = p * W, side = CELL * step, rad = ROUND * step;
      bctx.fillStyle = "#000";
      bctx.globalAlpha = FAINT;
      bctx.beginPath();
      for (var row = 0; row < n; row++) for (var col = 0; col < n; col++) {
        if (inEye(row, col)) continue;
        square(bctx, (col + QUIET + 0.5) * step - side / 2, (row + QUIET + 0.5) * step - side / 2, side, rad);
      }
      bctx.fill();
      bctx.globalAlpha = 1;
      bctx.strokeStyle = "#000";
      bctx.lineWidth = step;
      [[QUIET * step, QUIET * step], [W - (QUIET + 7) * step, QUIET * step], [QUIET * step, W - (QUIET + 7) * step]].forEach(function (o) {
        bctx.beginPath();
        square(bctx, o[0] + 0.5 * step, o[1] + 0.5 * step, 6 * step, 1.7 * step);
        bctx.stroke();
        bctx.beginPath();
        square(bctx, o[0] + 2.08 * step, o[1] + 2.08 * step, 2.84 * step, 0.8 * step);
        bctx.fill();
      });
    }
    var start = null, raf = 0;
    function draw(now) {
      raf = 0;
      var W = canvas.width;
      if (!W) return;
      if (start === null) start = now;
      var elapsed = still.matches ? 1e9 : now - start;
      ctx.clearRect(0, 0, W, W);
      ctx.drawImage(backdrop, 0, 0);

      var step = p * W, side = CELL * step, rad = ROUND * step;
      ctx.fillStyle = "#000";
      var busy = false;
      var landed = false;
      ctx.beginPath();
      for (var j = 0; j < k; j++) {
        var u = (elapsed - ranks[j] * SPREAD) / GROW;
        if (u >= 1) {
          landed = true;
          square(ctx, xs[j] * W - side / 2, ys[j] * W - side / 2, side, rad);
        }
      }
      if (landed) { ctx.globalAlpha = 1; ctx.fill(); }

      // Active entering cells start from scale(0.9) + opacity rather than 0.
      for (var j2 = 0; j2 < k; j2++) {
        var u2 = (elapsed - ranks[j2] * SPREAD) / GROW;
        if (u2 <= 0) { busy = true; continue; }
        if (u2 >= 1) continue;
        busy = true;
        var e = 1 - Math.pow(1 - u2, 4);
        var s = side * (0.9 + 0.1 * e);
        ctx.globalAlpha = e;
        ctx.beginPath();
        square(ctx, xs[j2] * W - s / 2, ys[j2] * W - s / 2, s, s * ROUND / CELL);
        ctx.fill();
      }
      ctx.globalAlpha = 1;
      if (busy) raf = requestAnimationFrame(draw);
    }
    function resize() {
      var w = Math.round(canvas.clientWidth * Math.min(3, window.devicePixelRatio || 1));
      if (!w || w === canvas.width) return;
      canvas.width = canvas.height = w;
      buildBackdrop(w);
      if (raf) cancelAnimationFrame(raf);
      raf = requestAnimationFrame(draw);
    }
    resize();
    if ("ResizeObserver" in window) new ResizeObserver(resize).observe(canvas);
    addEventListener("resize", resize);
  }

  // Exact copy behavior from website/donate/index.html.
  if (copy && ADDRESS) {
    var timer;
    copy.addEventListener("click", function () {
      var done = function () {
        copy.classList.add("copied");
        clearTimeout(timer);
        timer = setTimeout(function () { copy.classList.remove("copied"); }, 1600);
      };
      var pick = function () {
        var range = document.createRange();
        range.selectNodeContents(addrEl);
        var sel = getSelection();
        sel.removeAllRanges();
        sel.addRange(range);
        var ok = false;
        try { ok = document.execCommand("copy"); } catch (e) {}
        if (ok) done();
      };
      if (navigator.clipboard) navigator.clipboard.writeText(ADDRESS).then(done, pick);
      else pick();
    });
  }
})();
</script>
</body>
</html>`;
}
