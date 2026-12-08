package com.sample.tokenizedcash.security;

import com.sample.tokenizedcash.config.PlatformProperties;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

/**
 * API security. Production: OAuth 2.0 resource server validating JWTs from the
 * bank's IdP (client credentials for systems, OIDC for staff), roles from a
 * claim; mTLS is terminated at the ingress / service mesh. Demo: HTTP Basic
 * with configured users, for local runs only.
 */
@Configuration
public class SecurityConfig {
  private static final Logger log = LoggerFactory.getLogger(SecurityConfig.class);
  private static final String[] READERS = {Roles.VIEWER, Roles.AUDITOR, Roles.ISSUER, Roles.REDEEMER, Roles.FX_ADMIN};

  @Bean
  SecurityFilterChain api(HttpSecurity http, PlatformProperties props) throws Exception {
    PlatformProperties.Security cfg = props.security();
    http
        .csrf(csrf -> csrf.disable()) // stateless bearer/basic API, no cookies
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .headers(h -> h
            .contentSecurityPolicy(csp -> csp.policyDirectives("default-src 'none'; frame-ancestors 'none'"))
            .httpStrictTransportSecurity(hsts -> hsts.includeSubDomains(true).maxAgeInSeconds(31536000)))
        .authorizeHttpRequests(auth -> auth
            .requestMatchers("/actuator/health/**", "/actuator/info").permitAll()
            .requestMatchers(HttpMethod.POST, "/mint").hasRole(Roles.ISSUER)
            .requestMatchers(HttpMethod.POST, "/redeem").hasRole(Roles.REDEEMER)
            .requestMatchers(HttpMethod.POST, "/fx/rate").hasRole(Roles.FX_ADMIN)
            .requestMatchers(HttpMethod.POST, "/fx/convert").hasAnyRole(READERS)
            .requestMatchers(HttpMethod.GET, "/audit/**").hasRole(Roles.AUDITOR)
            .requestMatchers(HttpMethod.GET, "/instructions", "/instructions/**", "/fx/**", "/chain/**")
                .hasAnyRole(READERS)
            .anyRequest().denyAll());

    if (!cfg.corsAllowedOrigins().isEmpty()) {
      CorsConfiguration cors = new CorsConfiguration();
      cors.setAllowedOrigins(cfg.corsAllowedOrigins());
      cors.setAllowedMethods(List.of("GET", "POST"));
      cors.setAllowedHeaders(List.of("Authorization", "Content-Type", "Idempotency-Key"));
      UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
      source.registerCorsConfiguration("/**", cors);
      http.cors(c -> c.configurationSource(source));
    }

    switch (cfg.mode()) {
      case "oauth2" -> http.oauth2ResourceServer(o -> o.jwt(j -> j.jwtAuthenticationConverter(jwtRoles(cfg))));
      case "demo" -> {
        log.warn("SECURITY MODE 'demo': HTTP Basic with configured users. Never use outside local development.");
        http.httpBasic(Customizer.withDefaults()).userDetailsService(demoUsers(cfg.demoUsers()));
      }
      default -> throw new IllegalStateException("Unknown platform.security.mode: " + cfg.mode());
    }
    return http.build();
  }

  /** Maps the configured roles claim (string or list) to ROLE_* authorities. */
  static JwtAuthenticationConverter jwtRoles(PlatformProperties.Security cfg) {
    JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
    converter.setJwtGrantedAuthoritiesConverter(jwt -> {
      Collection<GrantedAuthority> out = new ArrayList<>();
      Object claim = jwt.getClaims().get(cfg.rolesClaim());
      if (claim instanceof Collection<?> values) {
        values.forEach(v -> out.add(new SimpleGrantedAuthority("ROLE_" + v)));
      } else if (claim instanceof String value) {
        for (String v : value.split("[ ,]+")) {
          if (!v.isBlank()) {
            out.add(new SimpleGrantedAuthority("ROLE_" + v));
          }
        }
      }
      return out;
    });
    return converter;
  }

  /** Users as {@code name:password:ROLE1|ROLE2}; password may carry a {bcrypt} prefix. */
  static InMemoryUserDetailsManager demoUsers(List<String> entries) {
    var encoder = PasswordEncoderFactories.createDelegatingPasswordEncoder();
    List<UserDetails> users = new ArrayList<>();
    for (String entry : entries) {
      String[] parts = entry.split(":", 3);
      if (parts.length != 3) {
        throw new IllegalStateException("demo user must be name:password:ROLES");
      }
      String password = parts[1].startsWith("{") ? parts[1] : encoder.encode(parts[1]);
      users.add(User.withUsername(parts[0]).password(password).roles(parts[2].split("\\|")).build());
    }
    return new InMemoryUserDetailsManager(users);
  }
}
