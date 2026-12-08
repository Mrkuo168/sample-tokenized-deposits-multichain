package com.sample.tokenizedcash.chain;

import static com.sample.tokenizedcash.TestProps.CA;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sample.tokenizedcash.TestProps;
import com.sample.tokenizedcash.chain.canton.CantonIdentity;
import com.sample.tokenizedcash.domain.ChainKind;
import com.sample.tokenizedcash.domain.Constants;
import org.junit.jupiter.api.Test;

/** Ported from lib/chains/domain.test.ts. */
class ChainDomainsTest {
  final ChainDomains domains = new ChainDomains(TestProps.props());

  @Test
  void keepsBesuAndCantonInSeparateDomains() {
    SigningDomain besu = domains.signingDomain(ChainKind.BESU);
    SigningDomain canton = domains.signingDomain(ChainKind.CANTON);
    assertThat(besu.chainId()).isEqualTo(Constants.CHAIN_ID);
    assertThat(canton.chainId()).isEqualTo(Constants.CANTON_CHAIN_ID);
    assertThat(canton.verifyingContract()).isNotEqualTo(besu.verifyingContract());
  }

  @Test
  void passesBesuAddressesThrough() {
    ChainRefs r = domains.resolveRefs(ChainKind.BESU, "0xA", null, "0xB");
    assertThat(r).isEqualTo(new ChainRefs("0xA", Constants.ZERO_ADDRESS, "0xB", null, null, null));
  }

  @Test
  void mapsCantonPartiesAndKeepsNativeIds() {
    ChainRefs r = domains.resolveRefs(ChainKind.CANTON, null, null, CA);
    assertThat(r.toParty()).isEqualTo(CantonIdentity.partyAddress(CA));
    assertThat(r.cantonToParty()).isEqualTo(CA);
    assertThat(r.cantonAsset()).isEqualTo("tCAD");
  }

  @Test
  void rejectsNonPartyIdsAndUnknownInstruments() {
    assertThatThrownBy(() -> domains.resolveRefs(ChainKind.CANTON, null, null, "0xB"))
        .hasMessageContaining("not a Canton party id");
    assertThatThrownBy(() -> domains.resolveRefs(ChainKind.CANTON, "tUSD", null, CA))
        .hasMessageContaining("Unknown Canton instrument");
  }
}
