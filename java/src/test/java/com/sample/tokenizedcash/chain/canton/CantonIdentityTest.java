package com.sample.tokenizedcash.chain.canton;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigInteger;
import org.junit.jupiter.api.Test;
import org.web3j.crypto.WalletUtils;

/** Ported from lib/chains/canton/identity.test.ts. */
class CantonIdentityTest {
  static final String PARTY = "BankABC::1220" + "ab".repeat(32);

  @Test
  void derivesStableChecksummedDomainSeparatedAddresses() {
    String a = CantonIdentity.partyAddress(PARTY);
    assertThat(WalletUtils.isValidAddress(a)).isTrue();
    assertThat(CantonIdentity.partyAddress(PARTY)).isEqualTo(a);
    assertThat(CantonIdentity.verifyingContract(PARTY)).isNotEqualTo(a);
    assertThat(CantonIdentity.instrumentAddress(PARTY, "tCAD"))
        .isNotEqualTo(CantonIdentity.instrumentAddress(PARTY, "tMXN"));
  }

  @Test
  void recognisesPartyIds() {
    assertThat(CantonIdentity.isPartyId(PARTY)).isTrue();
    assertThat(CantonIdentity.isPartyId("0x0000000000000000000000000000000000000001")).isFalse();
    assertThat(CantonIdentity.isPartyId("no-namespace")).isFalse();
  }

  @Test
  void convertsDamlDecimals() {
    assertThat(CantonIdentity.toDamlDecimal(new BigInteger("100000000000000000000"))).isEqualTo("100.0");
    assertThat(CantonIdentity.toDamlDecimal(new BigInteger("1500000000000000000"))).isEqualTo("1.5");
    assertThat(CantonIdentity.toDamlDecimal(new BigInteger("100000000"))).isEqualTo("0.0000000001");
    assertThat(CantonIdentity.fromDamlDecimal("100.0")).isEqualTo(new BigInteger("100000000000000000000"));
    assertThat(CantonIdentity.fromDamlDecimal("0.0000000001")).isEqualTo(new BigInteger("100000000"));
  }

  @Test
  void rejectsAmountsCantonCannotRepresent() {
    assertThatThrownBy(() -> CantonIdentity.toDamlDecimal(BigInteger.ONE)).hasMessageContaining("decimal places");
    assertThatThrownBy(() -> CantonIdentity.toDamlDecimal(BigInteger.ZERO)).hasMessageContaining("positive");
  }
}
