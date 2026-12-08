package com.sample.tokenizedcash.service;

import com.sample.tokenizedcash.chain.ChainDomains;
import com.sample.tokenizedcash.chain.ChainRefs;
import com.sample.tokenizedcash.chain.SigningDomain;
import com.sample.tokenizedcash.csi.CanonicalSettlementInstruction;
import com.sample.tokenizedcash.csi.CsiCodec;
import com.sample.tokenizedcash.csi.CsiFields;
import com.sample.tokenizedcash.domain.InstructionRecord;
import com.sample.tokenizedcash.domain.LifecycleStatus;
import com.sample.tokenizedcash.signer.CsiSigner;
import java.time.Clock;
import org.springframework.stereotype.Component;

/**
 * Builds a CSI for the target chain and its FUNDED record, then signs it
 * (TS: lib/instruction.ts). Used by intake and by the stage handler, so both
 * ledgers share one instruction format, one signing path and one state machine.
 */
@Component
public class InstructionFactory {
  private final ChainDomains domains;
  private final Clock clock;

  public InstructionFactory(ChainDomains domains, Clock clock) {
    this.domains = domains;
    this.clock = clock;
  }

  public record Prepared(InstructionRecord record, String digest) {}

  public Prepared prepare(NewInstruction in) {
    ChainRefs refs = domains.resolveRefs(in.chain(), in.asset(), in.fromParty(), in.toParty());
    SigningDomain domain = domains.signingDomain(in.chain());
    long now = in.createdAtSeconds() != null ? in.createdAtSeconds() : clock.millis() / 1000;
    long ttl = in.ttlSeconds() != null ? in.ttlSeconds() : 3600;

    CanonicalSettlementInstruction csi = CsiCodec.build(new CsiFields(in.messageDigest(), refs.asset(), in.amount(),
        refs.fromParty(), refs.toParty(), now, now, now + ttl, in.intent(), domain.chainId(), in.nonce()));
    long nowMs = clock.millis();
    InstructionRecord record = new InstructionRecord(csi.instructionId(), LifecycleStatus.FUNDED, in.chain(),
        in.entity(), csi.intent(), csi.asset(), csi.amount(), csi.fromParty(), csi.toParty(), csi.valueTime(),
        csi.createdAt(), csi.expiry(), csi.chainId(), csi.nonce(), csi.messageDigest(), null, null, null, null,
        refs.cantonAsset(), refs.cantonFromParty(), refs.cantonToParty(), null, null, null, null,
        in.idempotencyKey(), in.reference(), null, nowMs, nowMs);
    return new Prepared(record, CsiCodec.hashTypedData(csi, domain.verifyingContract()));
  }

  /** Signs a prepared instruction (EIP-712) with the entity's key. */
  public InstructionRecord sign(Prepared prepared, CsiSigner signer) {
    String signature = signer.signDigest(prepared.digest());
    return prepared.record().withSignature(signature, signer.address());
  }

  public InstructionRecord buildSigned(NewInstruction in, CsiSigner signer) {
    return sign(prepare(in), signer);
  }
}
