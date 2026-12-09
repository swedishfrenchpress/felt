---
name: goldberry
description: Run a Bombadil-style property-based audit of a native app's UI. Builds a seeded explorer inside the app's own UI-test framework that random-walks the real app, checks properties on every step (crashes, blank screens, clipped or overlapping controls, truncated values, stuck spinners, broken Back, layout shift, dropped frames), then turns each finding into a deterministic regression test and fixes it. Use this whenever the user wants to fuzz, monkey-test, stress, soak, or "audit overnight" an iOS, Android, macOS or other native app; mentions Bombadil, property-based testing or autonomous exploration for a UI that is not web; wants to hunt UI jank, layout bugs or state-machine bugs without hand-writing scripted tests; or wants to leave an agent finding and fixing bugs on a simulator or a plugged-in phone while they are away. For web and terminal UIs this skill points to the real Bombadil instead.
---

# Goldberry

A property-based UI audit for apps that [Bombadil](https://github.com/antithesishq/bombadil) cannot reach.

Bombadil, built by Antithesis, does property-based testing for web and terminal UIs. You state what must always be true, it explores the app in its own chaotic way, and it reports every state where a property broke. This skill carries that idea to native apps (SwiftUI, UIKit, Jetpack Compose, Android Views, and anything else with a readable accessibility tree) by building the same loop inside the platform's own UI-test framework. The ideas are Bombadil's. Nothing here is affiliated with or endorsed by Antithesis.

## First, check whether the real Bombadil fits

If the thing under test is a web app or a terminal UI, use Bombadil itself. It is faster, it has a real specification language with temporal operators, and it can reproduce and shrink traces for you. Point the user at the [Bombadil manual](https://antithesishq.github.io/bombadil/) and help them write a specification there. A hybrid app whose screens are mostly web views is usually better served by Bombadil against the web build.

Use this skill when the UI is native and the only way in is the platform's test framework.

## The loop

Bombadil runs this loop, and so does everything you build here:

1. Extract the current state of the UI.
2. Check every property against that state and record violations.
3. Pick the next action from what the state allows, and perform it.
4. Wait for the UI to settle.
5. Go back to 1.

How Bombadil's parts map onto a native app:

| Bombadil | Native equivalent |
| --- | --- |
| Specification file | A set of test files living in the app's UI-test target |
| Extractor | One snapshot of the accessibility or semantics tree per step: every node's type, text, identifier, frame and flags |
| `always(...)` property | A check run on every snapshot |
| `eventually(...)`, `next(...)`, `implies` | A check that keeps a little state across steps: before, action, after, and counters |
| Action generators, weighted | A planner that lists what is tappable or typeable right now and picks by weight |
| Trace and reproduce | A seeded random generator, plus a JSONL trace of every step |
| Shrink | Cutting the trace down by hand into the shortest scripted test that still fails |

One honest difference shapes everything else. A browser can take thousands of steps a minute. A native UI test takes roughly one to three seconds per step, so you cannot rely on volume. You get the value back with coverage-guided action picking, a wide environment matrix, and deterministic sweeps that walk every screen on purpose. The first run of this method found fifteen bugs with a few hundred random steps per platform; the sweeps and the matrix did as much of the finding as the walk.

## 1. Look around

Spend a few minutes finding what the project already gives you. It decides how much harness you need to write, and it lets you ask the user concrete questions in the next step.

- **Existing UI tests and helpers.** Base classes, robots, launch helpers. Build on them so your explorer launches the app the way the project's own tests do.
- **Launch hooks.** Environment variables or arguments that seed an account, pick sample data, disable animations, or open a component catalog directly. These are how you reach deep screens quickly and deterministically.
- **Stable identifiers.** Accessibility identifiers or test tags. They give good screen signatures and stable regression tests. Where they are missing, fall back to titles and labels. Adding identifiers to app code is a safe change with no behaviour, and worth doing for screens the explorer cannot tell apart.
- **Written rules.** Product docs, design docs, agent instruction files, a style guide. Every rule stated in prose ("amounts are never truncated", "nothing moves unless the user moved it", "never use this character in copy") is a property waiting to be checked. These project-specific properties find the bugs generic ones cannot.
- **Off-limits areas.** Files or systems the project marks as do-not-touch. Respect them during fixes and flag findings there for the user.
- **Build variants.** Whether the debug or test build has its own bundle or application identifier, so the user's installed copy is never touched.
- **Devices.** What is attached and booted. Note each device's serial or identifier and use it explicitly in every command from here on; a second device appearing later otherwise makes every command ambiguous.

## 2. Agree on the run

A long unattended run that changes code on someone's machine and drives their phone rests on five decisions. Each one changes what gets built, and a wrong guess costs the whole night.

Ask them in one message, numbered, each with your recommended answer first, phrased so the user can reply with a few digits or just "go". People asking for this are often on their way out the door; four round trips is three too many. If they are in a conversation and want to talk each one through, do that instead. Skip anything already answered.

1. **What they want to find when they return.** Find and fix (recommended): build a reusable explorer, run it, and for each real bug write a regression test, fix it, and re-verify. Or audit only: a report with screenshots and failing tests, no changes to app code.
2. **Which bug classes.** All three (recommended): behaviour and state (crashes, hangs, stuck screens, broken navigation, races, lifecycle), layout and copy (clipping, overlap, truncation, layout shift, large text, project copy rules), and performance (frame drops, allocation hot spots). Or a subset.
3. **What data and backend.** Recommend the realest stack you found in step 1 that is safe to hammer: a local test server, a test network, a sandbox account. Add seeded sample data for extremes that are slow to create for real (empty, typical, worst case, huge). Never production data or real money.
4. **Device logistics.** Which simulators or plugged-in devices, and whether system settings may be changed during the run (appearance, text size, rotation, keeping the screen awake) on the promise that everything is put back.
5. **Where autonomous edits stop.** Recommended: fix clear engineering bugs (crashes, navigation, clipping, overlap, lost state, missing accessibility traits, measurable performance waste) and flag anything that is a product or design decision. Work on a new branch, commit locally, and leave pushing and pull requests for the user to decide after review.

### Before the user leaves

If a physical device is involved and the user is about to go, do these while they are still there, because none can be fixed once they are asleep:

- The device shows as connected and authorised.
- It is unlocked. A locked phone cannot be launched into.
- Stay-awake is on and brightness is down (`references/device-care.md`).
- The test build installs and launches.

Tell them in one line what you are about to change on the device and that it will be restored.

## 3. Write the properties

Read `references/properties.md` for the full catalogue, the thresholds that worked, and the false positives each one produces. In short, there are three kinds:

- **Always.** Checked on every snapshot: the app is alive and in the foreground, the screen is not blank, no placeholder or corrupt text is visible, values that must stay whole are not truncated, nothing clips off the side of the screen, distinct controls do not overlap.
- **Over time.** Checked across steps: a blocking loading state ends within a bounded number of steps, Back leaves a pushed screen, a dismissed sheet leaves a known screen behind, the same modal is not stuck step after step.
- **Across an action.** Compare before and after one deliberate action: elements the user did not touch have not moved, state survives a background and foreground cycle or an activity recreation, every frame in the step stayed inside the frame budget.

Then add the project's own rules from step 1. Give each property a short stable id and a severity, because triage sorts by both.

Write each property strict first and loosen it only when a specific false positive shows up. The reverse order hides bugs: a property that starts loose never tells you what it missed.

## 4. Build the explorer

Before changing anything, run the project's existing test suites once and note what already fails. Otherwise an old failure gets blamed on your fixes at three in the morning.

Build the explorer in the app's own test target, in the project's own language, next to its existing UI tests. Platform detail is in `references/ios-xcuitest.md` and `references/android-compose.md`. The parts are the same everywhere:

- **Seeded random generator.** A generator you can seed and that you own: the language's seedable one where it has one, a few lines of SplitMix64 where it does not. Every random choice in the run comes from it, so a seed, a step count and a starting state name a run you can repeat.
- **Known starting state.** Each seed begins from a fresh launch into the same state: relaunch with the project's seeding hooks, or clear the test build's data. Without this a seed means nothing.
- **Snapshot extractor.** One call that reads the whole tree and flattens it into plain records: type, label, value, identifier, frame, enabled, selected, and context flags such as inside the keyboard, inside a tab bar, inside a sheet, inside a horizontal scroller. Derive a **screen signature** from the screen's identifier or title, the selected tab, whether a sheet or keyboard is up, and the first few control identifiers. The signature is how the planner knows it has been here before. Fetch the tree in one round trip; asking for elements one at a time is many times slower, and steps are the scarce resource.
- **Property checker.** A pure function from snapshot (and, for the temporal ones, the previous snapshot and the action) to a list of violations. Keeping it pure makes it usable from the random walk, from sweeps, and from regression tests.
- **Planner.** Lists candidate actions from the snapshot and picks one by weight. Weight untried controls on this screen far above tried ones, which is what makes a few hundred steps cover a whole app. When the signature has not changed for several steps, prefer an escape: close, back, dismiss, switch tab. Mix in the awkward things users do: a rapid double tap on a button, hostile text in fields, scrolling, sending the app to the background and back, recreating the activity or rotating mid-flow.
- **Input pools.** For each kind of field, a short list of inputs chosen to hurt: empty, whitespace only, far too long, the wrong format, a valid value for the wrong context, a paste with a trailing newline, text in another script. Whitespace-only input into a search field found a real bug on both platforms the first time this was run.
- **Deny list.** Controls the walk must not press: anything that deletes data, commits something irreversible, sends real messages or money, signs out, or leaves the app for a browser or a share sheet. An explorer that wipes its own test account ten steps in has wasted the run. Exercise those flows on purpose in scripted journeys instead.
- **Runner.** The loop itself: snapshot, check, pick, record, act, settle briefly. Append one JSON line per step and flush it (run id, seed, step, the git commit under test, signature, action with its reason, violations, screenshot path), so a crash still leaves the trace up to the step that caused it. Save a screenshot for every violation and for each screen signature seen for the first time. If another app has come to the front, bring the app under test back once and note it; if the app's process has died, stop the walk.
- **Opt-in switch.** Gate the explorer behind an environment variable, an argument or a test annotation so the project's normal test runs and CI skip it. It is long and deliberately chaotic. The regression tests it produces are the part that runs every time.

Traces and screenshots are run output, not source. Write them to a directory outside the repository or one that is ignored, and copy them somewhere durable before deleting a simulator. In the source you do commit, keep home paths, device names and usernames out of default paths and test names.

## 5. Sweeps: walk every screen on purpose

The random walk finds sequence bugs. Most layout bugs do not need a sequence, they need the right screen in the wrong conditions. So run the same property checker deterministically across a matrix:

- **Every screen**, reached directly through a component catalog or launch hook where the project has one, otherwise through short scripted journeys.
- **Data**: empty, typical, worst case (longest names, largest numbers, most digits), huge (a list with thousands of rows).
- **Text size**: default, one large setting, the largest accessibility setting.
- **Appearance**: light and dark, plus any in-app themes.
- **Screen size**: the smallest device the app supports and a current large one.
- **Motion**: animations on, and off or reduced where the platform or the app gives you a switch. If there is no reliable switch, skip it and say so in the report.

The largest text size on the smallest device with worst-case data is where most of the layout findings come from. If time is short, run that corner first.

Add two more deterministic passes:

- **Layout shift.** For the handful of moments where content appears or changes under the user (an error message showing, a value loading, a toggle flipping), record the frames of nearby controls before and after and assert they did not move. This has to be written per moment, because only you know what counts as the user's own action.
- **Performance.** On Android, attach a frame metrics listener during the walk so every step reports its slowest frame and where the time went. On iOS, measure scrolling a huge list and the main transitions with the test framework's metrics. Numbers from debug builds and simulators are good for before and after on the same setup, not as absolute truth. When a step is slow, read the code it exercised: the usual causes are objects allocated on every frame, work redone on every recomposition or body evaluation, and full-screen effects rebuilt per frame.

## 6. Run and triage

A plan for the time available, in this order:

1. A smoke run of twenty or thirty steps on one seed, to debug the harness and the properties.
2. Three or four seeds of fifty to a hundred steps each, per environment, most valuable environment first. Different seeds diverge early and cover more than one long seed.
3. The sweep, worst corner first.
4. Stop exploring when new seeds stop producing new screens or new violations, or when half the time is gone, whichever comes first. Fixing and verifying takes at least as long as finding.

Put every violation in one of three bins, and look at the screenshot before deciding. The tree can lie in both directions.

- **Real bug.** Goes to step 7.
- **Harness false positive.** The property is wrong about something legitimate: a masked password made of bullets, a shortened hash that is meant to be shortened, a parent and child control that overlap by design, a system alert you do not own. Fix the property narrowly, for that case only, and write down why in a comment. Then re-run, because the same seed will now walk a different path past that point.
- **Product or design call.** The behaviour is arguably intended, or fixing it changes the design. Do not fix it. Record it with the screenshot and the numbers for the report.

Expect the first run to be mostly false positives. That is the specification being debugged, and it is the reason for the smoke run.

Deduplicate by property id plus screen signature. One overlapping pair of buttons will otherwise show up forty times.

## 7. Shrink, fix, verify

For each real bug:

1. **Reproduce.** Re-run the same seed, step count and environment from the same starting state. If the app talks to a live backend the walk may not replay exactly, and that is fine; the trace still tells you the screen and the last few actions.
2. **Shrink by hand.** Write the shortest scripted test that still shows the violation: launch straight to the screen with a hook from step 1, set the environment, perform the one or two actions that matter, assert the property. Drop actions until removing one more makes it pass. Bombadil can do this search automatically on a trace; here you are the shrinker.
3. **Watch it fail.** Run the new test against the unfixed code. A regression test that has never been seen failing proves nothing.
4. **Fix** inside the boundary agreed in step 2. Keep the fix at the cause: a layout that cannot fit should be given a layout that can, not a smaller font.
5. **Verify.** The new test passes, the project's existing suites are no worse than the baseline, and a fresh explorer run with the original seeds plus a few new ones reports nothing for that property on that screen. Run the full sweep again at the end, because layout fixes for large text are good at breaking small text.

Put the shrunk tests in the always-on suite and name them for the behaviour they protect, not for the audit. They are the durable output of the whole exercise. The explorer finds a bug once; the regression test keeps it found.

Commit in reviewable pieces: the harness on its own, then fixes grouped by platform or area with their tests.

## 8. Restore and report

Put every device setting back and read each one back to check (`references/device-care.md`). Then write the report from `references/report-template.md` as your final message, or to a file if the user asked for one. It leads with the state of the user's device, because that is the first thing someone who lent you their phone overnight wants to know, then what was fixed, how it was verified, what was left for them to decide, and the exact commands to run the explorer again.

Report plainly. If a seed crashed the harness, if a platform was skipped, if a number came from a simulator, say so. Findings you chose not to fix are not failures; they are the part of the report the user most needs to read.

## Running unattended

Order the work so that stopping at any point still leaves something useful:

- Get one platform's explorer running end to end before polishing either.
- A device runs one job at a time. Write fixes while a run is going, but hold reinstalls until it finishes, then verify the batch.
- With two platforms, a second agent can take one. Give it this skill, the answers from step 2, its own device, its own test account and data, and its own output directory, so the two runs cannot collide.
- Commit as each piece is verified.
- Keep a running list of findings with their bin, so the report writes itself.
- Restore the device before the final summary, not after, in case the session ends early.

## Other platforms

The loop needs three things from a platform: a way to read the whole UI tree with frames, a way to send taps and text, and a way to launch the app in a known state. macOS apps work through the same test framework as iOS. Flutter, React Native and desktop toolkits work through their own integration-test drivers or the system accessibility API. The reference files cover the two platforms this was proven on; for anything else, keep the parts in step 4 and translate.

## Reference files

- `references/properties.md`: the property catalogue with thresholds and known false positives. Read before writing the checker.
- `references/ios-xcuitest.md`: building the explorer with XCUITest, simulators, text size and appearance, performance metrics.
- `references/android-compose.md`: building it with Compose and instrumented tests, frame metrics, adb settings.
- `references/device-care.md`: recording and restoring device state, keeping a phone awake, protecting the user's installed app. Read before touching a physical device.
- `references/report-template.md`: the structure of the final report.
