package com.sample.tokenizedcash.audit;

import com.sample.tokenizedcash.domain.LifecycleStatus;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.HexFormat;
import java.util.List;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Append-only audit trail. Each row records who (actor), when, what changed
 * (before/after JSON), and is linked into a SHA-256 hash chain so any edit or
 * deletion of a past row is detectable ({@link #verifyChain()}).
 *
 * <p>Appends must run inside the business transaction, so the audit row commits
 * or rolls back with the change it describes.
 */
@Service
public class AuditTrail {
  private final JdbcClient jdbc;
  private final JsonMapper json;
  private final Clock clock;

  public AuditTrail(JdbcClient jdbc, JsonMapper json, Clock clock) {
    this.jdbc = jdbc;
    this.json = json;
    this.clock = clock;
  }

  /** Records an event. {@code before}/{@code after} are serialized to JSON (null allowed). */
  @Transactional(propagation = Propagation.MANDATORY)
  public AuditEntry append(String instructionId, String eventType, LifecycleStatus status, String detail,
      String txHash, Object before, Object after) {
    String actor = currentActor();
    long now = clock.millis();
    String beforeJson = before == null ? null : json.writeValueAsString(before);
    String afterJson = after == null ? null : json.writeValueAsString(after);
    String statusName = status == null ? null : status.name();

    String prevHash = jdbc.sql("SELECT last_hash FROM audit_chain_head WHERE id = 1 FOR UPDATE")
        .query(String.class)
        .single();
    String hash = hash(prevHash, instructionId, eventType, statusName, actor, now, detail, txHash, beforeJson,
        afterJson);

    KeyHolder keys = new GeneratedKeyHolder();
    jdbc.sql("""
        INSERT INTO audit_event (instruction_id, event_type, status, actor, occurred_at, detail, tx_hash,
          before_state, after_state, prev_hash, row_hash)
        VALUES (:instructionId, :eventType, :status, :actor, :occurredAt, :detail, :txHash, :before, :after,
          :prevHash, :hash)
        """)
        .param("instructionId", instructionId)
        .param("eventType", eventType)
        .param("status", statusName)
        .param("actor", actor)
        .param("occurredAt", now)
        .param("detail", truncate(detail, 2000))
        .param("txHash", txHash)
        .param("before", beforeJson)
        .param("after", afterJson)
        .param("prevHash", prevHash)
        .param("hash", hash)
        .update(keys, "id");
    long id = keys.getKeyAs(Number.class).longValue();
    jdbc.sql("UPDATE audit_chain_head SET last_id = :id, last_hash = :hash WHERE id = 1")
        .param("id", id)
        .param("hash", hash)
        .update();
    return new AuditEntry(id, instructionId, eventType, statusName, actor, now, truncate(detail, 2000), txHash,
        beforeJson, afterJson, prevHash, hash);
  }

  public List<AuditEntry> forInstruction(String instructionId) {
    return jdbc.sql("SELECT * FROM audit_event WHERE instruction_id = :id ORDER BY id")
        .param("id", instructionId)
        .query(ROW)
        .list();
  }

  /** Recomputes the whole hash chain. Returns the first broken row id, or -1 if intact. */
  @Transactional(readOnly = true)
  public ChainCheck verifyChain() {
    List<AuditEntry> rows = jdbc.sql("SELECT * FROM audit_event ORDER BY id").query(ROW).list();
    String expectedPrev = "0".repeat(64);
    for (AuditEntry row : rows) {
      String recomputed = hash(row.prevHash(), row.instructionId(), row.eventType(), row.status(), row.actor(),
          row.timestamp(), row.detail(), row.txHash(), row.before(), row.after());
      if (!row.prevHash().equals(expectedPrev) || !recomputed.equals(row.hash())) {
        return new ChainCheck(false, rows.size(), row.id());
      }
      expectedPrev = row.hash();
    }
    String head = jdbc.sql("SELECT last_hash FROM audit_chain_head WHERE id = 1").query(String.class).single();
    return new ChainCheck(head.equals(expectedPrev), rows.size(), head.equals(expectedPrev) ? -1 : 0);
  }

  public record ChainCheck(boolean intact, int rows, long firstBrokenId) {}

  /** The authenticated user, or {@code system:<thread>} for background workers. */
  static String currentActor() {
    Authentication auth = SecurityContextHolder.getContext().getAuthentication();
    if (auth != null && auth.isAuthenticated() && auth.getName() != null) {
      return truncate(auth.getName(), 128);
    }
    return "system:" + Thread.currentThread().getName().replaceAll("-\\d+$", "");
  }

  static String hash(String prevHash, String instructionId, String eventType, String status, String actor,
      long occurredAt, String detail, String txHash, String before, String after) {
    try {
      MessageDigest sha = MessageDigest.getInstance("SHA-256");
      for (String field : new String[] {prevHash, instructionId, eventType, status, actor,
          Long.toString(occurredAt), truncate(detail, 2000), txHash, before, after}) {
        byte[] bytes = field == null ? new byte[0] : field.getBytes(StandardCharsets.UTF_8);
        sha.update(java.nio.ByteBuffer.allocate(5).put((byte) (field == null ? 0 : 1)).putInt(bytes.length).array());
        sha.update(bytes);
      }
      return HexFormat.of().formatHex(sha.digest());
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  private static String truncate(String s, int max) {
    return s == null || s.length() <= max ? s : s.substring(0, max);
  }

  private static final RowMapper<AuditEntry> ROW = (rs, i) -> new AuditEntry(
      rs.getLong("id"),
      rs.getString("instruction_id"),
      rs.getString("event_type"),
      rs.getString("status"),
      rs.getString("actor"),
      rs.getLong("occurred_at"),
      rs.getString("detail"),
      rs.getString("tx_hash"),
      rs.getString("before_state"),
      rs.getString("after_state"),
      rs.getString("prev_hash"),
      rs.getString("row_hash"));
}
