package com.sample.tokenizedcash.store;

import com.sample.tokenizedcash.domain.ChainKind;
import com.sample.tokenizedcash.domain.CollateralLock;
import com.sample.tokenizedcash.domain.CollateralStatus;
import com.sample.tokenizedcash.domain.InstructionRecord;
import com.sample.tokenizedcash.domain.LifecycleStatus;
import com.sample.tokenizedcash.domain.PostingStatus;
import com.sample.tokenizedcash.domain.Reconciliation;
import com.sample.tokenizedcash.domain.ReconciliationStatus;
import com.sample.tokenizedcash.domain.RedemptionPosting;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * PostgreSQL persistence for instructions and their off-chain records
 * (replaces the DynamoDB single table). Every statement uses bind parameters.
 */
@Repository
public class InstructionStore {
  private final JdbcClient jdbc;
  private final boolean postgres;

  public InstructionStore(JdbcClient jdbc, javax.sql.DataSource dataSource) {
    this.jdbc = jdbc;
    this.postgres = isPostgres(dataSource);
  }

  private static boolean isPostgres(javax.sql.DataSource dataSource) {
    try (java.sql.Connection c = dataSource.getConnection()) {
      return c.getMetaData().getDatabaseProductName().toLowerCase(java.util.Locale.ROOT).contains("postgres");
    } catch (SQLException e) {
      throw new IllegalStateException("Cannot determine database type", e);
    }
  }

  /**
   * INSERT that silently skips an existing key. PostgreSQL: ON CONFLICT DO
   * NOTHING (safe under concurrency). H2 (tests/demo only): standard MERGE.
   */
  private String insertIgnore(String table, String keyColumn, String columns, String values) {
    if (postgres) {
      return "INSERT INTO " + table + " (" + columns + ") VALUES (" + values + ") ON CONFLICT (" + keyColumn
          + ") DO NOTHING";
    }
    String[] cols = columns.split(",\\s*");
    StringBuilder src = new StringBuilder();
    for (int i = 0; i < cols.length; i++) {
      src.append(i == 0 ? "" : ", ").append("s").append(i);
    }
    StringBuilder ins = new StringBuilder();
    for (int i = 0; i < cols.length; i++) {
      ins.append(i == 0 ? "" : ", ").append("s.s").append(i);
    }
    return "MERGE INTO " + table + " t USING (VALUES (" + values + ")) AS s(" + src + ") ON t." + keyColumn
        + " = s.s" + java.util.Arrays.asList(cols).indexOf(keyColumn) + " WHEN NOT MATCHED THEN INSERT ("
        + columns + ") VALUES (" + ins + ")";
  }

  // --- instructions -------------------------------------------------------

  /** Inserts a new instruction; false if one with this id already exists. */
  public boolean insertInstruction(InstructionRecord r) {
    int rows = jdbc.sql(insertIgnore("instruction", "instruction_id", """
        instruction_id, status, chain, entity, intent, asset, amount, from_party, to_party, \
        value_time, created_at, expiry, chain_id, nonce, message_digest, signature, signer, tx_hash, chain_ref, \
        canton_asset, canton_from_party, canton_to_party, fx_rate, fx_source, fx_timestamp, mxn_amount, \
        idempotency_key, reference, failure_reason, updated_at, created_timestamp""", """
        :id, :status, :chain, :entity, :intent, :asset, :amount, :fromParty, :toParty, \
        :valueTime, :createdAt, :expiry, :chainId, :nonce, :messageDigest, :signature, :signer, :txHash, :chainRef, \
        :cantonAsset, :cantonFromParty, :cantonToParty, :fxRate, :fxSource, :fxTimestamp, :mxnAmount, \
        :idempotencyKey, :reference, :failureReason, :updatedAt, :createdTimestamp"""))
        .param("id", r.instructionId())
        .param("status", r.status().name())
        .param("chain", r.chain().name())
        .param("entity", r.entity())
        .param("intent", r.intent())
        .param("asset", r.asset())
        .param("amount", dec(r.amount()))
        .param("fromParty", r.fromParty())
        .param("toParty", r.toParty())
        .param("valueTime", r.valueTime())
        .param("createdAt", r.createdAt())
        .param("expiry", r.expiry())
        .param("chainId", r.chainId())
        .param("nonce", r.nonce())
        .param("messageDigest", r.messageDigest())
        .param("signature", r.signature())
        .param("signer", r.signer())
        .param("txHash", r.txHash())
        .param("chainRef", r.chainRef())
        .param("cantonAsset", r.cantonAsset())
        .param("cantonFromParty", r.cantonFromParty())
        .param("cantonToParty", r.cantonToParty())
        .param("fxRate", r.fxRate())
        .param("fxSource", r.fxSource())
        .param("fxTimestamp", r.fxTimestamp())
        .param("mxnAmount", dec(r.mxnAmount()))
        .param("idempotencyKey", r.idempotencyKey())
        .param("reference", r.reference())
        .param("failureReason", r.failureReason())
        .param("updatedAt", r.updatedAt())
        .param("createdTimestamp", r.createdTimestamp())
        .update();
    return rows == 1;
  }

  public Optional<InstructionRecord> findInstruction(String instructionId) {
    return jdbc.sql("SELECT * FROM instruction WHERE instruction_id = :id")
        .param("id", instructionId)
        .query(INSTRUCTION)
        .optional();
  }

  public Optional<InstructionRecord> findInstructionForUpdate(String instructionId) {
    return jdbc.sql("SELECT * FROM instruction WHERE instruction_id = :id FOR UPDATE")
        .param("id", instructionId)
        .query(INSTRUCTION)
        .optional();
  }

  public List<InstructionRecord> listInstructions(LifecycleStatus status, int limit) {
    if (status == null) {
      return jdbc.sql("SELECT * FROM instruction ORDER BY created_timestamp DESC LIMIT :limit")
          .param("limit", limit)
          .query(INSTRUCTION)
          .list();
    }
    return jdbc.sql("SELECT * FROM instruction WHERE status = :status ORDER BY created_timestamp DESC LIMIT :limit")
        .param("status", status.name())
        .param("limit", limit)
        .query(INSTRUCTION)
        .list();
  }

  /**
   * Moves an instruction from one status to another (compare-and-set) and
   * clears its worker lease. Returns false if it was not in {@code from}.
   */
  public boolean transition(String instructionId, LifecycleStatus from, LifecycleStatus to, String chainRef,
      String txHash, String failureReason, long now) {
    int rows = jdbc.sql("""
        UPDATE instruction
           SET status = :to, updated_at = :now, lease_until = NULL,
               chain_ref = COALESCE(:chainRef, chain_ref),
               tx_hash = COALESCE(:txHash, tx_hash),
               failure_reason = COALESCE(:failureReason, failure_reason),
               submitted_at = CASE WHEN :to = 'SUBMITTED' THEN :now ELSE submitted_at END
         WHERE instruction_id = :id AND status = :from
        """)
        .param("to", to.name())
        .param("now", now)
        .param("chainRef", chainRef)
        .param("txHash", txHash)
        .param("failureReason", failureReason)
        .param("id", instructionId)
        .param("from", from.name())
        .update();
    return rows == 1;
  }

  /** Ids of instructions in {@code status} on {@code chain} whose lease is free, oldest first. */
  public List<String> findWork(LifecycleStatus status, ChainKind chain, long now, int limit) {
    return jdbc.sql("""
        SELECT instruction_id FROM instruction
         WHERE status = :status AND chain = :chain AND (lease_until IS NULL OR lease_until < :now)
         ORDER BY created_timestamp
         LIMIT :limit
        """)
        .param("status", status.name())
        .param("chain", chain.name())
        .param("now", now)
        .param("limit", limit)
        .query(String.class)
        .list();
  }

  /** Claims an instruction for one worker until {@code leaseUntil}; false if another replica holds it. */
  public boolean claim(String instructionId, LifecycleStatus status, long now, long leaseUntil) {
    int rows = jdbc.sql("""
        UPDATE instruction SET lease_until = :leaseUntil
         WHERE instruction_id = :id AND status = :status AND (lease_until IS NULL OR lease_until < :now)
        """)
        .param("leaseUntil", leaseUntil)
        .param("id", instructionId)
        .param("status", status.name())
        .param("now", now)
        .update();
    return rows == 1;
  }

  /** Releases a worker lease so the instruction is picked up again on the next tick. */
  public void releaseLease(String instructionId) {
    jdbc.sql("UPDATE instruction SET lease_until = NULL WHERE instruction_id = :id").param("id", instructionId).update();
  }

  /** When the instruction entered SUBMITTED (epoch ms), if it did. */
  public Optional<Long> submittedAt(String instructionId) {
    return jdbc.sql("SELECT submitted_at FROM instruction WHERE instruction_id = :id AND submitted_at IS NOT NULL")
        .param("id", instructionId)
        .query(Long.class)
        .optional();
  }

  // --- idempotency --------------------------------------------------------

  /** Reserves an idempotency key; false if it is already held (expired reservations are reclaimed). */
  public boolean reserveIdempotency(String key, String instructionId, long now, Long expiresAt) {
    jdbc.sql("DELETE FROM idempotency WHERE idem_key = :key AND expires_at IS NOT NULL AND expires_at < :now")
        .param("key", key)
        .param("now", now)
        .update();
    int rows = jdbc.sql(insertIgnore("idempotency", "idem_key", "idem_key, instruction_id, created_at, expires_at",
            ":key, :instructionId, :now, :expiresAt"))
        .param("key", key)
        .param("instructionId", instructionId)
        .param("now", now)
        .param("expiresAt", expiresAt)
        .update();
    return rows == 1;
  }

  public Optional<IdempotencyReservation> findIdempotency(String key) {
    return jdbc.sql("SELECT idem_key, instruction_id, created_at, expires_at FROM idempotency WHERE idem_key = :key")
        .param("key", key)
        .query((rs, i) -> new IdempotencyReservation(rs.getString("idem_key"), rs.getString("instruction_id"),
            rs.getLong("created_at"), nullableLong(rs, "expires_at")))
        .optional();
  }

  /** Housekeeping: drops expired idempotency reservations. */
  public int purgeExpiredIdempotency(long now) {
    return jdbc.sql("DELETE FROM idempotency WHERE expires_at IS NOT NULL AND expires_at < :now")
        .param("now", now)
        .update();
  }

  public record IdempotencyReservation(String key, String instructionId, long createdAt, Long expiresAt) {}

  // --- collateral ---------------------------------------------------------

  public void insertCollateral(CollateralLock c) {
    jdbc.sql("""
        INSERT INTO collateral_lock (instruction_id, status, currency, cad_amount, released_amount, account_ref,
          reference, locked_at, released_at, updated_at)
        VALUES (:id, :status, :currency, :cadAmount, :releasedAmount, :accountRef, :reference, :lockedAt,
          :releasedAt, :updatedAt)
        """)
        .param("id", c.instructionId())
        .param("status", c.status().name())
        .param("currency", c.currency())
        .param("cadAmount", dec(c.cadAmount()))
        .param("releasedAmount", dec(c.releasedAmount()))
        .param("accountRef", c.accountRef())
        .param("reference", c.reference())
        .param("lockedAt", c.lockedAt())
        .param("releasedAt", c.releasedAt())
        .param("updatedAt", c.updatedAt())
        .update();
  }

  public Optional<CollateralLock> findCollateral(String instructionId) {
    return jdbc.sql("SELECT * FROM collateral_lock WHERE instruction_id = :id")
        .param("id", instructionId)
        .query(COLLATERAL)
        .optional();
  }

  /** LOCKED collateral, oldest first, locked for update (FIFO release). */
  public List<CollateralLock> lockedCollateralForUpdate() {
    return jdbc.sql("SELECT * FROM collateral_lock WHERE status = 'LOCKED' ORDER BY locked_at, instruction_id FOR UPDATE")
        .query(COLLATERAL)
        .list();
  }

  public void updateCollateral(CollateralLock c) {
    jdbc.sql("""
        UPDATE collateral_lock
           SET status = :status, cad_amount = :cadAmount, released_amount = :releasedAmount,
               released_at = :releasedAt, updated_at = :updatedAt
         WHERE instruction_id = :id
        """)
        .param("status", c.status().name())
        .param("cadAmount", dec(c.cadAmount()))
        .param("releasedAmount", dec(c.releasedAmount()))
        .param("releasedAt", c.releasedAt())
        .param("updatedAt", c.updatedAt())
        .param("id", c.instructionId())
        .update();
  }

  // --- redemption postings -----------------------------------------------

  public void insertPosting(RedemptionPosting p) {
    jdbc.sql("""
        INSERT INTO redemption_posting (instruction_id, status, cad_amount, fx_rate, fx_source, fx_timestamp,
          mxn_amount, beneficiary, reference, created_at, updated_at, posted_at)
        VALUES (:id, :status, :cadAmount, :fxRate, :fxSource, :fxTimestamp, :mxnAmount, :beneficiary, :reference,
          :createdAt, :updatedAt, :postedAt)
        """)
        .param("id", p.instructionId())
        .param("status", p.status().name())
        .param("cadAmount", dec(p.cadAmount()))
        .param("fxRate", p.fxRate())
        .param("fxSource", p.fxSource())
        .param("fxTimestamp", p.fxTimestamp())
        .param("mxnAmount", dec(p.mxnAmount()))
        .param("beneficiary", p.beneficiary())
        .param("reference", p.reference())
        .param("createdAt", p.createdAt())
        .param("updatedAt", p.updatedAt())
        .param("postedAt", p.postedAt())
        .update();
  }

  public Optional<RedemptionPosting> findPosting(String instructionId) {
    return jdbc.sql("SELECT * FROM redemption_posting WHERE instruction_id = :id")
        .param("id", instructionId)
        .query(POSTING)
        .optional();
  }

  public boolean markPosted(String instructionId, long postedAt) {
    return jdbc.sql("""
        UPDATE redemption_posting SET status = 'POSTED', posted_at = :postedAt, updated_at = :postedAt
         WHERE instruction_id = :id AND status = 'PENDING'
        """)
        .param("postedAt", postedAt)
        .param("id", instructionId)
        .update() == 1;
  }

  // --- reconciliation -----------------------------------------------------

  public void upsertReconciliation(Reconciliation r) {
    jdbc.sql("DELETE FROM reconciliation WHERE instruction_id = :id").param("id", r.instructionId()).update();
    jdbc.sql("""
        INSERT INTO reconciliation (instruction_id, status, burn_amount, collateral_released, mxn_posted, fx_rate,
          burn_tx_hash, mint_instruction_id, collateral_account_ref, reconciled_at)
        VALUES (:id, :status, :burnAmount, :collateralReleased, :mxnPosted, :fxRate, :burnTxHash,
          :mintInstructionId, :collateralAccountRef, :reconciledAt)
        """)
        .param("id", r.instructionId())
        .param("status", r.status().name())
        .param("burnAmount", dec(r.burnAmount()))
        .param("collateralReleased", dec(r.collateralReleased()))
        .param("mxnPosted", dec(r.mxnPosted()))
        .param("fxRate", r.fxRate())
        .param("burnTxHash", r.burnTxHash())
        .param("mintInstructionId", r.mintInstructionId())
        .param("collateralAccountRef", r.collateralAccountRef())
        .param("reconciledAt", r.reconciledAt())
        .update();
  }

  public Optional<Reconciliation> findReconciliation(String instructionId) {
    return jdbc.sql("SELECT * FROM reconciliation WHERE instruction_id = :id")
        .param("id", instructionId)
        .query(RECONCILIATION)
        .optional();
  }

  // --- mapping ------------------------------------------------------------

  private static BigDecimal dec(BigInteger value) {
    return value == null ? null : new BigDecimal(value);
  }

  private static BigInteger bigint(ResultSet rs, String column) throws SQLException {
    BigDecimal value = rs.getBigDecimal(column);
    return value == null ? null : value.toBigIntegerExact();
  }

  private static Long nullableLong(ResultSet rs, String column) throws SQLException {
    long value = rs.getLong(column);
    return rs.wasNull() ? null : value;
  }

  private static final RowMapper<InstructionRecord> INSTRUCTION = (rs, i) -> new InstructionRecord(
      rs.getString("instruction_id"),
      LifecycleStatus.valueOf(rs.getString("status")),
      ChainKind.valueOf(rs.getString("chain")),
      rs.getString("entity"),
      rs.getInt("intent"),
      rs.getString("asset"),
      bigint(rs, "amount"),
      rs.getString("from_party"),
      rs.getString("to_party"),
      rs.getLong("value_time"),
      rs.getLong("created_at"),
      rs.getLong("expiry"),
      rs.getLong("chain_id"),
      rs.getString("nonce"),
      rs.getString("message_digest"),
      rs.getString("signature"),
      rs.getString("signer"),
      rs.getString("tx_hash"),
      rs.getString("chain_ref"),
      rs.getString("canton_asset"),
      rs.getString("canton_from_party"),
      rs.getString("canton_to_party"),
      nullableLong(rs, "fx_rate"),
      rs.getString("fx_source"),
      nullableLong(rs, "fx_timestamp"),
      bigint(rs, "mxn_amount"),
      rs.getString("idempotency_key"),
      rs.getString("reference"),
      rs.getString("failure_reason"),
      rs.getLong("updated_at"),
      rs.getLong("created_timestamp"));

  private static final RowMapper<CollateralLock> COLLATERAL = (rs, i) -> new CollateralLock(
      rs.getString("instruction_id"),
      CollateralStatus.valueOf(rs.getString("status")),
      rs.getString("currency"),
      bigint(rs, "cad_amount"),
      bigint(rs, "released_amount"),
      rs.getString("account_ref"),
      rs.getString("reference"),
      rs.getLong("locked_at"),
      nullableLong(rs, "released_at"),
      rs.getLong("updated_at"));

  private static final RowMapper<RedemptionPosting> POSTING = (rs, i) -> new RedemptionPosting(
      rs.getString("instruction_id"),
      PostingStatus.valueOf(rs.getString("status")),
      bigint(rs, "cad_amount"),
      rs.getLong("fx_rate"),
      rs.getString("fx_source"),
      rs.getLong("fx_timestamp"),
      bigint(rs, "mxn_amount"),
      rs.getString("beneficiary"),
      rs.getString("reference"),
      rs.getLong("created_at"),
      rs.getLong("updated_at"),
      nullableLong(rs, "posted_at"));

  private static final RowMapper<Reconciliation> RECONCILIATION = (rs, i) -> new Reconciliation(
      rs.getString("instruction_id"),
      ReconciliationStatus.valueOf(rs.getString("status")),
      bigint(rs, "burn_amount"),
      bigint(rs, "collateral_released"),
      bigint(rs, "mxn_posted"),
      rs.getLong("fx_rate"),
      rs.getString("burn_tx_hash"),
      rs.getString("mint_instruction_id"),
      rs.getString("collateral_account_ref"),
      rs.getLong("reconciled_at"));
}
