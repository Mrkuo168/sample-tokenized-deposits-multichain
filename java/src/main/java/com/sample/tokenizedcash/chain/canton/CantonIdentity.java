package com.sample.tokenizedcash.chain.canton;

import com.sample.tokenizedcash.csi.CsiCodec;
import com.sample.tokenizedcash.domain.Constants;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.regex.Pattern;
import org.web3j.crypto.Keys;

/**
 * Maps Canton identifiers into the EVM address space with a domain-separated
 * keccak256, so one EIP-712 CSI envelope can be signed for both ledgers. The
 * native values travel alongside in the instruction record.
 */
public final class CantonIdentity {
  /** Canton party ids look like {@code hint::1220<64 hex>}. */
  private static final Pattern PARTY_ID = Pattern.compile("^[A-Za-z0-9_\\-.]{1,185}::[0-9a-fA-F]{8,}$");

  /** Daml Decimal is Numeric 10. */
  public static final int DAML_SCALE = 10;

  private CantonIdentity() {}

  public static String partyAddress(String partyId) {
    return toAddress(CsiCodec.keccakUtf8("CANTON_PARTY_V1:" + partyId));
  }

  public static String instrumentAddress(String issuerParty, String symbol) {
    return toAddress(CsiCodec.keccakUtf8("CANTON_INSTRUMENT_V1:" + issuerParty + ":" + symbol));
  }

  /** EIP-712 verifyingContract for Canton CSIs: bound to the issuing bank's party. */
  public static String verifyingContract(String issuerParty) {
    return toAddress(CsiCodec.keccakUtf8("CANTON_VERIFIER_V1:" + issuerParty));
  }

  public static boolean isPartyId(String value) {
    return value != null && PARTY_ID.matcher(value).matches();
  }

  /**
   * 18-decimal integer to Daml Numeric 10. Refuses amounts that would lose
   * precision rather than rounding.
   */
  public static String toDamlDecimal(BigInteger raw) {
    if (raw.signum() <= 0) {
      throw new IllegalArgumentException("amount must be positive");
    }
    BigInteger unit = BigInteger.TEN.pow(Constants.TOKEN_DECIMALS - DAML_SCALE);
    if (raw.mod(unit).signum() != 0) {
      throw new IllegalArgumentException("amount " + raw + " has more than " + DAML_SCALE
          + " decimal places and cannot be represented on Canton");
    }
    BigDecimal value = new BigDecimal(raw, Constants.TOKEN_DECIMALS).stripTrailingZeros();
    String text = value.scale() <= 0 ? value.setScale(0).toPlainString() + ".0" : value.toPlainString();
    return text;
  }

  public static BigInteger fromDamlDecimal(String decimal) {
    BigDecimal value = new BigDecimal(decimal);
    if (value.scale() > Constants.TOKEN_DECIMALS) {
      throw new IllegalArgumentException("too many decimals: " + decimal);
    }
    return value.movePointRight(Constants.TOKEN_DECIMALS).toBigIntegerExact();
  }

  /** 18-decimal integer to a plain decimal string without trailing zeros. */
  public static String toDecimalString(BigInteger raw) {
    BigDecimal value = new BigDecimal(raw, Constants.TOKEN_DECIMALS).stripTrailingZeros();
    return value.scale() < 0 ? value.setScale(0).toPlainString() : value.toPlainString();
  }

  private static String toAddress(String hash) {
    return Keys.toChecksumAddress("0x" + hash.substring(hash.length() - 40));
  }
}
