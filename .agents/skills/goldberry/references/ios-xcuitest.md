# iOS and macOS with XCUITest

How to build the explorer in an Xcode UI-test target. The same approach works for macOS apps.

## Contents

- File layout
- Seeded generator
- Snapshot in one call
- Acting on the snapshot
- Opt-in and configuration
- Environment matrix
- Performance
- Where output goes
- Simulators
- Things that bite

## File layout

Put the harness in its own folder inside the UI-test target and keep the pieces separate so each stays small:

```
AppUITests/Explorer/
  ExplorerPRNG.swift          seeded generator
  ExplorerSnapshot.swift      node record, snapshot, extractor, screen signature
  ExplorerProperties.swift    violation record and the pure checker
  ExplorerPlanner.swift       action record, weights, input pools, deny list
  ExplorerRunner.swift        the loop, trace writer, screenshots, action execution
  ExplorerUITests.swift       opt-in test methods: random walk, sweeps, layout shift, performance
  ExplorerRegressionUITests.swift   always-on shrunk tests
```

Follow the project's own naming. If the project generates its Xcode project from a spec file, check whether new files are picked up automatically before editing project files by hand.

## Seeded generator

Do not use `SystemRandomNumberGenerator`; it cannot be seeded. SplitMix64 is enough:

```swift
struct ExplorerPRNG {
    private var state: UInt64
    init(seed: UInt64) { state = seed == 0 ? 0x9E37_79B9_7F4A_7C15 : seed }

    mutating func nextUInt64() -> UInt64 {
        state &+= 0x9E37_79B9_7F4A_7C15
        var z = state
        z = (z ^ (z >> 30)) &* 0xBF58_476D_1CE4_E5B9
        z = (z ^ (z >> 27)) &* 0x94D0_49BB_1331_11EB
        return z ^ (z >> 31)
    }
    mutating func nextDouble() -> Double { Double(nextUInt64() >> 11) / Double(1 << 53) }
    mutating func chance(_ p: Double) -> Bool { nextDouble() < p }
    mutating func pick<T>(_ items: [T]) -> T? {
        items.isEmpty ? nil : items[Int(nextUInt64() % UInt64(items.count))]
    }
}
```

## Snapshot in one call

`try app.snapshot()` returns the whole element tree as an `XCUIElementSnapshot` in a single round trip. Walk its `children` yourself. This is the most important performance decision in the harness: querying `app.buttons`, `app.staticTexts` and so on, element by element, costs a round trip each and makes a step take many seconds.

Each snapshot node gives you `elementType`, `identifier`, `label`, `value`, `frame`, `isEnabled`, `isSelected` and `children`. While walking, pass context down so each flattened record knows where it sits:

- inside the keyboard (type `.keyboard`), so properties and the planner can ignore keys
- inside a tab bar, navigation bar or segmented control, which the system lays out
- inside a sheet, popover or alert
- inside a horizontal scroll view, detected by a scroll view whose content is wider than its frame or by a known identifier

Record a parent id on each node so the overlap property can skip ancestor pairs.

Guard the two ways a snapshot fails: the app is not in the foreground (return an empty snapshot with a signature like `NOT_FOREGROUND` and let the alive property fire), and `snapshot()` throws mid-transition (return a `SNAPSHOT_ERROR` signature and let the runner retry next step).

Build the screen signature from the last screen-level identifier seen, the selected tab, the navigation title, whether a sheet and a keyboard are present, and the identifiers of the first eight or so interactive controls in the viewport. Leave out anything that changes on its own, such as clock text or balances, or every step looks like a new screen.

## Acting on the snapshot

Tap by coordinate using the frame you already have, rather than re-querying the element:

```swift
let origin = app.coordinate(withNormalizedOffset: .zero)
origin.withOffset(CGVector(dx: node.frame.midX, dy: node.frame.midY)).tap()
```

Other actions:

- Rapid double tap: two `tap()` calls on the same coordinate back to back. Finds double-push and double-present bugs.
- Type: tap the field's coordinate, wait briefly, then `typeText` on the matching element. Clear first by typing delete keys for the current value's length.
- Scroll: `app.swipeUp()` and `app.swipeDown()`. Only offer swipe down after a swipe up on that screen.
- Dismiss sheet: press near the top of the sheet and drag to near the bottom.
- Back: tap the first navigation bar button if hittable, otherwise drag from the left edge.
- Background and foreground: `XCUIDevice.shared.press(.home)`, wait about a second, `app.activate()`.
- System alerts: they belong to springboard, not the app. Reach them through `XCUIApplication(bundleIdentifier: "com.apple.springboard")` or an interruption monitor.

After each action let the run loop spin for about a quarter of a second so state and navigation catch up before the next snapshot.

## Opt-in and configuration

Skip unless asked, so normal runs are unaffected:

```swift
override func setUpWithError() throws {
    guard ProcessInfo.processInfo.environment["APP_RUN_EXPLORER"] == "1" else {
        throw XCTSkip("Set TEST_RUNNER_APP_RUN_EXPLORER=1 to run the explorer.")
    }
}
```

`xcodebuild` forwards any environment variable prefixed `TEST_RUNNER_` to the test runner with the prefix removed. That is how seeds, step counts, text size, appearance and output directory reach the test:

```bash
TEST_RUNNER_APP_RUN_EXPLORER=1 \
TEST_RUNNER_APP_EXPLORER_SEEDS="101,202,303" \
TEST_RUNNER_APP_EXPLORER_STEPS="60" \
xcodebuild test -project App.xcodeproj -scheme App \
  -destination 'platform=iOS Simulator,id=<UDID>' \
  -only-testing:AppUITests/ExplorerUITests
```

Pass configuration to the app under test through `app.launchEnvironment` and `app.launchArguments`, reusing whatever hooks the project's existing UI tests use.

## Environment matrix

- **Text size.** Launch argument pair: `-UIPreferredContentSizeCategoryName` followed by a category such as `UICTContentSizeCategoryL`, `UICTContentSizeCategoryAccessibilityXL` or `UICTContentSizeCategoryAccessibilityXXXL`. It applies to that launch only, so nothing needs restoring.
- **Appearance.** `xcrun simctl ui <UDID> appearance dark` or `light`, set before launch.
- **Screen size.** Run the same tests on the smallest supported device and a current large one. Tag output file names with the device so the traces do not overwrite each other.
- **Motion.** If the app has a launch hook that disables or reduces animations, use it for sweeps (faster, and stable frames) and leave animations on for the performance pass. There is no dependable command-line switch for the system Reduce Motion setting; if the app has no hook, add one or skip this axis and say so.
- **Data.** Whatever sample-data hooks the project exposes, plus a real test backend for the flows that matter.

## Performance

Use `measure(metrics:options:)` around a scripted gesture on a heavy screen:

```swift
let metrics: [XCTMetric] = [
    XCTOSSignpostMetric.scrollDecelerationMetric,
    XCTCPUMetric(application: app),
    XCTMemoryMetric(application: app),
    XCTClockMetric(),
]
let options = XCTMeasureOptions()
options.iterationCount = 3
measure(metrics: metrics, options: options) {
    for _ in 0..<5 { app.swipeUp(velocity: .fast) }
    for _ in 0..<5 { app.swipeDown(velocity: .fast) }
}
```

`XCTOSSignpostMetric.navigationTransitionMetric` covers pushes and pops. Leave animations enabled for these tests.

Simulator numbers are not device numbers, and the signpost metrics for hitches may report little of use there. Memory, CPU and clock time still work, and they are useful for one thing: the same test on the same simulator before and after a change. Memory during fast scrolling is the most stable of them and pointed straight at a list that rebuilt its sections on every body evaluation. Confirm anything about dropped frames on a real device.

## Where output goes

On a simulator the test runner's `NSTemporaryDirectory()` is a real folder on the Mac, inside that simulator's data, so writing traces and screenshots under it and printing the path in the test log is enough to find them. Copy them out before deleting the simulator, because they go with it. Let an environment variable override the directory. On a physical device, attach files to the test with `XCTAttachment` and set its lifetime to keep always, then export them from the result bundle.

Never bake a home directory path into a default; it ends up in the repository.

## Simulators

Create a dedicated simulator for the run (`xcrun simctl create`) and address it by UDID. Sharing the simulator the user has open means fighting over its state, and addressing by name breaks when two devices share one. Delete it afterwards or say that you left it.

Two simulators can run two device sizes in parallel if each run uses its own test account and data.

## Things that bite

- `isHittable` on a live element is a round trip. Prefer the snapshot's frame and viewport intersection.
- Accessibility elements that collapse their children (`.accessibilityElement(children: .ignore)`) lose the button trait unless it is added back. The trait property finds these.
- Decorative layers that are not hidden from accessibility show up as overlapping or clipping nodes. That is a real finding: hide them.
- SwiftUI sometimes reports one control as two nodes with the same frame. The overlap property must skip those.
- A share sheet or Safari takes the app out of the foreground and ends the walk. Keep them on the deny list and visit each at most once in a scripted journey.
- After a crash the next launch may show a system dialog. Relaunch between seeds, not between steps.
- `typeText` can fail or drop characters when the simulator is set to use the Mac's hardware keyboard, because the software keyboard never appears. Turn that setting off for the dedicated simulator.
