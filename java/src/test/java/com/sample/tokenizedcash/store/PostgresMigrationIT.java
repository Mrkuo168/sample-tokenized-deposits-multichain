package com.sample.tokenizedcash.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sample.tokenizedcash.audit.AuditTrail;
import com.sample.tokenizedcash.fx.FxService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Flyway migrations and the append-only audit trigger on a real PostgreSQL 16 (skipped without Docker). */
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class PostgresMigrationIT {
  @Container
  @ServiceConnection
  static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

  @Autowired FxService fx;
  @Autowired AuditTrail audit;
  @Autowired JdbcClient jdbc;

  @Test
  void migratesAndKeepsAuditAppendOnly() {
    fx.put(14045, "it");
    assertThat(audit.verifyChain().intact()).isTrue();
    assertThatThrownBy(() -> jdbc.sql("UPDATE audit_event SET detail = 'x'").update())
        .hasMessageContaining("append-only");
    assertThatThrownBy(() -> jdbc.sql("DELETE FROM audit_event").update())
        .hasMessageContaining("append-only");
  }
}
