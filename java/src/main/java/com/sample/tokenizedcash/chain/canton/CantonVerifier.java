package com.sample.tokenizedcash.chain.canton;

import com.sample.tokenizedcash.chain.ChainDomains;
import com.sample.tokenizedcash.chain.SigningDomain;
import com.sample.tokenizedcash.config.PlatformProperties;
import com.sample.tokenizedcash.csi.CanonicalSettlementInstruction;
import com.sample.tokenizedcash.csi.CsiCodec;
import com.sample.tokenizedcash.csi.CsiFields;
import com.sample.tokenizedcash.csi.Signatures;
import com.sample.tokenizedcash.domain.ChainKind;
import com.sample.tokenizedcash.domain.Constants;
import com.sample.tokenizedcash.domain.InstructionRecord;
import com.sample.tokenizedcash.domain.Intent;
import com.sample.tokenizedcash.signer.Signers;
import java.time.Clock;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * On Besu the settlement contract checks the CSI signature on-chain. Canton has
 * no such check: the relayer's Ledger API user can act as the bank's parties.
 * So the relayer re-derives the CSI from the stored record and refuses anything
 * not signed by an authorized bank key for that intent, whose id does not
 * match its fields, whose Canton ids do not match the signed addresses, or that
 * has expired. A forged or edited database row therefore cannot move tokens.
 * (TS: lib/chains/canton/verify.ts)
 */
@Component
public class CantonVerifier {
  /** CA signs mints and transfers, MX signs redemptions only. */
  public static final int ROLE_CA = (1 << Intent.MINT_ONLY) | (1 << Intent.BURN_AND_MINT);
  public static final int ROLE_MX = 1 << Intent.BURN_ONLY;

  private static final Pattern ENTRY = Pattern.compile("^(0x[0-9a-fA-F]{40}):([0-9]+)$");

  private final ChainDomains domains;
  private final Map<String, Integer> signerRoles;
  private final Clock clock;

  public CantonVerifier(ChainDomains domains, PlatformProperties props, Signers signers, Clock clock) {
    this.domains = domains;
    this.clock = clock;
    String configured = props.canton().allowedSigners();
    if (configured != null && !configured.isBlank()) {
      this.signerRoles = parseSignerRoles(configured);
    } else {
      Map<String, Integer> roles = new HashMap<>();
      roles.merge(signers.ca().address().toLowerCase(Locale.ROOT), ROLE_CA, (a, b) -> a | b);
      roles.merge(signers.mx().address().toLowerCase(Locale.ROOT), ROLE_MX, (a, b) -> a | b);
      this.signerRoles = Map.copyOf(roles);
    }
  }

  public void verify(InstructionRecord rec) {
    verify(rec, signerRoles, clock.millis() / 1000);
  }

  public void verify(InstructionRecord rec, Map<String, Integer> roles, long nowSeconds) {
    if (rec.signature() == null || rec.signature().isBlank()) {
      throw new IllegalStateException("CSI is not signed");
    }
    SigningDomain domain = domains.signingDomain(ChainKind.CANTON);
    if (rec.chainId() != domain.chainId()) {
      throw new IllegalStateException("CSI chainId " + rec.chainId() + " is not the Canton domain");
    }
    CanonicalSettlementInstruction csi = CsiCodec.build(new CsiFields(rec.messageDigest(), rec.asset(), rec.amount(),
        rec.fromParty(), rec.toParty(), rec.valueTime(), rec.createdAt(), rec.expiry(), rec.intent(), rec.chainId(),
        rec.nonce()));
    if (!csi.instructionId().equalsIgnoreCase(rec.instructionId())) {
      throw new IllegalStateException("instructionId does not match CSI fields");
    }
    if (csi.expiry() < nowSeconds) {
      throw new IllegalStateException("CSI has expired");
    }
    // Same bounds as SettlementConsumer on Besu: at most 1 day of validity, 5 minutes of clock skew.
    if (csi.expiry() <= csi.createdAt() || csi.expiry() - csi.createdAt() > 86_400) {
      throw new IllegalStateException("CSI validity window is too long");
    }
    if (csi.createdAt() > nowSeconds + 300) {
      throw new IllegalStateException("CSI is dated in the future");
    }

    PlatformProperties.Canton cfg = domains.canton();
    String symbol = rec.cantonAsset() != null ? rec.cantonAsset() : cfg.symbol();
    if (!rec.asset().equalsIgnoreCase(CantonIdentity.instrumentAddress(cfg.issuerParty(), symbol))
        || !symbol.equals(cfg.symbol())) {
      throw new IllegalStateException("Canton instrument does not match the signed asset");
    }
    if (!rec.toParty().equalsIgnoreCase(expectedAddress(rec.cantonToParty()))) {
      throw new IllegalStateException("cantonToParty does not match the signed toParty");
    }
    if (!rec.fromParty().equalsIgnoreCase(expectedAddress(rec.cantonFromParty()))) {
      throw new IllegalStateException("cantonFromParty does not match the signed fromParty");
    }

    String recovered = Signatures.recoverAddress(CsiCodec.hashTypedData(csi, domain.verifyingContract()),
        rec.signature());
    Integer mask = roles.get(recovered.toLowerCase(Locale.ROOT));
    if (mask == null) {
      throw new IllegalStateException("CSI signer " + recovered + " is not an authorized bank key");
    }
    if (csi.intent() < 0 || csi.intent() > 7 || (mask & (1 << csi.intent())) == 0) {
      throw new IllegalStateException("CSI signer " + recovered + " is not authorized for intent " + csi.intent());
    }
  }

  /** Parses {@code address:roleMask,...}. A missing mask fails closed. */
  public static Map<String, Integer> parseSignerRoles(String value) {
    Map<String, Integer> roles = new HashMap<>();
    for (String raw : value.split(",")) {
      String entry = raw.trim();
      if (entry.isEmpty()) {
        continue;
      }
      Matcher m = ENTRY.matcher(entry);
      if (!m.matches()) {
        throw new IllegalArgumentException("allowed-signers entry must be address:roleMask, got " + entry);
      }
      roles.put(m.group(1).toLowerCase(Locale.ROOT), Integer.parseInt(m.group(2)));
    }
    return Map.copyOf(roles);
  }

  private static String expectedAddress(String party) {
    return party == null || party.isBlank() ? Constants.ZERO_ADDRESS : CantonIdentity.partyAddress(party);
  }
}
