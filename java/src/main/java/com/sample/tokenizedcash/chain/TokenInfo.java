package com.sample.tokenizedcash.chain;

import com.sample.tokenizedcash.domain.ChainKind;

public record TokenInfo(ChainKind chain, String name, String symbol, int decimals, String totalSupply,
    String totalSupplyRaw) {}
