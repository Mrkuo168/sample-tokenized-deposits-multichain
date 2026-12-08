package com.sample.tokenizedcash.api;

import com.sample.tokenizedcash.audit.AuditEntry;
import com.sample.tokenizedcash.audit.AuditTrail;
import com.sample.tokenizedcash.domain.InstructionRecord;
import com.sample.tokenizedcash.domain.LifecycleStatus;
import com.sample.tokenizedcash.service.ApiException;
import com.sample.tokenizedcash.store.InstructionStore;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** GET /instructions and GET /instructions/{id} with collateral, payout, reconciliation and audit trail. */
@RestController
public class InstructionController {
  private static final int LIST_LIMIT = 200;

  private final InstructionStore store;
  private final AuditTrail audit;

  public InstructionController(InstructionStore store, AuditTrail audit) {
    this.store = store;
    this.audit = audit;
  }

  @GetMapping("/instructions")
  public Map<String, Object> list(@RequestParam(required = false) String status) {
    LifecycleStatus filter = null;
    if (status != null && !status.isBlank()) {
      try {
        filter = LifecycleStatus.valueOf(status.toUpperCase(Locale.ROOT));
      } catch (IllegalArgumentException e) {
        throw new ApiException(400, "Unknown status: " + status);
      }
    }
    List<Map<String, Object>> rows = store.listInstructions(filter, LIST_LIMIT).stream().map(this::summary).toList();
    return Map.of("instructions", rows, "count", rows.size());
  }

  @GetMapping("/instructions/{id}")
  public Map<String, Object> get(@PathVariable String id) {
    if (!id.matches("0x[0-9a-fA-F]{64}")) {
      throw new ApiException(400, "instructionId must be a 0x-prefixed bytes32");
    }
    InstructionRecord i = store.findInstruction(id).orElseThrow(() -> new ApiException(404, "Instruction not found"));
    Map<String, Object> body = summary(i);
    body.put("valueTime", i.valueTime());
    body.put("createdAt", i.createdAt());
    body.put("expiry", i.expiry());
    body.put("chainId", i.chainId());
    body.put("signer", i.signer());
    body.put("chainRef", i.chainRef());
    body.put("cantonAsset", i.cantonAsset());
    body.put("cantonFromParty", i.cantonFromParty());
    body.put("cantonToParty", i.cantonToParty());
    body.put("fxRate", i.fxRate());
    body.put("fxSource", i.fxSource());
    body.put("fxTimestamp", i.fxTimestamp());
    body.put("mxnAmount", i.mxnAmount() == null ? null : i.mxnAmount().toString());
    body.put("failureReason", i.failureReason());
    body.put("collateral", store.findCollateral(id).orElse(null));
    body.put("redemption", store.findPosting(id).orElse(null));
    body.put("reconciliation", store.findReconciliation(id).orElse(null));
    body.put("audit", audit.forInstruction(id).stream().map(InstructionController::auditView).toList());
    return body;
  }

  private Map<String, Object> summary(InstructionRecord i) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("instructionId", i.instructionId());
    m.put("chain", i.chain());
    m.put("status", i.status());
    m.put("entity", i.entity());
    m.put("intent", i.intent());
    m.put("asset", i.asset());
    m.put("amount", i.amount().toString());
    m.put("fromParty", i.fromParty());
    m.put("toParty", i.toParty());
    m.put("reference", i.reference());
    m.put("txHash", i.txHash());
    m.put("createdTimestamp", i.createdTimestamp());
    m.put("updatedAt", i.updatedAt());
    return m;
  }

  static Map<String, Object> auditView(AuditEntry e) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("id", e.id());
    m.put("event", e.eventType());
    m.put("status", e.status());
    m.put("timestamp", e.timestamp());
    m.put("actor", e.actor());
    m.put("detail", e.detail());
    m.put("txHash", e.txHash());
    m.put("before", e.before());
    m.put("after", e.after());
    m.put("hash", e.hash());
    return m;
  }
}
