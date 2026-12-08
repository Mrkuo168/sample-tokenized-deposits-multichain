package com.sample.tokenizedcash.chain;

import com.sample.tokenizedcash.domain.ChainKind;

public record Balance(ChainKind chain, String holder, String balance, String balanceRaw) {}
