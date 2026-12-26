import SwiftUI

/// Settings, Licenses: felt's own code license, its brand and trademark notice,
/// and the open-source attributions required by its dependencies.
struct LicensesView: View {
    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 0) {
                SettingsSectionGroup("felt") {
                    VStack(alignment: .leading, spacing: 10) {
                        Text("Copyright 2026 swedishfrenchpress. felt's source code is licensed under the Apache License, Version 2.0.")
                            .font(.subheadline)
                            .foregroundStyle(.primary)

                        Text("The felt and felt wallet names, logos, app icons, and related brand assets are trademarks and copyrighted works with all rights reserved, and are not covered by the Apache License 2.0. Forks and redistributions must use a distinct name and icon.")
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, 4)
                    .padding(.top, 4)
                    .padding(.bottom, 12)

                    licenseRow(
                        title: "Apache License 2.0",
                        subtitle: "Source code license",
                        identifier: "licenses-apache-2",
                        bodyText: LicenseTexts.apache2
                    )

                    licenseRow(
                        title: "Trademarks & Brand",
                        subtitle: "All rights reserved",
                        identifier: "licenses-trademarks",
                        bodyText: LicenseTexts.trademarks
                    )
                }

                SettingsSectionGroup("Open Source") {
                    ForEach(LicenseTexts.thirdParty) { item in
                        licenseRow(
                            title: item.name,
                            subtitle: item.licenseSummary,
                            identifier: "licenses-\(item.id)",
                            bodyText: item.notice
                        )
                    }
                }
            }
            .padding(.horizontal)
            .padding(.bottom, 32)
            .frame(maxWidth: 720)
            .frame(maxWidth: .infinity)
        }
        .screenTitle("Licenses")
        .bareBackButton()
        .navigationBarTitleDisplayMode(.inline)
        .toolbarBackground(.hidden, for: .navigationBar)
        .accessibilityIdentifier("licenses-screen")
    }

    private func licenseRow(
        title: String,
        subtitle: String,
        identifier: String,
        bodyText: String
    ) -> some View {
        NavigationLink {
            LicenseTextView(title: title, text: bodyText)
        } label: {
            HStack(spacing: 12) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(title)
                        .font(.body)
                        .foregroundStyle(.primary)
                    Text(subtitle)
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
                .frame(maxWidth: .infinity, alignment: .leading)

                RowMarkView(mark: .page)
            }
            .padding(.horizontal, 4)
            .padding(.vertical, 12)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .simultaneousGesture(TapGesture().onEnded { HapticFeedback.selection() })
        .accessibilityIdentifier(identifier)
    }
}

/// Full text reader for a single license or trademark notice.
private struct LicenseTextView: View {
    let title: String
    let text: String

    var body: some View {
        ScrollView {
            Text(text)
                .font(.footnote)
                .foregroundStyle(.primary)
                .lineSpacing(3)
                .textSelection(.enabled)
                .frame(maxWidth: 720, alignment: .leading)
                .padding(.horizontal, 20)
                .padding(.top, 12)
                .padding(.bottom, 32)
                .frame(maxWidth: .infinity)
        }
        .screenTitle(title)
        .bareBackButton()
        .navigationBarTitleDisplayMode(.inline)
        .toolbarBackground(.hidden, for: .navigationBar)
        .accessibilityIdentifier("license-detail-screen")
    }
}

private struct ThirdPartyLicense: Identifiable {
    let id: String
    let name: String
    let licenseSummary: String
    let notice: String
}

private enum LicenseTexts {
    static let thirdParty: [ThirdPartyLicense] = [
        ThirdPartyLicense(
            id: "bdk",
            name: "Bitcoin Dev Kit",
            licenseSummary: "MIT or Apache License 2.0",
            notice: """
            Bitcoin Dev Kit (bdk-swift)
            https://github.com/bitcoindevkit/bdk-swift

            Dual-licensed under the MIT License and the Apache License, Version 2.0.
            """
        ),
        ThirdPartyLicense(
            id: "shrincsnet-bdk",
            name: "SHRINCSnet's Bitcoin Dev Kit",
            licenseSummary: "MIT or Apache License 2.0",
            notice: """
            SHRINCSnet's fork of Bitcoin Dev Kit's wallet (bdk_wallet, with bdk_shrincs and bdk_p521), which keeps count of and makes the wallet's SHRINCS signatures on SHRINCSnet.
            https://github.com/shrincsnet/bdk-dev

            Dual-licensed under the MIT License and the Apache License, Version 2.0.

            It is built with SHRINCSnet's fork of rust-miniscript (https://github.com/shrincsnet/rust-miniscript-dev), which is dedicated to the public domain under CC0 1.0.

            felt is independent of SHRINCSnet and of the SHRINCS proposal's authors, and is not endorsed, reviewed or approved by them.
            """
        ),
        ThirdPartyLicense(
            id: "cashu-me",
            name: "Cashu Me",
            licenseSummary: "MIT License",
            notice: """
            Portions of the user interface are derived from Cashu Me (https://github.com/cashubtc/wallet).

            MIT License

            Copyright (c) 2026 cashubtc

            \(mitBody)
            """
        ),
        ThirdPartyLicense(
            id: "secp256k1",
            name: "bitcoin-core/secp256k1",
            licenseSummary: "MIT License",
            notice: """
            https://github.com/bitcoin-core/secp256k1

            Copyright (c) 2013 Pieter Wuille

            \(mitBody)
            """
        ),
        ThirdPartyLicense(
            id: "ittybitty-wrap",
            name: "ittybitty/wrap",
            licenseSummary: "MIT License",
            notice: """
            Onboarding ribbon shader adapted from ittybitty/wrap by Blake (https://ittybitty.dev/shaders/wrap).

            MIT License

            Copyright (c) 2026 Blake

            \(mitBody)
            """
        ),
    ]

    static let trademarks = """
    Copyright 2026 swedishfrenchpress. All rights reserved.

    felt's source code is licensed under the Apache License, Version 2.0. felt's brand is not.

    Section 6 of the Apache License 2.0 explicitly excludes any grant of trademark, trade name, or product name rights. In addition, the felt and felt wallet names, the Squared f app icon, all alternate app icons, logos, wordmarks, website brand assets, the feltwallet.com domain, and the com.swedishfrenchpress.felt bundle identifier are excluded from the Apache License 2.0 and remain all rights reserved.

    Forks and redistributions

    You are free to fork, modify, and redistribute felt's source code under the Apache License 2.0, provided that you use your own brand. You must choose a distinct name (not felt, felt wallet, or anything confusingly similar), replace all felt app icons and logos with your own artwork, change the bundle identifier and domain references, and retain the LICENSE and NOTICE files.

    Nominative use

    You may truthfully refer to felt in plain text to describe the origin of your code or discuss the project, such as "based on the open-source code of felt", as long as you do not imply affiliation, sponsorship, or endorsement.
    """

    private static let mitBody = """
    Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated documentation files (the "Software"), to deal in the Software without restriction, including without limitation the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and to permit persons to whom the Software is furnished to do so, subject to the following conditions:

    The above copyright notice and this permission notice shall be included in all copies or substantial portions of the Software.

    THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
    """

    static let apache2 = """
    Apache License
    Version 2.0, January 2004
    http://www.apache.org/licenses/

    TERMS AND CONDITIONS FOR USE, REPRODUCTION, AND DISTRIBUTION

    1. Definitions.

    "License" shall mean the terms and conditions for use, reproduction, and distribution as defined by Sections 1 through 9 of this document.

    "Licensor" shall mean the copyright owner or entity authorized by the copyright owner that is granting the License.

    "Legal Entity" shall mean the union of the acting entity and all other entities that control, are controlled by, or are under common control with that entity. For the purposes of this definition, "control" means (i) the power, direct or indirect, to cause the direction or management of such entity, whether by contract or otherwise, or (ii) ownership of fifty percent (50%) or more of the outstanding shares, or (iii) beneficial ownership of such entity.

    "You" (or "Your") shall mean an individual or Legal Entity exercising permissions granted by this License.

    "Source" form shall mean the preferred form for making modifications, including but not limited to software source code, documentation source, and configuration files.

    "Object" form shall mean any form resulting from mechanical transformation or translation of a Source form, including but not limited to compiled object code, generated documentation, and conversions to other media types.

    "Work" shall mean the work of authorship, whether in Source or Object form, made available under the License, as indicated by a copyright notice that is included in or attached to the work (an example is provided in the Appendix below).

    "Derivative Works" shall mean any work, whether in Source or Object form, that is based on (or derived from) the Work and for which the editorial revisions, annotations, elaborations, or other modifications represent, as a whole, an original work of authorship. For the purposes of this License, Derivative Works shall not include works that remain separable from, or merely link (or bind by name) to the interfaces of, the Work and Derivative Works thereof.

    "Contribution" shall mean any work of authorship, including the original version of the Work and any modifications or additions to that Work or Derivative Works thereof, that is intentionally submitted to Licensor for inclusion in the Work by the copyright owner or by an individual or Legal Entity authorized to submit on behalf of the copyright owner. For the purposes of this definition, "submitted" means any form of electronic, verbal, or written communication sent to the Licensor or its representatives, including but not limited to communication on electronic mailing lists, source code control systems, and issue tracking systems that are managed by, or on behalf of, the Licensor for the purpose of discussing and improving the Work, but excluding communication that is conspicuously marked or otherwise designated in writing by the copyright owner as "Not a Contribution."

    "Contributor" shall mean Licensor and any individual or Legal Entity on behalf of whom a Contribution has been received by Licensor and subsequently incorporated within the Work.

    2. Grant of Copyright License. Subject to the terms and conditions of this License, each Contributor hereby grants to You a perpetual, worldwide, non-exclusive, no-charge, royalty-free, irrevocable copyright license to reproduce, prepare Derivative Works of, publicly display, publicly perform, sublicense, and distribute the Work and such Derivative Works in Source or Object form.

    3. Grant of Patent License. Subject to the terms and conditions of this License, each Contributor hereby grants to You a perpetual, worldwide, non-exclusive, no-charge, royalty-free, irrevocable (except as stated in this section) patent license to make, have made, use, offer to sell, sell, import, and otherwise transfer the Work, where such license applies only to those patent claims licensable by such Contributor that are necessarily infringed by their Contribution(s) alone or by combination of their Contribution(s) with the Work to which such Contribution(s) was submitted. If You institute patent litigation against any entity (including a cross-claim or counterclaim in a lawsuit) alleging that the Work or a Contribution incorporated within the Work constitutes direct or contributory patent infringement, then any patent licenses granted to You under this License for that Work shall terminate as of the date such litigation is filed.

    4. Redistribution. You may reproduce and distribute copies of the Work or Derivative Works thereof in any medium, with or without modifications, and in Source or Object form, provided that You meet the following conditions:

    (a) You must give any other recipients of the Work or Derivative Works a copy of this License; and

    (b) You must cause any modified files to carry prominent notices stating that You changed the files; and

    (c) You must retain, in the Source form of any Derivative Works that You distribute, all copyright, patent, trademark, and attribution notices from the Source form of the Work, excluding those notices that do not pertain to any part of the Derivative Works; and

    (d) If the Work includes a "NOTICE" text file as part of its distribution, then any Derivative Works that You distribute must include a readable copy of the attribution notices contained within such NOTICE file, excluding those notices that do not pertain to any part of the Derivative Works, in at least one of the following places: within a NOTICE text file distributed as part of the Derivative Works; within the Source form or documentation, if provided along with the Derivative Works; or, within a display generated by the Derivative Works, if and wherever such third-party notices normally appear. The contents of the NOTICE file are for informational purposes only and do not modify the License. You may add Your own attribution notices within Derivative Works that You distribute, alongside or as an addendum to the NOTICE text file from the Work, provided that such additional attribution notices cannot be construed as modifying the License.

    You may add Your own copyright statement to Your modifications and may provide additional or different license terms and conditions for use, reproduction, or distribution of Your modifications, or for any such Derivative Works as a whole, provided Your use, reproduction, and distribution of the Work otherwise complies with the conditions stated in this License.

    5. Submission of Contributions. Unless You explicitly state otherwise, any Contribution intentionally submitted for inclusion in the Work by You to the Licensor shall be under the terms and conditions of this License, without any additional terms or conditions. Notwithstanding the above, nothing herein shall supersede or modify the terms of any separate license agreement you may have executed with Licensor regarding such Contributions.

    6. Trademarks. This License does not grant permission to use the trade names, trademarks, service marks, or product names of the Licensor, except as required for reasonable and customary use in describing the origin of the Work and reproducing the content of the NOTICE file.

    7. Disclaimer of Warranty. Unless required by applicable law or agreed to in writing, Licensor provides the Work (and each Contributor provides its Contributions) on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied, including without limitation the rights of TITLE, NON-INFRINGEMENT, MERCHANTABILITY, or FITNESS FOR A PARTICULAR PURPOSE. You are solely responsible for determining the appropriateness of using or redistributing the Work and assume any risks associated with Your exercise of permissions granted under this License.

    8. Limitation of Liability. In no event and under no legal theory, whether in tort (including negligence), contract, or otherwise, unless required by applicable law (such as applicable legal requirements) or agreed to in writing, shall any Contributor be liable to You for damages, including any direct, indirect, special, incidental, or consequential damages of any character arising as a result of this License or out of the use or inability to use the Work (including but not limited to damages for loss of goodwill, work stoppage, computer failure or malfunction, or any and all other commercial damages or losses), even if such Contributor has been advised of the possibility of such damages.

    9. Accepting Warranty or Additional Liability. While redistributing the Work or Derivative Works thereof, You may choose to offer, and charge a fee for, acceptance of support, warranty, or indemnity liability obligations and/or rights consistent with this License. However, in accepting such obligations, You may act only on Your own behalf and on Your sole responsibility, and not on behalf of any other Contributor, and only if You agree to indemnify, defend, and hold each Contributor harmless for any liability incurred by, or claims asserted against, such Contributor by reason of your accepting any such warranty or indemnity liability.

    END OF TERMS AND CONDITIONS
    """
}
