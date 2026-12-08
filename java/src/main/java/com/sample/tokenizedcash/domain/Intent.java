package com.sample.tokenizedcash.domain;

/** CSI intents (uint8 on-chain). */
public final class Intent {
  public static final int MINT_ONLY = 0;
  public static final int BURN_AND_MINT = 1;
  public static final int BURN_ONLY = 2;

  private Intent() {}
}
