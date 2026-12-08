package com.sample.tokenizedcash.config;

import java.net.http.HttpClient;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.List;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import okhttp3.ConnectionSpec;
import okhttp3.OkHttpClient;
import okhttp3.TlsVersion;
import org.springframework.http.client.JdkClientHttpRequestFactory;

/** Outbound HTTP clients restricted to TLS 1.2 / 1.3. */
public final class TlsClients {
  public static final String[] PROTOCOLS = {"TLSv1.3", "TLSv1.2"};

  private TlsClients() {}

  public static JdkClientHttpRequestFactory jdkRequestFactory(Duration timeout) {
    try {
      SSLParameters params = SSLContext.getDefault().getDefaultSSLParameters();
      params.setProtocols(PROTOCOLS);
      HttpClient client = HttpClient.newBuilder()
          .sslParameters(params)
          .connectTimeout(Duration.ofSeconds(10))
          .followRedirects(HttpClient.Redirect.NEVER)
          .build();
      JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(client);
      factory.setReadTimeout(timeout);
      return factory;
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  /** OkHttp client for web3j: TLS 1.2+ with modern cipher suites; plain http allowed for in-cluster RPC. */
  public static OkHttpClient okHttp() {
    ConnectionSpec tls = new ConnectionSpec.Builder(ConnectionSpec.MODERN_TLS)
        .tlsVersions(TlsVersion.TLS_1_3, TlsVersion.TLS_1_2)
        .build();
    return new OkHttpClient.Builder()
        .connectionSpecs(List.of(tls, ConnectionSpec.CLEARTEXT))
        .connectTimeout(Duration.ofSeconds(10))
        .readTimeout(Duration.ofSeconds(30))
        .build();
  }
}
