package com.sample.tokenizedcash.chain;

/**
 * Result of handing a signed instruction to a ledger.
 *
 * @param chainRef ledger proof of submission: Besu tx hash or Canton updateId
 * @param alreadyExecuted the ledger already showed the instruction as settled (a retry)
 */
public record SubmitResult(String chainRef, boolean alreadyExecuted) {}
