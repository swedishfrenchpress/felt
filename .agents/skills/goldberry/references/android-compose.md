# Android with Compose and instrumented tests

How to build the explorer in an Android instrumented-test source set. Written for Jetpack Compose; notes for View-based apps are at the end.

## Contents

- File layout
- Snapshot from the semantics tree
- Actions
- Frame metrics per step
- Crash capture
- Opt-in and arguments
- Environment matrix
- Where output goes
- View-based apps
- Things that bite

## File layout

```
app/src/androidTest/java/<package>/ui/explorer/
  ExplorerModel.kt             node, snapshot, action, violation, trace record, frame recorder, trace writer
  ExplorerInvariants.kt        the checker
  ExplorerActionGenerator.kt   planner, weights, input pools, deny list
  ExplorerTest.kt              opt-in tests: random walk, scripted audits, sweeps
app/src/androidTest/java/<package>/ui/journeys/
  ExplorerReproJourneyTest.kt  always-on shrunk tests, next to the project's other journeys
```

Use `kotlin.random.Random(seed)` for the generator. It is seedable and deterministic for a given seed, so there is no need to write one.

## Snapshot from the semantics tree

With a Compose test rule, fetch the roots and walk children:

```kotlin
val roots = compose.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes()
```

Take both trees each step:

- The **merged** tree (`useUnmergedTree = false`) is what accessibility services see. Use it for clickable controls, overlap and trait checks.
- The **unmerged** tree is every text node as written. Use it for copy checks, truncation and placeholder text, because merging joins strings together.

From each `SemanticsNode` read `boundsInRoot` and, from `config`: `Text`, `EditableText`, `ContentDescription`, `TestTag`, `Role`, `OnClick`, `Disabled`, `Selected`, `ProgressBarRangeInfo`, and the scroll actions. Flatten into plain data classes with an id and a parent id.

There is usually more than one root when a dialog, bottom sheet or popup is showing. Work out which root is the modal from its content (a dialog or sheet tag, or the root that does not contain the screen tag) rather than from its position in the list, and mark nodes in the other roots as behind it.

Identify the screen by a known set of screen-level test tags; fall back to `unknown`. The signature is that tag, the modal tag if any, whether an editable field is focused, and the first few clickable tags.

## Actions

- Tap: `compose.onNodeWithTag(tag, useUnmergedTree = true).performClick()` when the tag is unique, otherwise a touch input at the node's centre.
- Double tap race: two `UiDevice.click(x, y)` calls at the node's centre about 45 ms apart. Compose's own `performClick()` waits for idle before each click, which hides exactly the race you are trying to provoke.
- Type: `performTextReplacement` for the hostile input pools, then sometimes `performImeAction()`.
- Scroll: `performTouchInput { swipeUp() }` on the first scrollable node.
- Back: `UiDevice.pressBack()` so it goes through the real system path, including predictive back handling.
- Recreate: `activityScenario.recreate()`, then reattach anything that held the old activity. This is the highest-yield chaos action on Android; it finds every `remember` that should have been `rememberSaveable`.
- Rotation: `UiDevice.setOrientationLeft()` and `setOrientationNatural()`, if the app supports landscape.
- Wait: `compose.waitForIdle()` after each action, with a short extra pause for work that happens off the Compose clock.

## Frame metrics per step

Attach a listener to the activity's window for the whole run and summarise per step:

```kotlin
val listener = Window.OnFrameMetricsAvailableListener { _, m, _ ->
    val totalMs = m.getMetric(FrameMetrics.TOTAL_DURATION) / 1_000_000.0
    val layoutMs = m.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION) / 1_000_000.0
    val drawMs = m.getMetric(FrameMetrics.DRAW_DURATION) / 1_000_000.0
    val syncMs = m.getMetric(FrameMetrics.SYNC_DURATION) / 1_000_000.0
    val animMs = m.getMetric(FrameMetrics.ANIMATION_DURATION) / 1_000_000.0
    val delayMs = m.getMetric(FrameMetrics.UNKNOWN_DELAY_DURATION) / 1_000_000.0
    val renderMs = (m.getMetric(FrameMetrics.COMMAND_ISSUE_DURATION) +
        m.getMetric(FrameMetrics.SWAP_BUFFERS_DURATION)) / 1_000_000.0
    val firstDraw = m.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 1L
    // append a sample to a thread-safe buffer
}
window.addOnFrameMetricsAvailableListener(listener, Handler(handlerThread.looper))
```

At each step drain the buffer into a summary: frame count, p95, max, how many frames exceeded 32 ms, how many reached 700 ms, and the maximum of each sub-duration. The sub-durations are what make a hitch actionable: high draw time with many allocations points at a draw lambda, high layout time at measurement work, high render time (issuing commands and swapping buffers) at a blur or an offscreen layer. From API 31 there is also `FrameMetrics.GPU_DURATION` for time spent on the GPU itself.

Remove the listener on teardown and re-add it after `recreate()`, because the window changes. The listener only sees the window it is attached to; dialogs and some sheets draw in their own window and are not counted.

`adb shell dumpsys gfxinfo <package> framestats` is a useful cross-check from the host. For numbers worth quoting, use a macrobenchmark on a release-like build; debug builds are much slower and the gap is not constant.

## Crash capture

An instrumented test runs in the app's own process. A crash on the main thread therefore ends the test run as well, and `am instrument` prints `Process crashed`. Treat that line as the crash signal, and read the last line of the trace to see which action caused it. This is why the trace writer must flush after every step.

Wrapping the default uncaught exception handler is still worth doing: it logs the throwable with your tag before the process goes down, and it lets the alive property record crashes on background threads that do not kill the process. Restore the previous handler in teardown.

```kotlin
val previous = Thread.getDefaultUncaughtExceptionHandler()
Thread.setDefaultUncaughtExceptionHandler { t, e ->
    crash.compareAndSet(null, e)
    Log.e(TAG, "Uncaught exception on ${t.name}", e)
    previous?.uncaughtException(t, e)
}
```

`adb logcat -b crash` from the host shows the stack afterwards, including native crashes.

## Opt-in and arguments

Keep the explorer out of ordinary connected-test runs. Either use the project's existing tier annotation if it has one, or assume on an instrumentation argument:

```kotlin
private val args get() = InstrumentationRegistry.getArguments()

@Before fun optIn() {
    Assume.assumeTrue(args.getString("explorer") == "1")
}
```

Run it directly with `am instrument`, which avoids Gradle reinstalling between seeds:

```bash
./gradlew :app:installDebug :app:installDebugAndroidTest
adb shell am instrument -w \
  -e class <package>.ui.explorer.ExplorerTest#exploreWallet \
  -e explorer 1 -e explorerSeed 101 -e explorerSteps 70 \
  <applicationId>.test/<test runner class>
```

Read `explorerSeed` and `explorerSteps` from the same arguments bundle.

## Environment matrix

These are system settings, so on a physical device read `device-care.md` first and record the original values. With more than one device or emulator attached, pass `-s <serial>` to every `adb` command.

- **Text size**: `adb shell settings put system font_scale 1.5` (try 1.0, 1.5, 2.0).
- **Dark mode**: `adb shell cmd uimode night yes` or `no`.
- **Animations**: `adb shell settings put global animator_duration_scale 0` (also `transition_animation_scale` and `window_animation_scale`). Zero for sweeps, one for the performance pass. Zero is also the closest thing to a reduced-motion setting, and apps that read the animator scale will take their reduced path.
- **Rotation**: `adb shell settings put system accelerometer_rotation 0` then `user_rotation 0` or `1`.
- **Screen size**: an emulator with a small profile alongside the physical device.
- **Local backend**: `adb reverse tcp:<port> tcp:<port>` lets the device reach a server on the host as localhost.

Each setting change restarts or reconfigures the activity. Launch a fresh run per environment rather than changing settings mid-walk, unless a configuration change mid-flow is the thing being tested.

## Where output goes

Write traces and screenshots under the target app's external files directory (`context.getExternalFilesDir(null)`, falling back to `filesDir`) and pull them afterwards:

```bash
adb pull /sdcard/Android/data/<applicationId>/files/explorer ./explorer-out
```

Take screenshots with `UiDevice.takeScreenshot(file)` so sheets and dialogs in other windows are included.

## View-based apps

Without Compose, read the tree with UI Automator: `UiDevice.dumpWindowHierarchy` or `AccessibilityNodeInfo` from the instrumentation's `UiAutomation`. Nodes carry class name, text, content description, resource id, bounds and clickable and enabled flags, which is everything the properties need. Act through `UiDevice.click(x, y)`. The frame metrics listener works the same.

## Things that bite

- A `Disabled` clickable still has `OnClick`. Filter on both.
- Tapping empty space in a pinned header can fall through to a row scrolled underneath it. Tap a few non-control points on screens with overlays and assert the screen did not change.
- Tapping the tab you are already under, from a pushed sub-screen, should pop to that tab's root. This is a common silent no-op.
- Back with the keyboard open only closes the keyboard. Exempt that from the Back property.
- `waitForIdle()` does not wait for coroutines on other dispatchers or for network. A screen can look stuck for a step or two legitimately; that is why the stuck property counts consecutive steps.
- If the debug build has no distinct application id, the explorer is running against the same install the user uses. Stop and raise it.
