package com.sample.tokenizedcash;

import com.sample.tokenizedcash.audit.AuditTrail;
import com.sample.tokenizedcash.chain.ChainAdapters;
import com.sample.tokenizedcash.domain.ChainKind;
import com.sample.tokenizedcash.domain.InstructionRecord;
import com.sample.tokenizedcash.service.RelayerService;
import com.sample.tokenizedcash.service.WatcherService;
import com.sample.tokenizedcash.store.InstructionStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/** Full application on H2 (PostgreSQL mode) with simulated ledgers; workers are driven by the tests. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
public abstract class IntegrationTestBase {
  @Autowired protected MockMvc mvc;
  @Autowired protected InstructionStore store;
  @Autowired protected AuditTrail audit;
  @Autowired protected RelayerService relayer;
  @Autowired protected WatcherService watcher;
  @Autowired protected ChainAdapters adapters;

  /** Runs relayer + watcher rounds until nothing is left to do on the chain. */
  protected void settle(ChainKind chain) {
    for (int i = 0; i < 10; i++) {
      int work = relayer.relay(chain) + watcher.watch(chain);
      if (work == 0) {
        return;
      }
    }
  }

  protected InstructionRecord instruction(String id) {
    return store.findInstruction(id).orElseThrow();
  }
}
