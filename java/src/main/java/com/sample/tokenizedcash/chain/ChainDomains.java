package com.sample.tokenizedcash.chain;

import com.sample.tokenizedcash.chain.canton.CantonIdentity;
import com.sample.tokenizedcash.config.PlatformProperties;
import com.sample.tokenizedcash.domain.ChainKind;
import com.sample.tokenizedcash.domain.Constants;
import org.springframework.stereotype.Component;

/** Signing domains and party/asset resolution per chain (TS: lib/chains/domain.ts). */
@Component
public class ChainDomains {
  private final PlatformProperties.Besu besu;
  private final PlatformProperties.Canton canton;

  public ChainDomains(PlatformProperties props) {
    this.besu = props.besu();
    this.canton = props.canton();
  }

  public SigningDomain signingDomain(ChainKind chain) {
    if (chain == ChainKind.CANTON) {
      requireCanton();
      return new SigningDomain(canton.chainId(), CantonIdentity.verifyingContract(canton.issuerParty()));
    }
    return new SigningDomain(besu.chainId(), besu.settlementContract());
  }

  public ChainRefs resolveRefs(ChainKind chain, String asset, String fromParty, String toParty) {
    if (chain != ChainKind.CANTON) {
      return new ChainRefs(asset, isBlank(fromParty) ? Constants.ZERO_ADDRESS : fromParty, toParty, null, null, null);
    }
    requireCanton();
    String symbol = isBlank(asset) ? canton.symbol() : asset;
    if (!symbol.equals(canton.symbol())) {
      throw new IllegalArgumentException(
          "Unknown Canton instrument " + symbol + "; this deployment issues " + canton.symbol());
    }
    if (!isBlank(toParty) && !CantonIdentity.isPartyId(toParty)) {
      throw new IllegalArgumentException("toParty is not a Canton party id: " + toParty);
    }
    if (!isBlank(fromParty) && !CantonIdentity.isPartyId(fromParty)) {
      throw new IllegalArgumentException("fromParty is not a Canton party id: " + fromParty);
    }
    return new ChainRefs(
        CantonIdentity.instrumentAddress(canton.issuerParty(), symbol),
        isBlank(fromParty) ? Constants.ZERO_ADDRESS : CantonIdentity.partyAddress(fromParty),
        CantonIdentity.partyAddress(toParty),
        symbol,
        isBlank(fromParty) ? null : fromParty,
        toParty);
  }

  public PlatformProperties.Canton canton() {
    return canton;
  }

  private void requireCanton() {
    if (isBlank(canton.issuerParty())) {
      throw new IllegalArgumentException(
          "Canton is not enabled in this deployment (platform.canton.issuer-party is not set)");
    }
  }

  private static boolean isBlank(String s) {
    return s == null || s.isBlank();
  }
}
