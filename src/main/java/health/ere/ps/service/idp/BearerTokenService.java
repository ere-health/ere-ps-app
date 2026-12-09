package health.ere.ps.service.idp;

import com.github.benmanes.caffeine.cache.AsyncLoadingCache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.google.common.annotations.VisibleForTesting;
import health.ere.ps.config.RuntimeConfig;
import health.ere.ps.model.idp.client.IdpTokenResult;
import health.ere.ps.model.idp.client.token.JsonWebToken;
import health.ere.ps.service.connector.cards.ConnectorCardsService;
import health.ere.ps.service.connector.certificate.CardCertificateReaderService;
import health.ere.ps.service.idp.client.IdpClient;
import health.ere.ps.websocket.ExceptionWithReplyToException;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;
import jakarta.websocket.Session;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.security.cert.X509Certificate;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.logging.Level;
import java.util.logging.Logger;

import static health.ere.ps.service.connector.cards.ConnectorCardsService.CardHandleType.SMC_B;

@SuppressWarnings("CdiInjectionPointsInspection")
@ApplicationScoped
public class BearerTokenService {
    private static final Logger log = Logger.getLogger(BearerTokenService.class.getName());
    static final int DEFAULT_LOAD_TIMEOUT_IN_SECONDS = 20;
    static final int DEFAULT_FAILURE_BACKOFF_IN_SECONDS = 10;

    private final IdpClient idpClient;
    private final CardCertificateReaderService cardCertificateReaderService;
    private final ConnectorCardsService connectorCardsService;
    private final Event<Exception> exceptionEvent;
    private final AsyncLoadingCache<RuntimeConfig, String> tokenCache;
    private final int refreshDurationInSeconds;
    private final int loadTimeoutInSeconds;
    private final int failureBackoffInSeconds;
    /**
     * Until when (epoch millis) a configuration is not asked again after a failed or timed out IDP login.
     */
    private final Map<RuntimeConfig, Long> failedUntil = new ConcurrentHashMap<>();

    private ScheduledExecutorService emergencyExecutor;

    public BearerTokenService(
        IdpClient idpClient,
        CardCertificateReaderService cardCertificateReaderService,
        ConnectorCardsService connectorCardsService,
        Event<Exception> exceptionEvent,
        ExecutorService managedExecutor,
        int refreshDurationInSeconds,
        int expireDurationInSeconds
    ) {
        this(
            idpClient, cardCertificateReaderService, connectorCardsService, exceptionEvent, managedExecutor,
            refreshDurationInSeconds, expireDurationInSeconds, DEFAULT_LOAD_TIMEOUT_IN_SECONDS, DEFAULT_FAILURE_BACKOFF_IN_SECONDS
        );
    }

    @Inject
    public BearerTokenService(
        IdpClient idpClient,
        CardCertificateReaderService cardCertificateReaderService,
        ConnectorCardsService connectorCardsService,
        Event<Exception> exceptionEvent,
        ExecutorService managedExecutor,
        @ConfigProperty(name = "BearerTokenService.refreshDurationInSeconds", defaultValue = "240") int refreshDurationInSeconds,
        @ConfigProperty(name = "BearerTokenService.expireDurationInSeconds", defaultValue = "290") int expireDurationInSeconds,
        @ConfigProperty(name = "BearerTokenService.loadTimeoutInSeconds", defaultValue = "20") int loadTimeoutInSeconds,
        @ConfigProperty(name = "BearerTokenService.failureBackoffInSeconds", defaultValue = "10") int failureBackoffInSeconds
    ) {
        this.idpClient = idpClient;
        this.cardCertificateReaderService = cardCertificateReaderService;
        this.connectorCardsService = connectorCardsService;
        this.exceptionEvent = exceptionEvent;
        this.refreshDurationInSeconds = refreshDurationInSeconds;
        if (expireDurationInSeconds < 1) throw new IllegalArgumentException("expireDurationInSeconds must be positive");
        if (refreshDurationInSeconds >= expireDurationInSeconds)
            throw new IllegalArgumentException("refreshDurationInSeconds must be less then expireDurationInSeconds");
        if (loadTimeoutInSeconds < 1) throw new IllegalArgumentException("loadTimeoutInSeconds must be positive");
        if (failureBackoffInSeconds < 0) throw new IllegalArgumentException("failureBackoffInSeconds must not be negative");
        this.loadTimeoutInSeconds = loadTimeoutInSeconds;
        this.failureBackoffInSeconds = failureBackoffInSeconds;
        // The IDP login runs on the executor, never on the calling thread: callers are often event loop threads
        // (websocket handshake to the cardlink server) and the login can hang in the connector, e.g. in a VerifyPin
        // that waits for a PIN on the card terminal. All callers of a configuration share one login, wait for it
        // for loadTimeoutInSeconds at most, and a failed login is not repeated for failureBackoffInSeconds.
        tokenCache = Caffeine.newBuilder()
            .refreshAfterWrite(Duration.ofSeconds(refreshDurationInSeconds))
            .expireAfterWrite(Duration.ofSeconds(expireDurationInSeconds))
            .executor(managedExecutor)
            .buildAsync((runtimeConfig, executor) -> loadBearerToken(runtimeConfig, executor));
    }

    /**
     * Requests a new bearer token from the IDP for the default configuration, bypassing the token cache.
     */
    public String requestBearerToken() {
        return requestBearerToken(null);
    }

    /**
     * Requests a new bearer token from the IDP, bypassing the token cache. This is also the loader of the
     * token cache, use {@link #getBearerToken(RuntimeConfig)} to get a cached token.
     */
    public String requestBearerToken(RuntimeConfig runtimeConfig) {
        return requestBearerToken(runtimeConfig, null, null);
    }

    /**
     * Requests a new bearer token from the IDP, bypassing the token cache. Errors are reported to the given
     * websocket session.
     */
    public String requestBearerToken(RuntimeConfig runtimeConfig, Session replyTo, String replyToMessageId) {
        try {
            boolean smcbHandleValid = runtimeConfig != null && runtimeConfig.getSMCBHandle() != null;
            String cardHandle = smcbHandleValid
                ? runtimeConfig.getSMCBHandle()
                : connectorCardsService.getConnectorCardHandle(SMC_B, runtimeConfig);
            log.fine(() -> "Request new bearer token for " + cardHandle);

            X509Certificate x509Certificate = cardCertificateReaderService.retrieveSmcbCardCertificate(
                cardHandle, runtimeConfig
            );
            IdpTokenResult idpTokenResult;
            try {
                idpTokenResult = idpClient.login(x509Certificate, runtimeConfig);
            } catch (Exception e) {
                try {
                    log.warning(String.format(
                        "IDP rejected the login with the AUT certificate of %s: subject=%s, issuer=%s, serial=%s, valid %s - %s. Connector check: %s",
                        cardHandle, x509Certificate.getSubjectX500Principal(), x509Certificate.getIssuerX500Principal(),
                        x509Certificate.getSerialNumber().toString(16), x509Certificate.getNotBefore(), x509Certificate.getNotAfter(),
                        cardCertificateReaderService.verifyCertificate(x509Certificate, runtimeConfig)));
                } catch (Exception diagnosticsException) {
                    // the diagnostics must never hide the reason why the IDP rejected the login
                    log.warning("IDP rejected the login with the AUT certificate of " + cardHandle + ", diagnostics failed: " + diagnosticsException);
                }
                throw e;
            }

            JsonWebToken accessToken = idpTokenResult.getAccessToken();
            ZonedDateTime expiresAt = accessToken.getExpiresAt();
            ZonedDateTime refreshAt = ZonedDateTime.now().plusSeconds(refreshDurationInSeconds);
            if (expiresAt.isBefore(refreshAt)) {
                // we expect a fix expiry duration of the jwt. This is a backup strategy if somebody changes the expiry but this is not supposed to happen
                log.severe(() -> "Bearer token expires before it is refreshed! Please change config 'BearerTokenService.refreshDurationInMinutes' to a value less then " + Duration.between(accessToken.getIssuedAt(), expiresAt));
                evictCacheEntryAt(runtimeConfig, expiresAt.minusSeconds(10));
            }
            return accessToken.getRawString();
        } catch (Exception e) {
            log.log(Level.SEVERE, "Bearer token could not be obtained for IDP login", e);
            exceptionEvent.fireAsync(new ExceptionWithReplyToException(e, replyTo, replyToMessageId));
            throw new RuntimeException("Idp login did not work, couldn't request bearer token", e);
        }
    }

    @VisibleForTesting
    void evictCacheEntryAt(RuntimeConfig runtimeConfig, ZonedDateTime targetTime) {
        if (emergencyExecutor == null) {
            emergencyExecutor = Executors.newScheduledThreadPool(1);
        }
        long millisToSleep = Duration.between(ZonedDateTime.now(), targetTime).toMillis();
        if (millisToSleep > 0) {
            emergencyExecutor.schedule(() -> tokenCache.synchronous().refresh(runtimeConfig), millisToSleep, TimeUnit.MILLISECONDS);
        }
    }

    @VisibleForTesting
    public void addBearerToken(RuntimeConfig config, String bearerTokens) {
        this.tokenCache.synchronous().put(config, bearerTokens);
    }

    public String getBearerToken(RuntimeConfig runtimeConfig, Session replyTo, String messageId) {
        try {
            return getBearerToken(runtimeConfig);
        } catch (Exception e) {
            exceptionEvent.fireAsync(new ExceptionWithReplyToException(e, replyTo, messageId));
            throw new RuntimeException("Error requesting bearer token", e);
        }
    }

    /**
     * Returns the cached bearer token of the configuration, or logs in at the IDP. Never blocks longer than
     * BearerTokenService.loadTimeoutInSeconds and fails immediately while the last login of this configuration
     * failed less than BearerTokenService.failureBackoffInSeconds ago.
     */
    public String getBearerToken(RuntimeConfig runtimeConfig) {
        CompletableFuture<String> cached = tokenCache.getIfPresent(runtimeConfig);
        if (cached != null && cached.isDone() && !cached.isCompletedExceptionally()) {
            // a token that is still valid is used even if its background refresh failed
            return cached.join();
        }
        Long retryAt = failedUntil.get(runtimeConfig);
        if (retryAt != null) {
            if (System.currentTimeMillis() < retryAt) {
                throw new IllegalStateException(
                    "Bearer token not requested, the last IDP login failed less than " + failureBackoffInSeconds + " s ago"
                );
            }
            failedUntil.remove(runtimeConfig, retryAt);
        }
        CompletableFuture<String> future = tokenCache.get(runtimeConfig);
        try {
            return future.get(loadTimeoutInSeconds, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for the bearer token", e);
        } catch (TimeoutException e) {
            throw new IllegalStateException("Bearer token could not be obtained within " + loadTimeoutInSeconds + " s", e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof TimeoutException) {
                throw new IllegalStateException("Bearer token could not be obtained within " + loadTimeoutInSeconds + " s", cause);
            }
            if (cause instanceof RuntimeException runtimeException) {
                throw runtimeException;
            }
            throw new IllegalStateException("Bearer token could not be obtained", cause);
        }
    }

    /**
     * Loader of the token cache. The returned future fails after loadTimeoutInSeconds, the cache then drops the
     * entry, so that a login hanging in the connector blocks neither its callers nor the next login.
     */
    private CompletableFuture<String> loadBearerToken(RuntimeConfig runtimeConfig, java.util.concurrent.Executor executor) {
        return CompletableFuture
            .supplyAsync(() -> requestBearerToken(runtimeConfig), executor)
            .orTimeout(loadTimeoutInSeconds, TimeUnit.SECONDS)
            .whenComplete((token, throwable) -> {
                if (throwable == null) {
                    failedUntil.remove(runtimeConfig);
                } else {
                    if (throwable instanceof TimeoutException) {
                        log.severe(() -> "IDP login for " + (runtimeConfig == null ? null : runtimeConfig.getSMCBHandle())
                            + " did not finish within " + loadTimeoutInSeconds + " s, it is abandoned");
                    }
                    if (failureBackoffInSeconds > 0) {
                        failedUntil.put(runtimeConfig, System.currentTimeMillis() + failureBackoffInSeconds * 1000L);
                    }
                }
            });
    }
}