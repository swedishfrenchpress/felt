import CSecp256k1
import Foundation

/// The four things the vault needs from the secp256k1 curve, done by
/// bitcoin-core/secp256k1: verify a signature, recover the key a signature
/// verifies under, sign with an ordinary key, and turn a secret key into its
/// public key.
enum Curve {
    // The library's own flag values (secp256k1.h). Swift does not import these macros.
    private static let contextNone: UInt32 = 1          // SECP256K1_CONTEXT_NONE
    private static let compressed: UInt32 = 258         // SECP256K1_EC_COMPRESSED

    /// One context for the process. After it is made it is only read, which
    /// the library allows from any number of threads.
    private static let context: OpaquePointer = {
        guard let context = secp256k1_context_create(contextNone) else {
            fatalError("secp256k1 could not make a context")
        }
        // Blinds the secret-key multiplication in signing against side channels.
        var seed = [UInt8](repeating: 0, count: 32)
        var generator = SystemRandomNumberGenerator()
        for i in seed.indices { seed[i] = UInt8.random(in: .min ... .max, using: &generator) }
        _ = secp256k1_context_randomize(context, seed)
        return context
    }()

    /// True when the signature (r, s) verifies for the 32-byte digest under a
    /// 33-byte compressed public key. A signature with s above (q - 1) / 2 is
    /// refused, as Bitcoin's relay rules refuse it.
    static func verify(r: U256, s: U256, digest: [UInt8], publicKey: [UInt8]) -> Bool {
        guard digest.count == 32, publicKey.count == 33 else { return false }
        var key = secp256k1_pubkey()
        guard secp256k1_ec_pubkey_parse(context, &key, publicKey, publicKey.count) == 1 else { return false }
        var signature = secp256k1_ecdsa_signature()
        guard secp256k1_ecdsa_signature_parse_compact(context, &signature, r.bigEndianBytes + s.bigEndianBytes) == 1 else { return false }
        return secp256k1_ecdsa_verify(context, &signature, digest, &key) == 1
    }

    /// The public key under which (r, s) verifies for the digest, taking the
    /// signature's point to be the one with x = r and y of the given parity
    /// (0 even, 1 odd). Nil when there is no such key.
    ///
    /// This is r^-1 (s P - z G) for that point P: the keys A and B of a vault
    /// position are exactly this, for the two points +R and -R.
    static func recover(r: U256, s: U256, digest: [UInt8], yParity: Int32) -> [UInt8]? {
        guard digest.count == 32, yParity == 0 || yParity == 1 else { return nil }
        var signature = secp256k1_ecdsa_recoverable_signature()
        guard secp256k1_ecdsa_recoverable_signature_parse_compact(context, &signature, r.bigEndianBytes + s.bigEndianBytes, yParity) == 1 else { return nil }
        var key = secp256k1_pubkey()
        guard secp256k1_ecdsa_recover(context, &key, &signature, digest) == 1 else { return nil }
        return serialize(&key)
    }

    /// An ordinary ECDSA signature of the digest: deterministic (RFC 6979) and with low s.
    static func sign(digest: [UInt8], secretKey: [UInt8]) -> (r: U256, s: U256)? {
        guard digest.count == 32, secretKey.count == 32 else { return nil }
        var signature = secp256k1_ecdsa_signature()
        guard secp256k1_ecdsa_sign(context, &signature, digest, secretKey, nil, nil) == 1 else { return nil }
        var compact = [UInt8](repeating: 0, count: 64)
        guard secp256k1_ecdsa_signature_serialize_compact(context, &compact, &signature) == 1 else { return nil }
        guard let r = U256(bigEndian: compact[0..<32]), let s = U256(bigEndian: compact[32..<64]) else { return nil }
        return (r, s)
    }

    /// The 33-byte compressed public key of a secret key, or nil if the key is zero or not below q.
    static func publicKey(secretKey: [UInt8]) -> [UInt8]? {
        guard secretKey.count == 32 else { return nil }
        var key = secp256k1_pubkey()
        guard secp256k1_ec_pubkey_create(context, &key, secretKey) == 1 else { return nil }
        return serialize(&key)
    }

    /// True for a 33-byte encoding of a point on the curve.
    static func isValidCompressedKey(_ publicKey: [UInt8]) -> Bool {
        guard publicKey.count == 33, publicKey[0] == 2 || publicKey[0] == 3 else { return false }
        var key = secp256k1_pubkey()
        return secp256k1_ec_pubkey_parse(context, &key, publicKey, publicKey.count) == 1
    }

    private static func serialize(_ key: inout secp256k1_pubkey) -> [UInt8]? {
        var out = [UInt8](repeating: 0, count: 33)
        var length = out.count
        guard secp256k1_ec_pubkey_serialize(context, &out, &length, &key, compressed) == 1, length == 33 else { return nil }
        return out
    }
}

/// The public constants of the lock: the point R = G / 2 and its first coordinate r.
enum FixedPoint {
    /// kappa = 1/2 mod q = (q + 1) / 2. R = kappa G.
    static let kappa: U256 = Scalar.half + .one

    /// r, the x coordinate of R: the 21 bytes 3b78ce563f89a0ed9414f5aa28ad0d96d6795f9c63.
    /// A first number this short is what leaves room for the short signature T.
    static let r: U256 = computed.r

    /// 0 when R has an even y, 1 when odd.
    static let yParity: Int32 = computed.yParity

    /// r and the parity, computed by the library from kappa. A test pins r to the bytes above.
    private static let computed: (r: U256, yParity: Int32) = {
        guard let key = Curve.publicKey(secretKey: kappa.bigEndianBytes), let x = U256(bigEndian: key[1...]) else {
            fatalError("secp256k1 could not compute G / 2")
        }
        return (x, key[0] == 3 ? 1 : 0)
    }()
}
