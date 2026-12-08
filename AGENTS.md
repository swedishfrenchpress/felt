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
- Never use middle dots (`·`, U+00B7) or bullet characters (`•`, U+2022) as inline separators in app UI copy. Use plain punctuation (commas, parentheses) or separate lines/rows instead.

## Platforms

- felt is being built natively for both iOS (`ios/`) and Android (`android/`).
- Use only native platform components (SwiftUI on iOS, Jetpack Compose on Android). Do not introduce cross-platform UI frameworks or web-based UI substitutes.
- Local Android release signing (`*.jks`, `*.keystore`, `android/keystore.properties`) is gitignored. Never commit keystores or signing credentials.

## Security fixes

When a task involves a vulnerability or an uncoordinated security fix, do not
describe the exploit in depth in anything public: PR titles or bodies, commit
messages, review comments, or code comments. Keep the public summary high-level
(state that a security issue was fixed) and leave out reproduction steps, proofs
of concept, root-cause specifics, and attack paths.

Until a fix has been released and disclosure has been coordinated, send the
detailed write-up to the security contact listed under "Reporting a Vulnerability"
in `SECURITY.md`.
