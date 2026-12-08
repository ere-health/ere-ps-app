package health.ere.ps.service.idp;

import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.LoadingCache;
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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

import static health.ere.ps.service.connector.cards.ConnectorCardsService.CardHandleType.SMC_B;

@SuppressWarnings("CdiInjectionPointsInspection")
@ApplicationScoped
public class BearerTokenService {
    private static final Logger log = Logger.getLogger(BearerTokenService.class.getName());

    private final IdpClient idpClient;
    private final CardCertificateReaderService cardCertificateReaderService;
    private final ConnectorCardsService connectorCardsService;
    private final Event<Exception> exceptionEvent;
    private final LoadingCache<RuntimeConfig, String> tokenCache;
    private final int refreshDurationInSeconds;

    private ScheduledExecutorService emergencyExecutor;

    @Inject
    public BearerTokenService(
        IdpClient idpClient,
        CardCertificateReaderService cardCertificateReaderService,
        ConnectorCardsService connectorCardsService,
        Event<Exception> exceptionEvent,
        ExecutorService managedExecutor,
        @ConfigProperty(name = "BearerTokenService.refreshDurationInSeconds", defaultValue = "240") int refreshDurationInSeconds,
        @ConfigProperty(name = "BearerTokenService.expireDurationInSeconds", defaultValue = "290") int expireDurationInSeconds
    ) {
        this.idpClient = idpClient;
        this.cardCertificateReaderService = cardCertificateReaderService;
        this.connectorCardsService = connectorCardsService;
        this.exceptionEvent = exceptionEvent;
        this.refreshDurationInSeconds = refreshDurationInSeconds;
        if (expireDurationInSeconds < 1) throw new IllegalArgumentException("expireDurationInSeconds must be positive");
        if (refreshDurationInSeconds >= expireDurationInSeconds)
            throw new IllegalArgumentException("refreshDurationInSeconds must be less then expireDurationInSeconds");
        tokenCache = Caffeine.newBuilder()
            .refreshAfterWrite(Duration.ofSeconds(refreshDurationInSeconds))
            .expireAfterWrite(Duration.ofSeconds(expireDurationInSeconds))
            .executor(managedExecutor)
            .build(this::requestBearerToken);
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
            emergencyExecutor.schedule(() -> tokenCache.refresh(runtimeConfig), millisToSleep, TimeUnit.MILLISECONDS);
        }
    }

    @VisibleForTesting
    public void addBearerToken(RuntimeConfig config, String bearerTokens) {
        this.tokenCache.put(config, bearerTokens);
    }

    public String getBearerToken(RuntimeConfig runtimeConfig, Session replyTo, String messageId) {
        try {
            return tokenCache.get(runtimeConfig);
        } catch (Exception e) {
            exceptionEvent.fireAsync(new ExceptionWithReplyToException(e, replyTo, messageId));
            throw new RuntimeException("Error requesting bearer token", e);
        }
    }

    public String getBearerToken(RuntimeConfig runtimeConfig) {
        return tokenCache.get(runtimeConfig);
    }
}