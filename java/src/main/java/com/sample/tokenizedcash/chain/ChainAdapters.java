package com.sample.tokenizedcash.chain;

import com.sample.tokenizedcash.domain.ChainKind;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** Registry of the configured ledger adapters. */
public class ChainAdapters {
  private final Map<ChainKind, ChainAdapter> adapters = new EnumMap<>(ChainKind.class);

  public ChainAdapters(List<ChainAdapter> list) {
    for (ChainAdapter adapter : list) {
      if (adapters.put(adapter.chain(), adapter) != null) {
        throw new IllegalStateException("Two adapters configured for " + adapter.chain());
      }
    }
  }

  public ChainAdapter get(ChainKind chain) {
    ChainAdapter adapter = adapters.get(chain);
    if (adapter == null) {
      throw new IllegalArgumentException(chain + " is not enabled in this deployment");
    }
    return adapter;
  }

  public boolean has(ChainKind chain) {
    return adapters.containsKey(chain);
  }
}
