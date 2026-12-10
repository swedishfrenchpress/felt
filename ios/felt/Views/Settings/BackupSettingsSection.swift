import SwiftUI

struct BackupSettingsSection: View {
    @EnvironmentObject var walletManager: WalletManager

    @Binding var showBackup: Bool

    var body: some View {
        LazyVStack(spacing: 0) {
            SettingsSectionGroup(nil) {
                Button {
                    showBackup = true
                } label: {
                    backupRestoreRow(
                        title: "Backup seed phrase",
                        subtitle: "View and copy your 12 recovery words.",
                        systemImage: "key"
                    )
                }
                .buttonStyle(.plain)

                NavigationLink {
                    RestoreWalletView()
                        .environmentObject(walletManager)
                } label: {
                    backupRestoreRow(
                        title: "Restore",
                        subtitle: "Restore a wallet from its 12 recovery words.",
                        systemImage: "arrow.counterclockwise"
                    )
                }
                .buttonStyle(.plain)

                NavigationLink {
                    ICloudBackupSettingsView()
                        .environmentObject(walletManager)
                } label: {
                    backupRestoreRow(
                        title: "iCloud Backup",
                        subtitle: walletManager.iCloudBackupEnabled
                            ? "On. Seed phrase synced to iCloud Keychain."
                            : "Keep a copy of your seed phrase in iCloud Keychain.",
                        systemImage: "icloud"
                    )
                }
                .buttonStyle(.plain)

                NavigationLink {
                    RescanWalletView()
                        .environmentObject(walletManager)
                } label: {
                    backupRestoreRow(
                        title: "Rescan wallet",
                        subtitle: "Look again for bitcoin sent to any of this wallet's addresses.",
                        systemImage: "magnifyingglass"
                    )
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("settings-rescan")
            }
        }
    }

    private func backupRestoreRow(title: String, subtitle: String, systemImage: String) -> some View {
        HStack(spacing: 14) {
            SettingsRowIcon(systemName: systemImage)

            VStack(alignment: .leading, spacing: 3) {
                Text(title)
                    .font(.body)
                    .foregroundStyle(.primary)
                Text(subtitle)
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .lineLimit(2)
            }

            Spacer(minLength: 8)

            Image(systemName: "chevron.right")
                .font(.caption.weight(.semibold))
                .foregroundStyle(.tertiary)
        }
        .padding(.horizontal, 4)
        .padding(.vertical, 14)
        .contentShape(Rectangle())
    }
}
