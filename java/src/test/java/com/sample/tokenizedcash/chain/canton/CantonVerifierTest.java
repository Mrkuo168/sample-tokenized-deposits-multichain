package com.sample.tokenizedcash.chain.canton;

import static com.sample.tokenizedcash.TestProps.CA;
import static com.sample.tokenizedcash.TestProps.MX;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sample.tokenizedcash.TestProps;
import com.sample.tokenizedcash.chain.ChainDomains;
import com.sample.tokenizedcash.domain.ChainKind;
import com.sample.tokenizedcash.domain.InstructionRecord;
import com.sample.tokenizedcash.domain.Intent;
import com.sample.tokenizedcash.service.InstructionFactory;
import com.sample.tokenizedcash.service.NewInstruction;
import com.sample.tokenizedcash.signer.LocalKeySigner;
import com.sample.tokenizedcash.signer.Signers;
import java.math.BigInteger;
import java.time.Clock;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Ported from lib/chains/canton/verify.test.ts. */
class CantonVerifierTest {
  final LocalKeySigner bank = LocalKeySigner.random();
  final LocalKeySigner attacker = LocalKeySigner.random();
  final LocalKeySigner mxKey = LocalKeySigner.random();
  final ChainDomains domains = new ChainDomains(TestProps.props());
  final InstructionFactory factory = new InstructionFactory(domains, Clock.systemUTC());
  final CantonVerifier verifier =
      new CantonVerifier(domains, TestProps.props(), new Signers(bank, mxKey), Clock.systemUTC());
  final Map<String, Integer> roles = Map.of(
      bank.address().toLowerCase(Locale.ROOT), CantonVerifier.ROLE_CA,
      mxKey.address().toLowerCase(Locale.ROOT), CantonVerifier.ROLE_MX);

  InstructionRecord signed(LocalKeySigner key, int intent) {
    return factory.buildSigned(new NewInstruction(ChainKind.CANTON, intent, "CA", null, CA, MX,
        BigInteger.valueOf(5).multiply(BigInteger.TEN.pow(18)), "0x" + "12".repeat(32), "0x" + "34".repeat(32), "k",
        null, null, null), key);
  }

  long now() {
    return System.currentTimeMillis() / 1000;
  }

  InstructionRecord copy(InstructionRecord r, BigInteger amount, String cantonToParty, String signature) {
    return new InstructionRecord(r.instructionId(), r.status(), r.chain(), r.entity(), r.intent(), r.asset(), amount,
        r.fromParty(), r.toParty(), r.valueTime(), r.createdAt(), r.expiry(), r.chainId(), r.nonce(),
        r.messageDigest(), signature, r.signer(), r.txHash(), r.chainRef(), r.cantonAsset(), r.cantonFromParty(),
        cantonToParty, r.fxRate(), r.fxSource(), r.fxTimestamp(), r.mxnAmount(), r.idempotencyKey(), r.reference(),
        r.failureReason(), r.updatedAt(), r.createdTimestamp());
  }

  @Test
  void acceptsBankSignedCsi() {
    assertThatCode(() -> verifier.verify(signed(bank, Intent.BURN_AND_MINT), roles, now())).doesNotThrowAnyException();
  }

  @Test
  void rejectsOtherKeys() {
    assertThatThrownBy(() -> verifier.verify(signed(attacker, Intent.BURN_AND_MINT), roles, now()))
        .hasMessageContaining("not an authorized bank key");
  }

  @Test
  void rejectsUnsigned() {
    InstructionRecord r = signed(bank, Intent.BURN_AND_MINT);
    assertThatThrownBy(() -> verifier.verify(copy(r, r.amount(), r.cantonToParty(), null), roles, now()))
        .hasMessageContaining("not signed");
  }

  @Test
  void rejectsEditedAmount() {
    InstructionRecord r = signed(bank, Intent.BURN_AND_MINT);
    InstructionRecord edited = copy(r, BigInteger.valueOf(500).multiply(BigInteger.TEN.pow(18)), r.cantonToParty(),
        r.signature());
    assertThatThrownBy(() -> verifier.verify(edited, roles, now())).hasMessageContaining("instructionId does not match");
  }

  @Test
  void rejectsSwappedRecipient() {
    InstructionRecord r = signed(bank, Intent.BURN_AND_MINT);
    InstructionRecord swapped = copy(r, r.amount(), "Mallory::1220" + "dd".repeat(32), r.signature());
    assertThatThrownBy(() -> verifier.verify(swapped, roles, now())).hasMessageContaining("cantonToParty");
  }

  @Test
  void rejectsMintSignedByRedemptionKey() {
    assertThatThrownBy(() -> verifier.verify(signed(mxKey, Intent.MINT_ONLY), roles, now()))
        .hasMessageContaining("not authorized for intent 0");
  }

  @Test
  void acceptsRedemptionSignedByRedemptionKey() {
    assertThatCode(() -> verifier.verify(signed(mxKey, Intent.BURN_ONLY), roles, now())).doesNotThrowAnyException();
  }

  @Test
  void parsesAllowedSignersAndFailsClosedWithoutMask() {
    Map<String, Integer> parsed = CantonVerifier.parseSignerRoles(bank.address() + ":3, " + mxKey.address() + ":4");
    assertThat(parsed.get(bank.address().toLowerCase(Locale.ROOT))).isEqualTo(3);
    assertThatThrownBy(() -> CantonVerifier.parseSignerRoles(bank.address())).hasMessageContaining("address:roleMask");
  }

  @Test
  void rejectsExpired() {
    InstructionRecord r = signed(bank, Intent.BURN_AND_MINT);
    assertThatThrownBy(() -> verifier.verify(r, roles, r.expiry() + 1)).hasMessageContaining("expired");
  }

  @Test
  void derivesRolesFromConfiguredSigners() {
    assertThatCode(() -> verifier.verify(signed(bank, Intent.BURN_AND_MINT))).doesNotThrowAnyException();
    assertThatThrownBy(() -> verifier.verify(signed(mxKey, Intent.MINT_ONLY)))
        .hasMessageContaining("not authorized for intent 0");
  }
}
