package com.sample.tokenizedcash.domain;

import java.util.Locale;

/**
 * Settlement ledgers supported by the platform. The control plane (API, intake,
 * state machine, stage handler) is chain-agnostic; every instruction carries a
 * chain that routes it to that ledger's relayer and watcher.
 */
public enum ChainKind {
  BESU,
  CANTON;

  /** Parses a chain name case-insensitively; null or blank yields the fallback. */
  public static ChainKind parse(String value, ChainKind fallback) {
    if (value == null || value.isBlank()) {
      return fallback;
    }
    try {
      return ChainKind.valueOf(value.toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException e) {
      throw new IllegalArgumentException("Unsupported chain: " + value);
    }
  }
}
