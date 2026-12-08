package com.sample.tokenizedcash.signer;

/**
 * The bank's CSI signing keys. CA signs mints and transfers; MX signs
 * redemptions only (same split as KeyRegistry roles on Besu).
 */
public record Signers(CsiSigner ca, CsiSigner mx) {}
