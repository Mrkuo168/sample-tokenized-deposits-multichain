package com.sample.tokenizedcash.service;

import com.sample.tokenizedcash.config.PlatformProperties;
import com.sample.tokenizedcash.domain.ChainKind;
import com.sample.tokenizedcash.store.InstructionStore;
import java.time.Clock;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;
import org.springframework.stereotype.Component;

/** Runs the relayer and watcher loops per chain, plus idempotency housekeeping. */
@Component
@ConditionalOnProperty(prefix = "platform.workers", name = "enabled", havingValue = "true", matchIfMissing = true)
public class WorkerScheduler implements SchedulingConfigurer {
  private static final Logger log = LoggerFactory.getLogger(WorkerScheduler.class);

  private final RelayerService relayer;
  private final WatcherService watcher;
  private final InstructionStore store;
  private final PlatformProperties.Workers cfg;
  private final Clock clock;

  public WorkerScheduler(RelayerService relayer, WatcherService watcher, InstructionStore store,
      PlatformProperties props, Clock clock) {
    this.relayer = relayer;
    this.watcher = watcher;
    this.store = store;
    this.cfg = props.workers();
    this.clock = clock;
  }

  @Override
  public void configureTasks(ScheduledTaskRegistrar registrar) {
    for (ChainKind chain : cfg.chains()) {
      registrar.addFixedDelayTask(() -> safely("relayer " + chain, () -> relayer.relay(chain)), cfg.relayerInterval());
      registrar.addFixedDelayTask(() -> safely("watcher " + chain, () -> watcher.watch(chain)), cfg.watcherInterval());
    }
    registrar.addFixedDelayTask(() -> safely("housekeeping", () -> store.purgeExpiredIdempotency(clock.millis())),
        Duration.ofMinutes(10));
  }

  private static void safely(String name, Runnable task) {
    try {
      task.run();
    } catch (RuntimeException e) {
      log.error("{} tick failed: {}", name, e.getMessage(), e);
    }
  }
}
