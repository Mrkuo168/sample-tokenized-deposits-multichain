package com.sample.tokenizedcash.domain;

/** CAD->MXN rate as an integer scaled by FX_SCALE (14045 = 14.045). */
public record FxRate(long rate, String setBy, long effectiveAt) {
  public static final long FX_SCALE = 1000L;

  public String display() {
    return java.math.BigDecimal.valueOf(rate, 3).stripTrailingZeros().toPlainString() + " CAD→MXN";
  }
}
