package com.sample.tokenizedcash.security;

/**
 * Platform roles (backlog BL-08). Map them from the bank's IdP groups; a user
 * should not hold both an operating role and AUDITOR (separation of duties).
 */
public final class Roles {
  /** Creates mint instructions (經辦). */
  public static final String ISSUER = "ISSUER";
  /** Creates redemption instructions. */
  public static final String REDEEMER = "REDEEMER";
  /** Sets the FX rate. */
  public static final String FX_ADMIN = "FX_ADMIN";
  /** Reads instructions, balances and rates. */
  public static final String VIEWER = "VIEWER";
  /** Reads everything and verifies the audit chain (稽核). */
  public static final String AUDITOR = "AUDITOR";

  private Roles() {}
}
