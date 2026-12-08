package com.sample.tokenizedcash.chain.canton;

import com.sample.tokenizedcash.chain.Balance;
import com.sample.tokenizedcash.chain.ChainAdapter;
import com.sample.tokenizedcash.chain.SubmitResult;
import com.sample.tokenizedcash.chain.TokenInfo;
import com.sample.tokenizedcash.domain.ChainKind;
import com.sample.tokenizedcash.domain.Constants;
import com.sample.tokenizedcash.domain.InstructionRecord;
import com.sample.tokenizedcash.domain.Intent;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;
import tools.jackson.databind.JsonNode;

/**
 * Canton Network path (TS: lib/chains/canton/adapter.ts). Maps the three CSI
 * intents onto choices of the DepositToken Daml package:
 *
 * <pre>
 *   MINT_ONLY      -> Account_Credit      actAs [issuer]
 *   BURN_AND_MINT  -> Account_TransferTo  actAs [sender, recipient]  readAs [issuer]
 *   BURN_ONLY      -> Account_Debit       actAs [owner]              readAs [issuer]
 * </pre>
 *
 * Idempotency: commandId = instructionId (ledger-side deduplication), plus a
 * SettlementReceipt contract per instruction that the watcher and retries check.
 */
public class CantonAdapter implements ChainAdapter {
  private final LedgerClient ledger;
  private final String packageName;
  private final String issuerParty;
  private final String symbol;

  public CantonAdapter(LedgerClient ledger, String packageName, String issuerParty, String symbol) {
    this.ledger = ledger;
    this.packageName = packageName;
    this.issuerParty = issuerParty;
    this.symbol = symbol;
  }

  @Override
  public ChainKind chain() {
    return ChainKind.CANTON;
  }

  String tid(String module, String entity) {
    return "#" + packageName + ":DepositToken." + module + ":" + entity;
  }

  @Override
  public SubmitResult submit(InstructionRecord instruction) {
    String id = instruction.instructionId();
    Optional<LedgerClient.CreatedEvent> existing = findReceipt(id);
    if (existing.isPresent()) {
      return new SubmitResult(existing.get().contractId(), true);
    }
    String amount = CantonIdentity.toDamlDecimal(instruction.amount());
    LedgerClient.Transaction tx;
    try {
      tx = switch (instruction.intent()) {
        case Intent.MINT_ONLY -> mint(id, require(instruction.cantonToParty(), "cantonToParty"), amount);
        case Intent.BURN_AND_MINT -> transfer(id, require(instruction.cantonFromParty(), "cantonFromParty"),
            require(instruction.cantonToParty(), "cantonToParty"), amount);
        case Intent.BURN_ONLY -> burn(id, require(instruction.cantonFromParty(), "cantonFromParty"), amount);
        default -> throw new IllegalArgumentException("Unsupported intent " + instruction.intent());
      };
    } catch (LedgerApiException e) {
      if (e.isDuplicate()) {
        Optional<LedgerClient.CreatedEvent> receipt = findReceipt(id);
        if (receipt.isPresent()) {
          return new SubmitResult(receipt.get().contractId(), true);
        }
      }
      throw e;
    }
    return new SubmitResult(tx.updateId(), false);
  }

  private LedgerClient.Transaction mint(String instructionId, String owner, String amount) {
    LedgerClient.CreatedEvent config = issuerConfig();
    LedgerClient.CreatedEvent supply = supplyState();
    LedgerClient.CreatedEvent account = account(owner);
    Map<String, Object> arg = new LinkedHashMap<>();
    arg.put("amount", amount);
    arg.put("supplyCid", supply.contractId());
    arg.put("configCid", config.contractId());
    arg.put("instructionId", instructionId);
    return ledger.submitAndWait(instructionId, List.of(issuerParty), List.of(),
        List.of(exercise(account.contractId(), "Account_Credit", arg)));
  }

  private LedgerClient.Transaction transfer(String instructionId, String sender, String recipient, String amount) {
    LedgerClient.CreatedEvent senderAccount = account(sender);
    LedgerClient.CreatedEvent recipientAccount = account(recipient);
    LedgerClient.CreatedEvent kyc = kyc(recipient);
    List<String> holdingCids = selectHoldings(sender, amount);
    Map<String, Object> arg = new LinkedHashMap<>();
    arg.put("recipient", recipient);
    arg.put("recipientAccountCid", recipientAccount.contractId());
    arg.put("kycCid", kyc.contractId());
    arg.put("holdingCids", holdingCids);
    arg.put("amount", amount);
    arg.put("instructionId", instructionId);
    return ledger.submitAndWait(instructionId, List.of(sender, recipient), List.of(issuerParty),
        List.of(exercise(senderAccount.contractId(), "Account_TransferTo", arg)));
  }

  private LedgerClient.Transaction burn(String instructionId, String owner, String amount) {
    LedgerClient.CreatedEvent config = issuerConfig();
    LedgerClient.CreatedEvent supply = supplyState();
    LedgerClient.CreatedEvent account = account(owner);
    List<String> holdingCids = selectHoldings(owner, amount);
    Map<String, Object> arg = new LinkedHashMap<>();
    arg.put("holdingCids", holdingCids);
    arg.put("amount", amount);
    arg.put("supplyCid", supply.contractId());
    arg.put("configCid", config.contractId());
    arg.put("instructionId", instructionId);
    return ledger.submitAndWait(instructionId, List.of(owner), List.of(issuerParty),
        List.of(exercise(account.contractId(), "Account_Debit", arg)));
  }

  private Map<String, Object> exercise(String contractId, String choice, Map<String, Object> argument) {
    Map<String, Object> cmd = new LinkedHashMap<>();
    cmd.put("templateId", tid("Core", "Account"));
    cmd.put("contractId", contractId);
    cmd.put("choice", choice);
    cmd.put("choiceArgument", argument);
    return Map.of("ExerciseCommand", cmd);
  }

  @Override
  public boolean isExecuted(String instructionId) {
    return findReceipt(instructionId).isPresent();
  }

  @Override
  public TokenInfo tokenInfo() {
    String totalSupply = supplyState().createArgument().path("totalSupply").asString("0");
    return new TokenInfo(chain(), symbol + " tokenized deposit (Canton)", symbol, Constants.TOKEN_DECIMALS,
        totalSupply, CantonIdentity.fromDamlDecimal(totalSupply).toString());
  }

  @Override
  public Balance balanceOf(String holder) {
    BigInteger raw = holdings(holder, false).stream()
        .map(h -> CantonIdentity.fromDamlDecimal(h.createArgument().path("amount").asString("0")))
        .reduce(BigInteger.ZERO, BigInteger::add);
    return new Balance(chain(), holder, CantonIdentity.toDecimalString(raw), raw.toString());
  }

  @Override
  public String height() {
    return Long.toString(ledger.ledgerEnd());
  }

  // --- ledger lookups -----------------------------------------------------

  private Optional<LedgerClient.CreatedEvent> findReceipt(String instructionId) {
    return ledger.activeContracts(issuerParty, tid("Compliance", "SettlementReceipt")).stream()
        .filter(r -> instructionId.equals(r.createArgument().path("instructionId").asString(null)))
        .findFirst();
  }

  private LedgerClient.CreatedEvent issuerConfig() {
    return one("IssuerConfig", issuerParty, tid("Core", "IssuerConfig"),
        c -> issuerParty.equals(text(c, "issuer")) && symbol.equals(text(c, "symbol")));
  }

  private LedgerClient.CreatedEvent supplyState() {
    return one("SupplyState", issuerParty, tid("Core", "SupplyState"),
        c -> issuerParty.equals(text(c, "issuer")) && symbol.equals(text(c, "symbol")));
  }

  private LedgerClient.CreatedEvent account(String owner) {
    return one("Account for " + owner, owner, tid("Core", "Account"),
        c -> issuerParty.equals(text(c, "issuer")) && owner.equals(text(c, "owner")) && symbol.equals(text(c, "symbol")));
  }

  private LedgerClient.CreatedEvent kyc(String subject) {
    return one("KycApproval for " + subject, subject, tid("Compliance", "KycApproval"),
        c -> issuerParty.equals(text(c, "issuer")) && subject.equals(text(c, "subject")));
  }

  private List<LedgerClient.CreatedEvent> holdings(String owner, boolean unlockedOnly) {
    return ledger.activeContracts(owner, tid("Core", "Holding")).stream()
        .filter(h -> {
          JsonNode c = h.createArgument();
          return issuerParty.equals(text(c, "issuer")) && owner.equals(text(c, "owner"))
              && symbol.equals(text(c, "symbol")) && (!unlockedOnly || owner.equals(text(c, "locker")));
        })
        .toList();
  }

  /** Largest-first coin selection over unlocked holdings. */
  List<String> selectHoldings(String owner, String amount) {
    BigInteger target = CantonIdentity.fromDamlDecimal(amount);
    record Candidate(String cid, BigInteger raw) {}
    List<Candidate> candidates = new ArrayList<>(holdings(owner, true).stream()
        .map(h -> new Candidate(h.contractId(), CantonIdentity.fromDamlDecimal(text(h.createArgument(), "amount"))))
        .toList());
    candidates.sort(Comparator.comparing(Candidate::raw).reversed());
    List<String> picked = new ArrayList<>();
    BigInteger total = BigInteger.ZERO;
    for (Candidate c : candidates) {
      if (total.compareTo(target) >= 0) {
        break;
      }
      picked.add(c.cid());
      total = total.add(c.raw());
    }
    if (total.compareTo(target) < 0) {
      throw new IllegalStateException("Insufficient unlocked balance for " + owner + ": have "
          + CantonIdentity.toDecimalString(total) + ", need " + amount);
    }
    return picked;
  }

  private LedgerClient.CreatedEvent one(String label, String party, String templateId, Predicate<JsonNode> match) {
    List<LedgerClient.CreatedEvent> found = ledger.activeContracts(party, templateId).stream()
        .filter(c -> match.test(c.createArgument()))
        .toList();
    if (found.isEmpty()) {
      throw new IllegalStateException(label + " not found on ledger");
    }
    if (found.size() > 1) {
      throw new IllegalStateException(label + " is ambiguous: " + found.size() + " active contracts");
    }
    return found.get(0);
  }

  private static String text(JsonNode node, String field) {
    return node.path(field).asString(null);
  }

  private static String require(String value, String field) {
    if (value == null || value.isBlank()) {
      throw new IllegalStateException("Canton instruction is missing " + field);
    }
    return value;
  }
}
