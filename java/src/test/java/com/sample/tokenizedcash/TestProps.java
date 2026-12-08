package com.sample.tokenizedcash;

import com.sample.tokenizedcash.config.PlatformProperties;
import com.sample.tokenizedcash.domain.ChainKind;
import java.time.Duration;
import java.util.List;

/** PlatformProperties for plain unit tests (same parties as the TypeScript tests). */
public final class TestProps {
  public static final String ISSUER = "BankABC::1220" + "aa".repeat(32);
  public static final String CA = "AbcCA::1220" + "bb".repeat(32);
  public static final String MX = "AbcMX::1220" + "cc".repeat(32);
  public static final String SETTLEMENT = "0x00000000000000000000000000000000000000c0";

  private TestProps() {}

  public static PlatformProperties props(String allowedSigners) {
    return new PlatformProperties(
        ChainKind.BESU,
        new PlatformProperties.Besu("simulated", null, 70924, SETTLEMENT, null,
            "0x00000000000000000000000000000000000000bb", 2_000_000, Duration.ofSeconds(30)),
        new PlatformProperties.Canton("simulated", null, "relayer", "deposit-token", ISSUER, CA, MX, "tCAD", null, null,
            0x63616e74L, allowedSigners, Duration.ofSeconds(25)),
        new PlatformProperties.Signer("local", null, null, null, true),
        new PlatformProperties.Workers(false, List.of(ChainKind.BESU, ChainKind.CANTON), Duration.ofSeconds(1),
            Duration.ofSeconds(2), Duration.ofSeconds(60), Duration.ofMinutes(15), 20),
        new PlatformProperties.Fx(false, "http://localhost", Duration.ofHours(1)),
        new PlatformProperties.Security("demo", "roles", List.of(), List.of()));
  }

  public static PlatformProperties props() {
    return props(null);
  }
}
