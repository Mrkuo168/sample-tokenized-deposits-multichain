package com.sample.tokenizedcash.chain;

/** EIP-712 domain (chainId + verifyingContract) used to sign CSIs for a chain. */
public record SigningDomain(long chainId, String verifyingContract) {}
