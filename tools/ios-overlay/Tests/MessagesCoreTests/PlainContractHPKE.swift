// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import CryptoKit
import Foundation
@testable import MessagesCore

/// HPKE as RFC 9180 writes it, for the one suite of the protocol, with an ephemeral key that the caller gives. CryptoKit
/// always makes a new one, and then no file could be written twice the same. This is a second implementation and proves
/// nothing alone: every value it makes is opened by the pinned Swift, with CryptoKit, before it is written.
struct FixedHPKE {
    static let kem: UInt16 = 0x0020, kdf: UInt16 = 0x0001, aead: UInt16 = 0x0003

    let enc: Bytes32, ct: Data
    /// The steps between, so that a port that differs can see where.
    let sharedSecret: Data, key: Data, baseNonce: Data

    /// Mode base without `psk`, mode PSK with it. One message, sequence number 0, no associated data.
    init(sealing plain: Data, to recipient: Bytes32, info: Data, psk: (secret: Data, id: Data)? = nil, ephemeral: Data) throws {
        let e = try Curve25519.KeyAgreement.PrivateKey(rawRepresentation: ephemeral)
        let enc = e.publicKey.rawRepresentation
        let dh = try e.sharedSecretFromKeyAgreement(with: .init(rawRepresentation: recipient.raw)).withUnsafeBytes { Data($0) }
        (sharedSecret, key, baseNonce) = Self.schedule(dh, enc, recipient, info, psk)
        let box = try ChaChaPoly.seal(plain, using: SymmetricKey(data: key), nonce: .init(data: baseNonce), authenticating: Data())
        self.enc = Bytes32(enc)!
        ct = box.ciphertext + box.tag
    }

    /// Opens with the private key `raw`, when the sender wrote its public key as `writing`.
    static func opened(_ sealed: SealedEnvelope, _ raw: Data, writing: Bytes32, info: Data) throws -> Data {
        let dh = try Curve25519.KeyAgreement.PrivateKey(rawRepresentation: raw)
            .sharedSecretFromKeyAgreement(with: .init(rawRepresentation: sealed.enc.raw)).withUnsafeBytes { Data($0) }
        let (_, key, nonce) = schedule(dh, sealed.enc.raw, writing, info, nil)
        return try ChaChaPoly.open(.init(combined: nonce + sealed.ct), using: SymmetricKey(data: key), authenticating: Data())
    }

    private static func schedule(
        _ dh: Data, _ enc: Data, _ recipient: Bytes32, _ info: Data, _ psk: (secret: Data, id: Data)?
    ) -> (shared: Data, key: Data, nonce: Data) {
        let kemSuite = Data("KEM".utf8) + Self.be(Self.kem)
        let shared = Self.expand(Self.extract(salt: Data(), "eae_prk", dh, kemSuite), "shared_secret", enc + recipient.raw, 32, kemSuite)

        let suite = Data("HPKE".utf8) + Self.be(Self.kem) + Self.be(Self.kdf) + Self.be(Self.aead)
        let context = Data([psk == nil ? 0 : 1]) + Self.extract(salt: Data(), "psk_id_hash", psk?.id ?? Data(), suite)
            + Self.extract(salt: Data(), "info_hash", info, suite)
        let secret = Self.extract(salt: shared, "secret", psk?.secret ?? Data(), suite)
        return (shared, Self.expand(secret, "key", context, 32, suite), Self.expand(secret, "base_nonce", context, 12, suite))
    }

    private static func be(_ v: UInt16) -> Data { Data([UInt8(v >> 8), UInt8(v & 0xFF)]) }

    /// LabeledExtract (RFC 9180, 4): HMAC-SHA256(salt, "HPKE-v1" || suite || label || ikm).
    private static func extract(salt: Data, _ label: String, _ ikm: Data, _ suite: Data) -> Data {
        Crypto.hmacSHA256(key: salt, Data("HPKE-v1".utf8) + suite + Data(label.utf8) + ikm).raw
    }

    /// LabeledExpand (RFC 9180, 4). At most 32 bytes, so one block of HKDF is enough.
    private static func expand(_ prk: Data, _ label: String, _ info: Data, _ length: Int, _ suite: Data) -> Data {
        precondition(length <= 32)
        let labeled = be(UInt16(length)) + Data("HPKE-v1".utf8) + suite + Data(label.utf8) + info
        return Crypto.hmacSHA256(key: prk, labeled + Data([1])).raw.prefix(length)
    }

    var steps: ContractValue {
        ["shared_secret": ContractValue(sharedSecret), "key": ContractValue(key), "base_nonce": ContractValue(baseNonce)]
    }
}
