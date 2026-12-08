package com.sample.tokenizedcash.signer;

import com.sample.tokenizedcash.csi.Signatures;
import org.web3j.crypto.Credentials;
import org.web3j.crypto.ECKeyPair;
import org.web3j.crypto.Sign;
import org.web3j.utils.Numeric;

/** In-process secp256k1 key (RFC 6979 deterministic signatures). Development and tests only. */
public final class LocalKeySigner implements CsiSigner {
  private final ECKeyPair keyPair;
  private final String address;

  public LocalKeySigner(String privateKeyHex) {
    Credentials credentials = Credentials.create(privateKeyHex);
    this.keyPair = credentials.getEcKeyPair();
    this.address = org.web3j.crypto.Keys.toChecksumAddress(credentials.getAddress());
  }

  public static LocalKeySigner random() {
    try {
      return new LocalKeySigner(Numeric.toHexStringWithPrefixZeroPadded(
          org.web3j.crypto.Keys.createEcKeyPair().getPrivateKey(), 64));
    } catch (java.security.GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }

  @Override
  public String address() {
    return address;
  }

  @Override
  public String signDigest(String digestHex) {
    byte[] digest = Numeric.hexStringToByteArray(digestHex);
    if (digest.length != 32) {
      throw new IllegalArgumentException("digest must be 32 bytes");
    }
    return Signatures.serialize(Sign.signMessage(digest, keyPair, false));
  }

  /** web3j credentials, used by the Besu relayer to sign transactions. */
  public Credentials credentials() {
    return Credentials.create(keyPair);
  }
}
