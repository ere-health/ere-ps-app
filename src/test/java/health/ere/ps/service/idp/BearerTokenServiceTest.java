package health.ere.ps.service.idp;

import health.ere.ps.config.RuntimeConfig;
import health.ere.ps.model.idp.client.IdpTokenResult;
import health.ere.ps.model.idp.client.token.JsonWebToken;
import health.ere.ps.service.connector.cards.ConnectorCardsService;
import health.ere.ps.service.connector.certificate.CardCertificateReaderService;
import health.ere.ps.service.idp.client.IdpClient;
import health.ere.ps.websocket.ExceptionWithReplyToException;
import jakarta.enterprise.event.Event;
import jakarta.websocket.Session;
import org.jose4j.jws.AlgorithmIdentifiers;
import org.jose4j.jws.JsonWebSignature;
import org.jose4j.jwt.JwtClaims;
import org.jose4j.keys.HmacKey;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static health.ere.ps.service.connector.cards.ConnectorCardsService.CardHandleType.SMC_B;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.notNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BearerTokenServiceTest {
    private static final ExecutorService pool = Executors.newSingleThreadExecutor();

    private static final String CARD_HANDLE = "test-card-handle";
    private static final String ACCESS_TOKEN = "test-bearer-token-12345";
    private static final String REPLY_TO_MESSAGE_ID = "message-123";

    @Mock
    private IdpClient idpClient;

    @Mock
    private CardCertificateReaderService cardCertificateReaderService;

    @Mock
    private ConnectorCardsService connectorCardsService;

    @Mock
    private Event<Exception> exceptionEvent;

    @Mock
    private RuntimeConfig runtimeConfig;

    @Mock
    private Session session;

    @Mock
    private X509Certificate x509Certificate;

    @Mock
    private IdpTokenResult idpTokenResult;

    @Mock
    private JsonWebToken accessToken;

    @Captor
    private ArgumentCaptor<ExceptionWithReplyToException> exceptionCaptor;

    private BearerTokenService bearerTokenService;

    @BeforeEach
    void setUp() {
        bearerTokenService = new BearerTokenService(
            idpClient, cardCertificateReaderService, connectorCardsService, exceptionEvent, pool, 240, 290
        );
    }

    @AfterAll
    public static void tearDown() {
        pool.shutdownNow();
    }

    @Test
    void requestBearerToken_withNoParameters_shouldReturnAccessToken() throws Exception {
        // Arrange
        when(connectorCardsService.getConnectorCardHandle(eq(SMC_B), isNull())).thenReturn(CARD_HANDLE);
        when(cardCertificateReaderService.retrieveSmcbCardCertificate(eq(CARD_HANDLE), isNull())).thenReturn(x509Certificate);
        when(idpClient.login(eq(x509Certificate), isNull())).thenReturn(idpTokenResult);
        when(idpTokenResult.getAccessToken()).thenReturn(accessToken);
        when(accessToken.getExpiresAt()).thenReturn(ZonedDateTime.now().plusMinutes(5));
        when(accessToken.getRawString()).thenReturn(ACCESS_TOKEN);

        // Act
        String result = bearerTokenService.requestBearerToken();

        // Assert
        assertEquals(ACCESS_TOKEN, result);
        verify(connectorCardsService).getConnectorCardHandle(SMC_B, null);
        verify(cardCertificateReaderService).retrieveSmcbCardCertificate(CARD_HANDLE, null);
        verify(idpClient).login(x509Certificate, null);
        verifyNoInteractions(exceptionEvent);
    }

    @Test
    void requestBearerToken_withRuntimeConfig_shouldReturnAccessToken() throws Exception {
        // Arrange
        when(connectorCardsService.getConnectorCardHandle(eq(SMC_B), eq(runtimeConfig))).thenReturn(CARD_HANDLE);
        when(cardCertificateReaderService.retrieveSmcbCardCertificate(eq(CARD_HANDLE), eq(runtimeConfig))).thenReturn(x509Certificate);
        when(idpClient.login(eq(x509Certificate), eq(runtimeConfig))).thenReturn(idpTokenResult);
        when(idpTokenResult.getAccessToken()).thenReturn(accessToken);
        when(accessToken.getExpiresAt()).thenReturn(ZonedDateTime.now().plusMinutes(5));
        when(accessToken.getRawString()).thenReturn(ACCESS_TOKEN);

        // Act
        String result = bearerTokenService.requestBearerToken(runtimeConfig);

        // Assert
        assertEquals(ACCESS_TOKEN, result);
        verify(connectorCardsService).getConnectorCardHandle(SMC_B, runtimeConfig);
        verify(cardCertificateReaderService).retrieveSmcbCardCertificate(CARD_HANDLE, runtimeConfig);
        verify(idpClient).login(x509Certificate, runtimeConfig);
        verifyNoInteractions(exceptionEvent);
    }

    @Test
    void requestBearerToken_withValidSMCBHandle_shouldUseSMCBHandleFromConfig() throws Exception {
        // Arrange
        String configCardHandle = "config-card-handle";
        when(runtimeConfig.getSMCBHandle()).thenReturn(configCardHandle);
        when(cardCertificateReaderService.retrieveSmcbCardCertificate(eq(configCardHandle), eq(runtimeConfig))).thenReturn(x509Certificate);
        when(idpClient.login(eq(x509Certificate), eq(runtimeConfig))).thenReturn(idpTokenResult);
        when(idpTokenResult.getAccessToken()).thenReturn(accessToken);
        when(accessToken.getExpiresAt()).thenReturn(ZonedDateTime.now().plusMinutes(5));
        when(accessToken.getRawString()).thenReturn(ACCESS_TOKEN);

        // Act
        String result = bearerTokenService.requestBearerToken(runtimeConfig, session, REPLY_TO_MESSAGE_ID);

        // Assert
        assertEquals(ACCESS_TOKEN, result);
        verify(runtimeConfig, times(2)).getSMCBHandle(); // Called twice: once for null check, once to get value
        verify(connectorCardsService, never()).getConnectorCardHandle(
                any(ConnectorCardsService.CardHandleType.class),
                any(RuntimeConfig.class)
        );
        verify(cardCertificateReaderService).retrieveSmcbCardCertificate(configCardHandle, runtimeConfig);
    }

    @Test
    void requestBearerToken_withNullSMCBHandle_shouldRetrieveCardHandleFromConnector() throws Exception {
        // Arrange
        when(runtimeConfig.getSMCBHandle()).thenReturn(null);
        when(connectorCardsService.getConnectorCardHandle(eq(SMC_B), eq(runtimeConfig))).thenReturn(CARD_HANDLE);
        when(cardCertificateReaderService.retrieveSmcbCardCertificate(eq(CARD_HANDLE), eq(runtimeConfig))).thenReturn(x509Certificate);
        when(idpClient.login(eq(x509Certificate), eq(runtimeConfig))).thenReturn(idpTokenResult);
        when(idpTokenResult.getAccessToken()).thenReturn(accessToken);
        when(accessToken.getExpiresAt()).thenReturn(ZonedDateTime.now().plusMinutes(5));
        when(accessToken.getRawString()).thenReturn(ACCESS_TOKEN);

        // Act
        String result = bearerTokenService.requestBearerToken(runtimeConfig, session, REPLY_TO_MESSAGE_ID);

        // Assert
        assertEquals(ACCESS_TOKEN, result);
        verify(connectorCardsService).getConnectorCardHandle(SMC_B, runtimeConfig);
    }

    @Test
    void requestBearerToken_whenCardHandleRetrievalFails_shouldThrowRuntimeExceptionAndFireEvent() throws Exception {
        // Arrange
        Exception originalException = new RuntimeException("Card handle retrieval failed");
        when(connectorCardsService.getConnectorCardHandle(eq(SMC_B), eq(runtimeConfig))).thenThrow(originalException);

        // Act & Assert
        RuntimeException thrown = assertThrows(RuntimeException.class, () ->
                bearerTokenService.requestBearerToken(runtimeConfig, session, REPLY_TO_MESSAGE_ID)
        );

        assertEquals(originalException, thrown.getCause());
        verify(exceptionEvent).fireAsync(exceptionCaptor.capture());
        ExceptionWithReplyToException capturedException = exceptionCaptor.getValue();
        assertEquals(originalException, capturedException.getException());
        assertEquals(session, capturedException.getReplyTo());
        assertEquals(REPLY_TO_MESSAGE_ID, capturedException.getMessageId());
    }

    @Test
    void requestBearerToken_whenCertificateRetrievalFails_shouldThrowRuntimeExceptionAndFireEvent() throws Exception {
        // Arrange
        Exception originalException = new RuntimeException("Certificate retrieval failed");
        when(connectorCardsService.getConnectorCardHandle(eq(SMC_B), isNull())).thenReturn(CARD_HANDLE);
        when(cardCertificateReaderService.retrieveSmcbCardCertificate(eq(CARD_HANDLE), isNull())).thenThrow(originalException);

        // Act & Assert
        RuntimeException thrown = assertThrows(RuntimeException.class, () ->
                bearerTokenService.requestBearerToken()
        );

        assertEquals(originalException, thrown.getCause());
        verify(exceptionEvent).fireAsync(exceptionCaptor.capture());
        ExceptionWithReplyToException capturedException = exceptionCaptor.getValue();
        assertEquals(originalException, capturedException.getException());
        assertNull(capturedException.getReplyTo());
        assertNull(capturedException.getMessageId());
    }

    @Test
    void requestBearerToken_whenIdpLoginFails_shouldThrowRuntimeExceptionAndFireEvent() throws Exception {
        // Arrange
        Exception originalException = new RuntimeException("IDP login failed");
        when(connectorCardsService.getConnectorCardHandle(eq(SMC_B), isNull())).thenReturn(CARD_HANDLE);
        when(cardCertificateReaderService.retrieveSmcbCardCertificate(eq(CARD_HANDLE), isNull())).thenReturn(x509Certificate);
        when(idpClient.login(eq(x509Certificate), isNull())).thenThrow(originalException);

        // Act & Assert
        RuntimeException thrown = assertThrows(RuntimeException.class, () ->
                bearerTokenService.requestBearerToken()
        );

        assertEquals(originalException, thrown.getCause());
        verify(exceptionEvent).fireAsync(exceptionCaptor.capture());
        ExceptionWithReplyToException capturedException = exceptionCaptor.getValue();
        assertEquals(originalException, capturedException.getException());
        assertNull(capturedException.getReplyTo());
        assertNull(capturedException.getMessageId());
    }

    @Test
    void requestBearerToken_withReplyToAndMessageId_shouldPassThemToExceptionEvent() throws Exception {
        // Arrange
        Exception originalException = new RuntimeException("Test exception");
        when(connectorCardsService.getConnectorCardHandle(eq(SMC_B), eq(runtimeConfig))).thenThrow(originalException);

        // Act & Assert
        assertThrows(RuntimeException.class, () ->
                bearerTokenService.requestBearerToken(runtimeConfig, session, REPLY_TO_MESSAGE_ID)
        );

        verify(exceptionEvent).fireAsync(exceptionCaptor.capture());
        ExceptionWithReplyToException capturedException = exceptionCaptor.getValue();
        assertEquals(session, capturedException.getReplyTo());
        assertEquals(REPLY_TO_MESSAGE_ID, capturedException.getMessageId());
    }

    @Test
    void testParallelAccess() throws InterruptedException {
        var mockjwt = "this is a jwt";
        var bearerTokenService = new BearerTokenService(null, null, null, null, pool, 5, 6) {
            @Override
            public String requestBearerToken(RuntimeConfig runtimeConfig) {
                return mockjwt;
            }
        };

        int parallel = 10;
        var latch = new CountDownLatch(parallel);
        var hasError = new AtomicBoolean();
        var threads = IntStream.range(0, parallel)
                .mapToObj(i -> new Thread(() -> {
                    latch.countDown();
                    try {
                        var runtimeConfig = new RuntimeConfig();
                        runtimeConfig.setEHBAHandle("HBA-1");
                        latch.await(10, TimeUnit.SECONDS);
                        String bearerToken = bearerTokenService.getBearerToken(runtimeConfig);
                        if (!mockjwt.equals(bearerToken)) hasError.set(true);
                    } catch (Exception e) {
                        e.printStackTrace();
                        hasError.set(true);
                    }
                })).toList();
        for (var t : threads) {
            t.start();
        }
        latch.await(5, TimeUnit.SECONDS);
        for (var t : threads) {
            long millis = Duration.ofSeconds(10).toMillis();
            t.join(millis);
        }
        assertFalse(hasError.get());
    }

    @Test
    @SuppressWarnings("unchecked")
    void testError() {
        Event<Exception> mockEvent = mock(Event.class);
        var bearerTokenService = new BearerTokenService(null, null, null, mockEvent, pool, 4, 5) {
            @Override
            public String requestBearerToken(RuntimeConfig runtimeConfig) {
                throw new RuntimeException("This Test is supposed to throw an exception");
            }
        };

        var runtimeConfig = mock(RuntimeConfig.class);
        runtimeConfig.setEHBAHandle("HBA-1");
        assertThrows(RuntimeException.class, () -> bearerTokenService.getBearerToken(runtimeConfig));
        verifyNoInteractions(mockEvent);

        assertThrows(RuntimeException.class, () -> bearerTokenService.getBearerToken(runtimeConfig, null, "ignore"));
        verify(mockEvent, times(1)).fireAsync(notNull());
    }


    @Test
    void hangingLoginReleasesAllCallersAfterTheTimeout() throws Exception {
        var executor = Executors.newCachedThreadPool();
        var release = new CountDownLatch(1);
        var logins = new AtomicInteger();
        try {
            var bearerTokenService = new BearerTokenService(null, null, null, null, executor, 240, 290, 1, 30) {
                @Override
                public String requestBearerToken(RuntimeConfig runtimeConfig) {
                    logins.incrementAndGet();
                    try {
                        // a VerifyPin that waits for a PIN on the card terminal
                        release.await(60, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    return "too late";
                }
            };
            var runtimeConfig = new RuntimeConfig();
            runtimeConfig.setSMCBHandle("SMC-B-66");

            int parallel = 11;
            var failed = new AtomicInteger();
            var threads = IntStream.range(0, parallel).mapToObj(i -> new Thread(() -> {
                try {
                    bearerTokenService.getBearerToken(runtimeConfig);
                } catch (RuntimeException e) {
                    failed.incrementAndGet();
                }
            })).toList();
            long start = System.nanoTime();
            threads.forEach(Thread::start);
            for (var t : threads) {
                t.join(Duration.ofSeconds(10).toMillis());
            }
            long millis = Duration.ofNanos(System.nanoTime() - start).toMillis();

            assertEquals(parallel, failed.get(), "every caller gets an exception instead of hanging");
            assertTrue(millis < 5000, "callers were blocked for " + millis + " ms");
            assertEquals(1, logins.get(), "all callers share one login");

            // while the failure is fresh nobody is blocked again and no further login is started
            start = System.nanoTime();
            assertThrows(RuntimeException.class, () -> bearerTokenService.getBearerToken(runtimeConfig));
            assertTrue(Duration.ofNanos(System.nanoTime() - start).toMillis() < 500);
            assertEquals(1, logins.get());

            // other configurations are not affected
            var other = new RuntimeConfig();
            other.setSMCBHandle("SMC-B-4");
            bearerTokenService.addBearerToken(other, "token of the pharmacy");
            assertEquals("token of the pharmacy", bearerTokenService.getBearerToken(other));
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void failedLoginIsRetriedAfterTheBackoff() throws Exception {
        var logins = new AtomicInteger();
        var bearerTokenService = new BearerTokenService(null, null, null, null, pool, 240, 290, 5, 1) {
            @Override
            public String requestBearerToken(RuntimeConfig runtimeConfig) {
                if (logins.incrementAndGet() == 1) {
                    throw new RuntimeException("Idp login did not work");
                }
                return "second try";
            }
        };
        var runtimeConfig = new RuntimeConfig();
        runtimeConfig.setSMCBHandle("SMC-B-4");

        RuntimeException first = assertThrows(RuntimeException.class, () -> bearerTokenService.getBearerToken(runtimeConfig));
        assertEquals("Idp login did not work", first.getMessage());
        assertThrows(IllegalStateException.class, () -> bearerTokenService.getBearerToken(runtimeConfig));
        assertEquals(1, logins.get());

        Thread.sleep(1200);
        assertEquals("second try", bearerTokenService.getBearerToken(runtimeConfig));
        assertEquals(2, logins.get());
    }

    @Test
    void testExpiredToken() throws Exception {
        String jwt = createJwt();

        Event<Exception> mockEvent = mock(Event.class);
        var cardCertificateReaderService = mock(CardCertificateReaderService.class);
        var connectorCardsService = mock(ConnectorCardsService.class);
        var idpClient = mock(IdpClient.class);
        IdpTokenResult idpTokenResult = new IdpTokenResult();
        JsonWebToken accessToken = new JsonWebToken(jwt);
        idpTokenResult.setAccessToken(accessToken);
        when(idpClient.login(any(), any())).thenReturn(idpTokenResult);

        var counter = new AtomicInteger();
        var bearerTokenService = new BearerTokenService(idpClient, cardCertificateReaderService, connectorCardsService, mockEvent, pool, 60, 70) {
            @Override
            void evictCacheEntryAt(RuntimeConfig runtimeConfig, ZonedDateTime targetTime) {
                counter.incrementAndGet();
            }
        };
        var runtimeConfig = mock(RuntimeConfig.class);
        runtimeConfig.setEHBAHandle("HBA-1");

        var token = bearerTokenService.requestBearerToken(runtimeConfig);

        assertEquals(jwt, token);
        assertEquals(1, counter.get());
    }

    private static String createJwt() throws Exception {
        var claims = new JwtClaims();
        claims.setIssuer("Issuer");
        claims.setAudience("Audience");
        claims.setExpirationTimeMinutesInTheFuture(1);
        claims.setGeneratedJwtId();
        claims.setIssuedAtToNow();
        claims.setNotBeforeMinutesInThePast(2);
        claims.setSubject("subject");
        claims.setClaim("email", "mail@example.com");
        claims.setStringListClaim("roles", "role-1", "role-2");

        var jws = new JsonWebSignature();
        jws.setPayload(claims.toJson());
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        jws.setKey(new HmacKey(key));
        jws.setAlgorithmHeaderValue(AlgorithmIdentifiers.HMAC_SHA256);
        return jws.getCompactSerialization();
    }
}