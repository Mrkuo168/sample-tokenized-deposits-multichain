package com.sample.tokenizedcash.fx;

import com.sample.tokenizedcash.audit.AuditTrail;
import com.sample.tokenizedcash.config.PlatformProperties;
import com.sample.tokenizedcash.domain.FxRate;
import java.math.BigInteger;
import java.time.Clock;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** CAD->MXN rate: manual overrides plus a cached Bank of Canada rate (TS: lib/fx.ts). */
@Service
public class FxService {
  private static final Logger log = LoggerFactory.getLogger(FxService.class);
  static final String PAIR = "CAD_MXN";

  private final JdbcClient jdbc;
  private final FxRateSource upstream;
  private final PlatformProperties.Fx cfg;
  private final AuditTrail audit;
  private final Clock clock;

  public FxService(JdbcClient jdbc, FxRateSource upstream, PlatformProperties props, AuditTrail audit, Clock clock) {
    this.jdbc = jdbc;
    this.upstream = upstream;
    this.cfg = props.fx();
    this.audit = audit;
    this.clock = clock;
  }

  public Optional<FxRate> latestCached() {
    return jdbc.sql("""
        SELECT rate, set_by, effective_at FROM fx_rate WHERE pair = :pair
         ORDER BY effective_at DESC, id DESC LIMIT 1
        """)
        .param("pair", PAIR)
        .query((rs, i) -> new FxRate(rs.getLong("rate"), rs.getString("set_by"), rs.getLong("effective_at")))
        .optional();
  }

  /** Stores a rate (integer scaled by FX_SCALE) and audits the change with before/after. */
  @Transactional
  public FxRate put(long rate, String setBy) {
    if (rate <= 0) {
      throw new IllegalArgumentException("rate must be a positive integer (e.g., 14045 = 14.045 CAD→MXN)");
    }
    FxRate before = latestCached().orElse(null);
    FxRate record = new FxRate(rate, setBy, clock.millis());
    jdbc.sql("INSERT INTO fx_rate (pair, rate, set_by, effective_at) VALUES (:pair, :rate, :setBy, :at)")
        .param("pair", PAIR)
        .param("rate", record.rate())
        .param("setBy", record.setBy())
        .param("at", record.effectiveAt())
        .update();
    audit.append(null, "FX_RATE_SET", null, "CAD→MXN rate set to " + record.display() + " by " + setBy, null,
        before, record);
    return record;
  }

  /**
   * The rate to use now: a fresh cached rate, else a newly fetched Bank of
   * Canada rate (cached), else a stale cached rate. Throws only if there is
   * neither a cached rate nor a reachable upstream.
   */
  @Transactional
  public FxRate resolve() {
    Optional<FxRate> cached = latestCached();
    if (cached.isPresent() && clock.millis() - cached.get().effectiveAt() < cfg.cacheTtl().toMillis()) {
      return cached.get();
    }
    if (!cfg.fetchEnabled()) {
      return cached.orElseThrow(() -> new IllegalStateException("No FX rate set and upstream fetch is disabled"));
    }
    try {
      FxRateSource.Quote quote = upstream.latest();
      return put(quote.rate(), "bankofcanada:" + quote.date());
    } catch (RuntimeException e) {
      if (cached.isPresent()) {
        log.warn("Bank of Canada API failed, using stale cache: {}", e.getMessage());
        return cached.get();
      }
      throw new IllegalStateException("No cached rate and Bank of Canada API failed: " + e.getMessage(), e);
    }
  }

  public static BigInteger convertCadToMxn(BigInteger cadAmount, long rate) {
    return cadAmount.multiply(BigInteger.valueOf(rate)).divide(BigInteger.valueOf(FxRate.FX_SCALE));
  }
}
