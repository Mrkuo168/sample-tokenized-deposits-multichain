package com.sample.tokenizedcash.csi;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import org.web3j.utils.Numeric;

/**
 * Minimal Solidity encoder: abi.encodePacked for the CSI derivations, and the
 * 32-byte word encoding used by EIP-712 struct hashing.
 */
final class Packed {
  private final ByteArrayOutputStream out = new ByteArrayOutputStream();

  Packed string(String value) {
    out.writeBytes(value.getBytes(StandardCharsets.UTF_8));
    return this;
  }

  Packed bytes32(String hex) {
    out.writeBytes(fixed(hex, 32));
    return this;
  }

  Packed address(String hex) {
    out.writeBytes(fixed(hex, 20));
    return this;
  }

  /** Unsigned integer of {@code bits} width, big-endian (uint8/uint64/uint256). */
  Packed uint(BigInteger value, int bits) {
    out.writeBytes(unsigned(value, bits / 8));
    return this;
  }

  Packed uint(long value, int bits) {
    return uint(BigInteger.valueOf(value), bits);
  }

  /** A 32-byte ABI word (EIP-712 encodeData). */
  Packed word(byte[] word32) {
    if (word32.length != 32) {
      throw new IllegalArgumentException("word must be 32 bytes");
    }
    out.writeBytes(word32);
    return this;
  }

  Packed wordAddress(String hex) {
    return word(Numeric.toBytesPadded(Numeric.toBigInt(fixed(hex, 20)), 32));
  }

  Packed wordUint(BigInteger value, int bits) {
    unsigned(value, bits / 8); // range check
    return word(unsigned(value, 32));
  }

  byte[] toBytes() {
    return out.toByteArray();
  }

  static byte[] fixed(String hex, int length) {
    if (hex == null) {
      throw new IllegalArgumentException("missing hex value");
    }
    byte[] bytes = Numeric.hexStringToByteArray(hex);
    if (bytes.length != length) {
      throw new IllegalArgumentException("expected " + length + " bytes, got " + bytes.length + ": " + hex);
    }
    return bytes;
  }

  static byte[] unsigned(BigInteger value, int length) {
    if (value.signum() < 0 || value.bitLength() > length * 8) {
      throw new IllegalArgumentException("value out of range for uint" + (length * 8) + ": " + value);
    }
    return Numeric.toBytesPadded(value, length);
  }
}
