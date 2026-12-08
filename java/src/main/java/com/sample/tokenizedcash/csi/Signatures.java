package com.sample.tokenizedcash.csi;

import java.math.BigInteger;
import java.security.SignatureException;
import org.web3j.crypto.Keys;
import org.web3j.crypto.Sign;
import org.web3j.utils.Numeric;

/** secp256k1 signature helpers (65-byte r||s||v, v = 27/28, as ethers serializes). */
public final class Signatures {
  private static final BigInteger HALF_N = Sign.CURVE_PARAMS.getN().shiftRight(1);

  private Signatures() {}

  public static String serialize(Sign.SignatureData sig) {
    byte[] out = new byte[65];
    System.arraycopy(sig.getR(), 0, out, 0, 32);
    System.arraycopy(sig.getS(), 0, out, 32, 32);
    out[64] = sig.getV()[0];
    return Numeric.toHexString(out);
  }

  /** Recovers the checksummed signer address of a 32-byte digest. Rejects malleable (high-s) signatures. */
  public static String recoverAddress(String digestHex, String signatureHex) {
    byte[] sig = Numeric.hexStringToByteArray(signatureHex);
    if (sig.length != 65) {
      throw new IllegalArgumentException("signature must be 65 bytes");
    }
    byte v = sig[64];
    if (v < 27) {
      v += 27;
    }
    byte[] r = java.util.Arrays.copyOfRange(sig, 0, 32);
    byte[] s = java.util.Arrays.copyOfRange(sig, 32, 64);
    if (new BigInteger(1, s).compareTo(HALF_N) > 0) {
      throw new IllegalArgumentException("non-canonical signature (high s)");
    }
    try {
      BigInteger publicKey = Sign.signedMessageHashToKey(
          Numeric.hexStringToByteArray(digestHex), new Sign.SignatureData(v, r, s));
      return Keys.toChecksumAddress(Keys.getAddress(publicKey));
    } catch (SignatureException e) {
      throw new IllegalArgumentException("invalid signature: " + e.getMessage(), e);
    }
  }
}
