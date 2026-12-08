package com.sample.tokenizedcash.domain;

/** Instruction state machine: FUNDED -> SUBMITTED -> MINTED | TRANSFERRED | BURNED, or FAILED. */
public enum LifecycleStatus {
  FUNDED,
  SUBMITTED,
  MINTED,
  TRANSFERRED,
  BURNED,
  FAILED;

  /** Status the watcher moves a SUBMITTED instruction to once the ledger confirms it. */
  public static LifecycleStatus confirmedStatusFor(int intent) {
    return switch (intent) {
      case Intent.BURN_AND_MINT -> TRANSFERRED;
      case Intent.BURN_ONLY -> BURNED;
      default -> MINTED;
    };
  }
}
