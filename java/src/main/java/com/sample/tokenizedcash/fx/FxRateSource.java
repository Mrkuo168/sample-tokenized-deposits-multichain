package com.sample.tokenizedcash.fx;

/** Upstream reference rate (CAD->MXN), already scaled by FX_SCALE. */
public interface FxRateSource {
  Quote latest();

  record Quote(long rate, String date) {}
}
