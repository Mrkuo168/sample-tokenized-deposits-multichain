package com.sample.tokenizedcash.chain;

import com.sample.tokenizedcash.domain.ChainKind;
import com.sample.tokenizedcash.domain.InstructionRecord;

/**
 * One implementation per settlement ledger. The relayer, watcher and chain
 * reader only talk to this interface.
 */
public interface ChainAdapter {
  ChainKind chain();

  /** Submits a FUNDED instruction. Must be idempotent on the instructionId. */
  SubmitResult submit(InstructionRecord instruction);

  /** True once the ledger shows the instruction as settled. */
  boolean isExecuted(String instructionId);

  TokenInfo tokenInfo();

  Balance balanceOf(String holder);

  /** Ledger height: Besu block number or Canton ledger-end offset. */
  String height();
}
