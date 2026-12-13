import Foundation
import Security

/// Secure storage for the mnemonic seed phrase using iOS Keychain
final class KeychainService: SecureStorageProtocol, Sendable {
    private let serviceName: String
    private let mnemonicKey = StorageKeys.Secure.mnemonic

    /// Tests name a service of their own, so they never read or delete the
    /// seed of the wallet installed beside them.
    init(serviceName: String = "com.swedishfrenchpress.felt") {
        self.serviceName = serviceName
    }
    
    // MARK: - Mnemonic Operations
    
    /// Save mnemonic to Keychain
    func saveMnemonic(_ mnemonic: String) throws {
        try saveSecret(mnemonic, forKey: mnemonicKey)
    }
    
    /// Load mnemonic from Keychain
    func loadMnemonic() throws -> String? {
        try loadSecret(forKey: mnemonicKey)
    }
    
    /// Delete mnemonic from Keychain
    func deleteMnemonic() throws {
        try deleteSecret(forKey: mnemonicKey)
    }
    
    // MARK: - Generic Secure Storage

    func saveSecret(_ secret: String, forKey key: String) throws {
        guard let data = secret.data(using: .utf8) else {
            throw KeychainError.encodingFailed
        }

        let accessible: CFString = kSecAttrAccessibleWhenUnlockedThisDeviceOnly

        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: serviceName,
            kSecAttrAccount as String: key,
            kSecAttrSynchronizable as String: kCFBooleanFalse!
        ]

        let update: [String: Any] = [
            kSecValueData as String: data,
            kSecAttrAccessible as String: accessible
        ]

        let updateStatus = SecItemUpdate(query as CFDictionary, update as CFDictionary)
        if updateStatus == errSecSuccess {
            return
        }

        guard updateStatus == errSecItemNotFound else {
            throw KeychainError.saveFailed(updateStatus)
        }

        var addQuery = query
        addQuery[kSecValueData as String] = data
        addQuery[kSecAttrAccessible as String] = accessible

        let status = SecItemAdd(addQuery as CFDictionary, nil)

        guard status == errSecSuccess else {
            throw KeychainError.saveFailed(status)
        }
    }

    func loadSecret(forKey key: String) throws -> String? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: serviceName,
            kSecAttrAccount as String: key,
            kSecAttrSynchronizable as String: kCFBooleanFalse!,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne
        ]

        var result: AnyObject?
        let status = SecItemCopyMatching(query as CFDictionary, &result)
        
        if status == errSecItemNotFound {
            return nil
        }
        
        guard status == errSecSuccess else {
            throw KeychainError.loadFailed(status)
        }
        
        guard let data = result as? Data,
              let privateKey = String(data: data, encoding: .utf8) else {
            throw KeychainError.decodingFailed
        }
        
        return privateKey
    }

    func deleteSecret(forKey key: String) throws {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: serviceName,
            kSecAttrAccount as String: key,
            kSecAttrSynchronizable as String: kCFBooleanFalse!
        ]

        let status = SecItemDelete(query as CFDictionary)
        
        guard status == errSecSuccess || status == errSecItemNotFound else {
            throw KeychainError.deleteFailed(status)
        }
    }
    
    func hasSecret(forKey key: String) -> Bool {
        do {
            return try loadSecret(forKey: key) != nil
        } catch {
            return false
        }
    }
}

// MARK: - Errors

enum KeychainError: LocalizedError, Equatable {
    case encodingFailed
    case decodingFailed
    case saveFailed(OSStatus)
    case loadFailed(OSStatus)
    case deleteFailed(OSStatus)
    
    var errorDescription: String? {
        switch self {
        case .encodingFailed:
            return "Failed to encode the secret"
        case .decodingFailed:
            return "Failed to decode the secret"
        case .saveFailed(let status):
            return "Failed to save to Keychain (status: \(status))"
        case .loadFailed(let status):
            return "Failed to load from Keychain (status: \(status))"
        case .deleteFailed(let status):
            return "Failed to delete from Keychain (status: \(status))"
        }
    }
}
