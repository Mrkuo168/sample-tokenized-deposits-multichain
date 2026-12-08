package com.sample.tokenizedcash.domain;

/** Protocol constants shared with the Solidity contracts and the TypeScript implementation. */
public final class Constants {
  /** Besu IBFT chain id of the pilot network. */
  public static final long CHAIN_ID = 70924L;

  /**
   * EIP-712 domain chainId for CSIs that settle on Canton ("cant" in ASCII). Keeps
   * Canton-signed instructions in a separate signing domain so they can never be
   * replayed on Besu.
   */
  public static final long CANTON_CHAIN_ID = 0x63616e74L;

  public static final String DOMAIN_NAME = "SettlementInstruction";
  public static final String DOMAIN_VERSION = "1";

  public static final String ZERO_ADDRESS = "0x0000000000000000000000000000000000000000";

  /** Token amounts are 18-decimal integers on both ledgers. */
  public static final int TOKEN_DECIMALS = 18;

  private Constants() {}
}
