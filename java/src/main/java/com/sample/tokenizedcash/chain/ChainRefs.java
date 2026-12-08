package com.sample.tokenizedcash.chain;

/**
 * Party/asset references for one CSI. On Besu they are EVM addresses. On Canton
 * the CSI carries derived addresses and the native ids ride alongside.
 */
public record ChainRefs(
    String asset, String fromParty, String toParty, String cantonAsset, String cantonFromParty, String cantonToParty) {}
