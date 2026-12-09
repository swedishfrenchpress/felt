# Looking after the device

A physical phone that someone has plugged in and walked away from is their phone, with their apps, their data and their settings on it. The audit borrows it. These rules exist so that the only trace left in the morning is the report.

## Before the run

1. **Pin the device.** Note its serial (`adb devices`) or identifier and pass it explicitly to every command for the rest of the run (`adb -s <serial> ...`). Check that it is authorised and unlocked while the user is still there.
2. **Confirm which install you will touch.** List installed packages or apps and find the build under test. It should have its own identifier, separate from the one the user really uses (for example a `.debug` suffix on Android, or a separate bundle id or a simulator on iOS). If the test build would overwrite or share data with the user's real install, stop and ask. Never clear data, uninstall or reinstall the real one.
3. **Record every setting you plan to change**, with its current value, before changing anything. Write them to a file in the run's output directory, not just into memory. A session can end unexpectedly, and whoever picks up needs the list.
4. **Tell the user what will change and that it will be restored.** This is question 4 when agreeing the run.

Android settings worth recording:

```bash
adb shell settings get system font_scale
adb shell settings get system screen_brightness
adb shell settings get system screen_brightness_mode
adb shell settings get system accelerometer_rotation
adb shell settings get system user_rotation
adb shell settings get global animator_duration_scale
adb shell settings get global transition_animation_scale
adb shell settings get global window_animation_scale
adb shell settings get global stay_on_while_plugged_in
adb shell cmd uimode night
adb reverse --list
```

## During the run

- **Keep it awake.** Once the screen locks, nothing can get past the lock screen and the run is over. On Android: `adb shell svc power stayon usb`. Lower the brightness at the same time (`adb shell settings put system screen_brightness_mode 0`, then `screen_brightness` to a low value), so the phone is not a lamp in a bedroom all night and the screen is spared.
- **Stay inside the app under test.** The deny list in the planner keeps the walk from leaving for a browser, a share sheet, system settings or another app. If a snapshot shows a different app in the foreground, bring the app under test back and note it.
- **Only test networks and test data.** A local server, a regtest or sandbox environment, a throwaway account. Never production credentials, never real money, never real messages to real people.
- **Do not grant new permissions or accept system prompts** beyond what the test needs. Dismiss them.
- **One job per device at a time.** Two instrumented runs on one phone corrupt each other's results.

## After the run

Restore every recorded value, then read each one back and compare. Do this before writing the final summary, so an interrupted session still leaves the phone right.

```bash
adb shell settings put system font_scale 1.0
adb shell cmd uimode night no
adb shell svc power stayon false
adb reverse --remove tcp:<port>
```

Use the recorded values, not these defaults. A user whose font scale was 1.15 wants 1.15 back. Two details:

- `settings get` prints `null` for a key that was never set. Restore those with `adb shell settings delete <namespace> <key>`, not by writing the word null.
- Night mode can be `auto` as well as `yes` or `no`. Put back whichever it was.

Also:

- Remove port forwards and reverses you added.
- Leave the test build installed unless asked otherwise, and say that you did.
- Stop any local servers you started, or say that they are still running.
- Put the restored values at the top of the report.

If something could not be restored, say so first and plainly, with the exact command for the user to run.

## Simulators and emulators

These are disposable, which changes the rules: create a dedicated one for the run, change what you like, and delete it or say it is still there. Do not borrow a simulator the user has open; its state is theirs too.

## A locked phone

If the device is locked when you need it, you cannot unlock it and should not try. Install and build steps still work over the cable; launching does not. Report that the app is installed and waiting, and ask the user to unlock.
