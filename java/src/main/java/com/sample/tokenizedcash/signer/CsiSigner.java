package com.sample.tokenizedcash.signer;

/**
 * Signs 32-byte EIP-712 digests with a secp256k1 key. Implementations: a local
 * key (development), and an HSM/KMS-backed signer (PKCS#11 or cloud KMS) where
 * the key never leaves the device.
 */
public interface CsiSigner {
  /** Checksummed address of the signing key. */
  String address();

  /** Signs a 32-byte digest; returns the 65-byte r||s||v signature as 0x hex. */
  String signDigest(String digestHex);
}
