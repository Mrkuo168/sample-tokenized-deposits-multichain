package com.sample.tokenizedcash.signer;

import com.sample.tokenizedcash.config.PlatformProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Builds the CSI signers. Only the "local" provider exists in this phase; it
 * refuses to start unless {@code platform.signer.allow-local-keys=true}, so a
 * production deployment cannot silently run with software keys. The HSM
 * (PKCS#11) and cloud KMS providers are the next phase of the port.
 */
@Configuration
public class SignerConfig {
  private static final Logger log = LoggerFactory.getLogger(SignerConfig.class);

  @Bean
  Signers signers(PlatformProperties props) {
    PlatformProperties.Signer cfg = props.signer();
    if (!"local".equals(cfg.provider())) {
      throw new IllegalStateException("Signer provider '" + cfg.provider() + "' is not available in this build");
    }
    if (!cfg.allowLocalKeys()) {
      throw new IllegalStateException(
          "Local signing keys are for development only. Set platform.signer.allow-local-keys=true to use them.");
    }
    log.warn("Using LOCAL software signing keys. Never use this mode in production.");
    return new Signers(local(cfg.caPrivateKey(), "CA"), local(cfg.mxPrivateKey(), "MX"));
  }

  private static CsiSigner local(String key, String label) {
    if (key == null || key.isBlank()) {
      LocalKeySigner signer = LocalKeySigner.random();
      log.warn("No {} key configured; generated an ephemeral key {}", label, signer.address());
      return signer;
    }
    return new LocalKeySigner(key);
  }
}
