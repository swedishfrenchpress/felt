# Property catalogue

Each property has an id, what it asserts, how to check it from a snapshot, and the false positives it produced in practice. The thresholds are starting points that worked on phone-sized screens; tune them per project.

Use these as defaults, the way Bombadil ships default properties for the web, then add the project's own.

## Contents

- Always properties: P1 to P7
- Over-time properties: P8, P9
- Across-an-action properties: P10, P11, P12
- Project-specific properties
- Severity
- Violation record

## Always properties

Checked on every snapshot.

### P1. The app is alive

The app process is running in the foreground and no uncaught exception was recorded since the last step.

- iOS: the application state is running in the foreground. The test runner is a separate process, so it survives the app crashing and can record it.
- Android: instrumented tests share the app's process, so a crash on the main thread usually takes the test down with it. The signal is `Process crashed` in the instrumentation output plus the last line of the trace, which is why the runner flushes every step. An exception handler can still catch and record crashes on background threads.
- When this fails, stop the walk. The last recorded action is the suspect. Nothing after a crash is meaningful.
- False positives: an action that legitimately leaves the app (a link to a browser, a share sheet). Keep those on the deny list rather than weakening the property.

### P2. The screen is not blank

At least one visible node inside the viewport is text, an image, or an interactive control with a real size (more than about 2 points each way).

- Ignore keyboard nodes when counting.
- False positives: a deliberate full-screen camera or canvas with no semantics. Allow by screen identifier.

### P3. No placeholder or corrupt text

No visible label or value contains `NaN`, `Infinity`, `Optional(`, `(null)`, a standalone `null`, `TODO`, `FIXME`, an unformatted template token such as `%@` or `{0}`, or a raw localisation key.

- Match `null` on word boundaries so ordinary words are not caught.
- False positives: user-entered text that happens to contain these. Skip editable field values, or only check labels.

### P4. Values that must stay whole are not truncated

Text that represents something the user must read exactly (money, a balance, a code, a count, a date) does not end in an ellipsis and does not break mid-number across lines.

- Detect by markers: a currency symbol or unit next to digits, plus `…` or `...`.
- Split combined accessibility labels on commas and newlines and test each clause separately. A row label often reads "amount, shortened address", and the shortened address is supposed to be shortened.
- Skip identifiers that are shortened by design (hashes, addresses, long ids). Recognise them by prefix or shape.
- Mid-number wraps do not show as an ellipsis. Catch them in the sweep by checking that such a text node is one line tall at each text size, or by reading its rendered value for newlines.

### P5. Nothing clips off the side

No visible text or control extends past the left or right edge of the viewport by more than about 2.5 points.

- Skip nodes inside horizontal scrollers, where running off the edge is the point.
- Skip container types (windows, scroll views, cells, bars); test leaves.
- Skip nodes that are entirely outside the viewport horizontally. Those are off-canvas placeholders, not clipping.
- Skip nodes that only poke in from above or below; vertical scrolling explains them.
- Skip while a system alert is showing.
- This is the property that finds the most at large text sizes.

### P6. Distinct controls do not overlap

No two enabled, visible, interactive controls intersect by more than a quarter of the smaller one's area, with an intersection at least 6 points each way.

- Skip pairs where one is an ancestor of the other.
- Skip pairs with nearly identical frames and the same identifier or text. Frameworks often expose one control as two nodes.
- Skip pairs where one is in a sheet and the other is behind it.
- Skip tab bar items, segmented control segments and navigation bar buttons, which the system lays out.
- Cap the pair check (for example at 80 candidates) so a long list does not make each step quadratic.
- Report each pair once per run, keyed by both identifiers.
- When it fires, look at the screenshot. Sometimes the bug is real overlap; sometimes it is an oversized hit area or a decorative layer that should have been hidden from accessibility. Both are worth fixing, for different reasons.

### P7. Interactive things are announced as interactive

A control the user can tap is exposed as a control (button, link, toggle) with a non-empty label.

- Android Compose: a node with a click action and neither a role nor a label.
- iOS: a snapshot does not say whether a view responds to taps, so check from the other side. Keep a list of identifiers the app treats as tappable (the planner already has one) and flag any that come back typed as plain text or a generic element.
- Easy to lose when a custom view collapses its children into one accessibility element.
- False positives: decorative tap targets that duplicate a labelled sibling. Prefer hiding those from accessibility over exempting them.

## Over-time properties

These need a few variables kept across steps.

### P8. Nothing stays stuck

Two forms:

- **Stuck loading.** A blocking loading state (a spinner with almost no other content, or an unidentified near-empty screen) does not persist for more than about 4 consecutive steps. Exempt long operations the app is known to be running, by reading that state from the UI.
- **Stuck modal.** The same sheet or dialog, with the same signature, is not still present after about 8 consecutive steps, given that the planner tries to escape after 4. This is the native form of Bombadil's "spinner is eventually hidden again".

### P9. Back works

After a Back action:

- If the screen before was a pushed screen with no modal and no keyboard, the screen after is different.
- If a modal was dismissed, the screen after is a known screen, not blank or unidentified.

False positives: Back with a text field focused often only closes the keyboard, which is correct. Check for an editable node before asserting.

## Across-an-action properties

These compare the snapshot before a deliberate action with the snapshot after.

### P10. Nothing moves unless the user moved it

When content appears or changes without the user acting on it (an error appears, a value finishes loading, a secondary label toggles), controls the user might be about to tap keep their frames, within about 1 point.

- Write these as explicit before and after checks at chosen moments, not in the random walk. The walk cannot tell a deliberate move from an accidental one.
- Good moments: validation errors appearing under a field, a "max" or "all" shortcut changing a value's width, a status line appearing, the same header on two sibling tabs.

### P11. State survives the lifecycle

After the app goes to the background and returns, or the activity is recreated, or the device rotates: the same screen is showing, and typed text, the selected filter, the scroll position and any open sheet are still there.

- On Android this finds state held in memory that should have been saved.
- Compare the screen signature and the values of editable fields before and after.

### P12. Frames stay in budget

During the step, no frame took longer than the device's frame budget by a wide margin.

- Budget is 1000 ms divided by the refresh rate: 16.7 ms at 60 Hz, 11.1 ms at 90 Hz, 8.3 ms at 120 Hz.
- Two tiers worked: a frozen frame (700 ms or more) is a high-severity violation; three or more frames over 32 ms with a worst frame over 65 ms is an informational hitch to investigate.
- Record where the time went (layout, draw, sync, GPU, animation, unexplained delay) so the finding points at a cause.
- The first frame of a new screen is always slow. Either skip frames flagged as first draw or expect them.
- Debug builds and simulators run slow. Use the numbers to compare before and after on one setup, and confirm anything important on a release-like build on real hardware.

## Project-specific properties

The properties above would hold for almost any app. The ones that find the most interesting bugs come from the project's own written rules. Look for sentences in product and design docs that say "always", "never" or "must", and turn each into a check. Examples of rules that became properties:

- "Amounts are never truncated" became P4 scoped to the app's currency formats.
- "Never use this separator character in copy" became a scan of every visible string for that character, with an exemption for masked secret fields.
- "Nothing moves unless you moved it" became the P10 checks.
- "Every screen has exactly one primary action" would become a count of primary-styled buttons per screen.

State-machine rules are the richest source. If the docs say a payment goes from pending to confirmed and never back, extract the status text each step and assert that the sequence only moves forward, the same way Bombadil's counter example only allows unchanged, plus one, or minus one.

## Severity

Use a small fixed scale so triage can sort:

- **Critical**: crash, blank screen, data shown wrong.
- **High**: stuck state, broken navigation, a control unreachable or covered, a must-stay-whole value truncated, frozen frame.
- **Medium**: clipping or overlap at an accessibility text size, lost state on lifecycle, missing accessibility trait.
- **Info**: frame hitches, cosmetic wraps, anything needing a human eye.

## Violation record

Keep the record small and serialisable so it goes straight into the trace:

```json
{
  "property": "P5",
  "severity": "medium",
  "summary": "Horizontal clipping outside viewport (button:confirm)",
  "details": "frame=(12.0,640.0 406.4x52.0) viewport=(0,0 393x852) rightOverflow=25.4",
  "screenSignature": "send-review|tab:send|sheet:1|kb:0|ctl:confirm,edit-fee"
}
```

Put the numbers in `details`. A violation that says how far something overflowed can be triaged from the trace alone.
