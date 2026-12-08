package com.sample.tokenizedcash.service;

import com.sample.tokenizedcash.audit.AuditTrail;
import com.sample.tokenizedcash.chain.ChainDomains;
import com.sample.tokenizedcash.chain.ChainRefs;
import com.sample.tokenizedcash.chain.canton.CantonIdentity;
import com.sample.tokenizedcash.config.PlatformProperties;
import com.sample.tokenizedcash.csi.CsiCodec;
import com.sample.tokenizedcash.domain.Amounts;
import com.sample.tokenizedcash.domain.ChainKind;
import com.sample.tokenizedcash.domain.CollateralLock;
import com.sample.tokenizedcash.domain.CollateralStatus;
import com.sample.tokenizedcash.domain.Entity;
import com.sample.tokenizedcash.domain.FxRate;
import com.sample.tokenizedcash.domain.InstructionRecord;
import com.sample.tokenizedcash.domain.Intent;
import com.sample.tokenizedcash.domain.LifecycleStatus;
import com.sample.tokenizedcash.domain.PostingStatus;
import com.sample.tokenizedcash.domain.RedemptionPosting;
import com.sample.tokenizedcash.fx.FxService;
import com.sample.tokenizedcash.signer.Signers;
import com.sample.tokenizedcash.store.InstructionStore;
import java.math.BigInteger;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Mint and redeem intake (TS: lambdas/intake/handler.ts). Each request is one
 * database transaction: idempotency reservation, signed FUNDED instruction,
 * collateral lock or payout posting, and audit rows commit together.
 */
@Service
public class IntakeService {
  private static final SecureRandom RANDOM = new SecureRandom();
  private static final long IDEMPOTENCY_TTL_MS = 86_400_000L;

  private final InstructionFactory factory;
  private final ChainDomains domains;
  private final InstructionStore store;
  private final AuditTrail audit;
  private final FxService fx;
  private final Signers signers;
  private final ChainKind defaultChain;
  private final Clock clock;

  public IntakeService(InstructionFactory factory, ChainDomains domains, InstructionStore store, AuditTrail audit,
      FxService fx, Signers signers, PlatformProperties props, Clock clock) {
    this.factory = factory;
    this.domains = domains;
    this.store = store;
    this.audit = audit;
    this.fx = fx;
    this.signers = signers;
    this.defaultChain = props.defaultChain();
    this.clock = clock;
  }

  public record MintRequest(String chain, String asset, Object amount, String toParty, String reference,
      String entity, String idempotencyKey, String segregatedAccountId) {}

  public record RedeemRequest(String chain, String asset, Object amount, String fromParty, String toParty,
      String reference, String beneficiary, String idempotencyKey) {}

  /** HTTP status + JSON body. */
  public record Result(int status, Map<String, Object> body) {}

  @Transactional
  public Result mint(MintRequest req, String headerKey) {
    ChainKind chain = parseChain(req.chain());
    if ((blank(req.asset()) && chain == ChainKind.BESU) || req.amount() == null || blank(req.toParty())) {
      throw new ApiException(400, "Missing required fields: asset, amount, toParty");
    }
    String entity = blank(req.entity()) ? Entity.CA : req.entity();
    if (!Entity.CA.equals(entity)) {
      // The CA key signs every mint; only CA-entity mints trigger the CA->MX transfer.
      throw new ApiException(400, "Only entity CA can mint");
    }
    BigInteger amount = requireAmount(req.amount());
    ChainRefs refs = resolve(chain, amount, req.asset(), null, req.toParty());
    String clientKey = blank(headerKey) ? req.idempotencyKey() : headerKey;
    Idem idem = resolveIdempotency(clientKey, req.reference(), Intent.MINT_ONLY);

    InstructionFactory.Prepared prepared = factory.prepare(new NewInstruction(chain, Intent.MINT_ONLY, entity,
        req.asset(), null, req.toParty(), amount, idem.messageDigest(), randomNonce(), idem.key(), req.reference(),
        null, null));
    String instructionId = prepared.record().instructionId();
    long now = clock.millis();
    if (!store.reserveIdempotency(idem.key(), instructionId, now, idem.permanent() ? null : now + IDEMPOTENCY_TTL_MS)) {
      return replay(idem.key(), chain, amount, req.toParty(), null);
    }

    // CA authorizes mints: same key and EIP-712 envelope on both chains.
    InstructionRecord record = factory.sign(prepared, signers.ca());
    store.insertInstruction(record);

    String accountRef = blank(req.segregatedAccountId()) ? "ACCT-CA-SGR-DEFAULT" : req.segregatedAccountId();
    CollateralLock collateral = new CollateralLock(instructionId, CollateralStatus.LOCKED, "CAD", amount, null,
        accountRef, req.reference(), now, null, now);
    store.insertCollateral(collateral);

    audit.append(instructionId, "FUNDED", LifecycleStatus.FUNDED,
        "Mint instruction created on " + chain + " — " + Amounts.formatUnits(amount) + " tCAD. "
            + "CAD collateral LOCKED in segregated account " + accountRef,
        null, null, Map.of("instruction", record, "collateral", collateral));

    Map<String, Object> body = new LinkedHashMap<>();
    body.put("instructionId", instructionId);
    body.put("chain", chain);
    body.put("status", LifecycleStatus.FUNDED);
    body.put("signer", record.signer());
    body.put("collateral", Map.of("status", CollateralStatus.LOCKED, "accountRef", accountRef));
    return new Result(201, body);
  }

  @Transactional
  public Result redeem(RedeemRequest req, String headerKey) {
    ChainKind chain = parseChain(req.chain());
    if ((blank(req.asset()) && chain == ChainKind.BESU) || req.amount() == null || blank(req.fromParty())
        || blank(req.toParty())) {
      throw new ApiException(400, "Missing required fields: asset, amount, fromParty, toParty");
    }
    BigInteger amount = requireAmount(req.amount());
    resolve(chain, amount, req.asset(), req.fromParty(), req.toParty());

    // Snapshot the FX rate before writing any state: a redemption must record the
    // rate it settled at, so with no rate available it is refused up front.
    FxRate rate;
    try {
      rate = fx.resolve();
    } catch (RuntimeException e) {
      throw new ApiException(503, Map.of(
          "error", "FX rate unavailable; cannot record redemption. Set a rate via POST /fx/rate and retry.",
          "detail", String.valueOf(e.getMessage())));
    }
    BigInteger mxnAmount = FxService.convertCadToMxn(amount, rate.rate());

    String clientKey = blank(headerKey) ? req.idempotencyKey() : headerKey;
    Idem idem = resolveIdempotency(clientKey, req.reference(), Intent.BURN_ONLY);
    InstructionFactory.Prepared prepared = factory.prepare(new NewInstruction(chain, Intent.BURN_ONLY, Entity.MX,
        req.asset(), req.fromParty(), req.toParty(), amount, idem.messageDigest(), randomNonce(), idem.key(),
        req.reference(), null, null));
    String instructionId = prepared.record().instructionId();
    long now = clock.millis();
    if (!store.reserveIdempotency(idem.key(), instructionId, now, idem.permanent() ? null : now + IDEMPOTENCY_TTL_MS)) {
      return replay(idem.key(), chain, amount, req.toParty(), req.fromParty());
    }

    // MX authorizes burns of its own tokens.
    InstructionRecord record = factory.sign(prepared, signers.mx())
        .withFx(rate.rate(), rate.setBy(), rate.effectiveAt(), mxnAmount);
    store.insertInstruction(record);

    String beneficiary = blank(req.beneficiary()) ? "Bank ABC Mexico — MXN Operating Account" : req.beneficiary();
    RedemptionPosting posting = new RedemptionPosting(instructionId, PostingStatus.PENDING, amount, rate.rate(),
        rate.setBy(), rate.effectiveAt(), mxnAmount, beneficiary, req.reference(), now, now, null);
    store.insertPosting(posting);

    audit.append(instructionId, "FUNDED", LifecycleStatus.FUNDED,
        "Redeem instruction created on " + chain + " — " + Amounts.formatUnits(amount) + " tCAD at "
            + rate.display() + " (" + rate.setBy() + "). Off-chain MXN payout of " + Amounts.formatUnits(mxnAmount)
            + " MXN pending",
        null, null, Map.of("instruction", record, "posting", posting));

    Map<String, Object> body = new LinkedHashMap<>();
    body.put("instructionId", instructionId);
    body.put("chain", chain);
    body.put("status", LifecycleStatus.FUNDED);
    body.put("signer", record.signer());
    body.put("fxRate", rate.rate());
    body.put("fxSource", rate.setBy());
    body.put("mxnAmount", mxnAmount.toString());
    body.put("posting", Map.of("status", PostingStatus.PENDING, "beneficiary", beneficiary));
    return new Result(201, body);
  }

  private record Idem(String key, String messageDigest, boolean permanent) {}

  /**
   * Opt-in idempotency: a client key or a business reference yields a stable key
   * (retries dedupe and replay); neither yields a unique key per request. A
   * business reference is chain-agnostic and permanent, so the same funding can
   * never be minted on both ledgers or again later.
   */
  private static Idem resolveIdempotency(String clientKey, String reference, int intent) {
    if (!blank(clientKey)) {
      return new Idem(CsiCodec.clientIdempotencyKey(clientKey), CsiCodec.keccakUtf8(clientKey), false);
    }
    if (!blank(reference)) {
      return new Idem(CsiCodec.referenceIdempotencyKey(intent, reference), CsiCodec.keccakUtf8(reference), true);
    }
    String unique = "anon:" + HexFormat.of().formatHex(randomBytes(32));
    return new Idem(CsiCodec.clientIdempotencyKey(unique), CsiCodec.keccakUtf8(unique), false);
  }

  /**
   * On a duplicate reservation, return the original instruction. If the key was
   * reused for a different request, refuse rather than pretend it was accepted.
   */
  private Result replay(String idemKey, ChainKind chain, BigInteger amount, String toParty, String fromParty) {
    var reservation = store.findIdempotency(idemKey);
    if (reservation.isPresent() && !blank(reservation.get().instructionId())) {
      var existing = store.findInstruction(reservation.get().instructionId());
      if (existing.isPresent()) {
        InstructionRecord instr = existing.get();
        boolean sameChain = instr.chain() == chain;
        boolean sameAmount = instr.amount().equals(amount);
        boolean sameTo = lower(nativeOr(instr.cantonToParty(), instr.toParty())).equals(lower(toParty));
        boolean sameFrom = blank(fromParty)
            || lower(nativeOr(instr.cantonFromParty(), instr.fromParty())).equals(lower(fromParty));
        if (!sameChain || !sameAmount || !sameTo || !sameFrom) {
          throw new ApiException(409, Map.of(
              "error", "Idempotency key or reference was already used for a different instruction",
              "instructionId", instr.instructionId(),
              "chain", instr.chain().name()));
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("instructionId", instr.instructionId());
        body.put("chain", instr.chain());
        body.put("status", instr.status());
        body.put("signer", instr.signer());
        body.put("fxRate", instr.fxRate());
        body.put("mxnAmount", instr.mxnAmount() == null ? null : instr.mxnAmount().toString());
        body.put("idempotentReplay", true);
        return new Result(200, body);
      }
    }
    throw new ApiException(409, Map.of("error", "Request already in progress; retry shortly", "idempotencyKey", idemKey));
  }

  private ChainKind parseChain(String value) {
    try {
      return ChainKind.parse(value, defaultChain);
    } catch (IllegalArgumentException e) {
      throw new ApiException(400, e.getMessage());
    }
  }

  private static BigInteger requireAmount(Object value) {
    BigInteger amount = Amounts.parsePositive(value);
    if (amount == null) {
      throw new ApiException(400, "amount must be a positive integer in smallest units");
    }
    return amount;
  }

  private ChainRefs resolve(ChainKind chain, BigInteger amount, String asset, String fromParty, String toParty) {
    try {
      if (chain == ChainKind.CANTON) {
        CantonIdentity.toDamlDecimal(amount);
      }
      return domains.resolveRefs(chain, asset, fromParty, toParty);
    } catch (IllegalArgumentException e) {
      throw new ApiException(400, e.getMessage());
    }
  }

  private static String randomNonce() {
    return "0x" + HexFormat.of().formatHex(randomBytes(32));
  }

  private static byte[] randomBytes(int n) {
    byte[] b = new byte[n];
    RANDOM.nextBytes(b);
    return b;
  }

  private static String nativeOr(String nativeId, String address) {
    return blank(nativeId) ? address : nativeId;
  }

  private static String lower(String s) {
    return s == null ? "" : s.toLowerCase(Locale.ROOT);
  }

  private static boolean blank(String s) {
    return s == null || s.isBlank();
  }
}
