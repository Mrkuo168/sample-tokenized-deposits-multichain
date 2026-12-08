package com.sample.tokenizedcash.domain;

import java.math.BigDecimal;
import java.math.BigInteger;

/** Amount helpers for 18-decimal smallest-unit integers. */
public final class Amounts {
  private Amounts() {}

  /** Positive integer amount in smallest units, or null if malformed (same rule as the TS intake). */
  public static BigInteger parsePositive(Object amount) {
    if (!(amount instanceof String) && !(amount instanceof Number)) {
      return null;
    }
    String text = String.valueOf(amount).trim();
    if (!text.matches("[0-9]+")) {
      return null;
    }
    BigInteger value = new BigInteger(text);
    return value.signum() > 0 ? value : null;
  }

  /** Smallest units to human-readable token units ("1.5"), trailing zeros removed. */
  public static String formatUnits(BigInteger raw) {
    if (raw == null) {
      return "0";
    }
    BigDecimal value = new BigDecimal(raw, Constants.TOKEN_DECIMALS).stripTrailingZeros();
    return value.scale() < 0 ? value.setScale(0).toPlainString() : value.toPlainString();
  }
}
