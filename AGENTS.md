# Repository agent guidance

- Never leak any personally identifiable information (PII) about the user or their computer, such as usernames, local file paths, device names, or IP addresses, through GitHub or Git activity, including commit messages and pull requests.
- Use `gh` for GitHub operations.
- Never override the Git author or committer identity to Codex.

## Project facts

- felt is an on-chain Bitcoin wallet built on the Bitcoin Dev Kit (BDK). The product description and the wallet rules both platforms follow are in `docs/product/PRODUCT.md`.
- The iOS Xcode project is generated from `ios/project.yml` with XcodeGen and uses synced folders. Never hand-edit `project.pbxproj`. Adding or removing a Swift file needs no project change; run `xcodegen generate` in `ios/` only after editing `project.yml`.
- Local signing lives in `ios/Config/Local.xcconfig`, which is gitignored. Never commit a team ID.

## Design

- Before building or changing UI, read `docs/product/DESIGN.md`.
- Never draw liquid chrome or any rendered 3D object (crystal ball, chrome padlock, reflective metal, roses reflected in a surface). That look is retired. felt's pictures are blocks and grid cells drawn in code, or SF Symbols. See The No-Chrome Rule in `docs/product/DESIGN.md` §7.

## Platforms: iOS only for now

- felt is being built for iOS only. Android is paused.
- Do not build, change, test or document Android work, and do not touch `android/` or `docs/android/`. Leave them exactly as they are.
- Do not ask whether a change should also be made on Android, and do not add Android follow-ups to `docs/product/ios-android-parity-checklist.md`. Mentions of Android in older docs describe the paused app; they are not tasks.
- Use only native iOS components. Do not introduce cross-platform UI frameworks or web-based UI substitutes.

## Security fixes

When a task involves a vulnerability or an uncoordinated security fix, do not
describe the exploit in depth in anything public: PR titles or bodies, commit
messages, review comments, or code comments. Keep the public summary high-level
(state that a security issue was fixed) and leave out reproduction steps, proofs
of concept, root-cause specifics, and attack paths.

Until a fix has been released and disclosure has been coordinated, send the
detailed write-up to the security contact listed under "Reporting a Vulnerability"
in `SECURITY.md`.
