package health.ere.ps.service.connector.provider;

import de.gematik.ws.conn.authsignatureservice.wsdl.v7.AuthSignatureService;
import de.gematik.ws.conn.authsignatureservice.wsdl.v7.AuthSignatureServicePortType;
import de.gematik.ws.conn.cardservice.wsdl.v8_2.CardService;
import de.gematik.ws.conn.cardservice.wsdl.v8_2.CardServicePortType;
import de.gematik.ws.conn.certificateservice.wsdl.v6.CertificateService;
import de.gematik.ws.conn.certificateservice.wsdl.v6.CertificateServicePortType;
import de.gematik.ws.conn.connectorcontext.v2.ContextType;
import de.gematik.ws.conn.eventservice.wsdl.v7.EventService;
import de.gematik.ws.conn.eventservice.wsdl.v7.EventServicePortType;
import de.gematik.ws.conn.signatureservice.wsdl.v7.SignatureServicePortTypeV740;
import de.gematik.ws.conn.signatureservice.wsdl.v7.SignatureServicePortTypeV755;
import de.gematik.ws.conn.signatureservice.wsdl.v7.SignatureServiceV740;
import de.gematik.ws.conn.signatureservice.wsdl.v7.SignatureServiceV755;
import de.gematik.ws.conn.vsds.kvkservice.v4.KVKService;
import de.gematik.ws.conn.vsds.kvkservice.v4.KVKServicePortType;
import de.gematik.ws.conn.vsds.vsdservice.v5.VSDService;
import de.gematik.ws.conn.vsds.vsdservice.v5.VSDServicePortType;
import de.health.service.config.api.IUserConfigurations;
import de.health.service.config.api.UserRuntimeConfig;
import health.ere.ps.config.interceptor.ProvidedConfig;
import health.ere.ps.service.common.security.SecretsManagerService;
import health.ere.ps.service.connector.endpoint.EndpointDiscoveryService;
import health.ere.ps.service.connector.endpoint.SSLUtilities;
import jakarta.inject.Inject;
import jakarta.xml.ws.BindingProvider;

import javax.net.ssl.SSLContext;
import java.net.URL;
import java.util.logging.Level;
import java.util.logging.Logger;

public abstract class AbstractConnectorServicesProvider {

    private final static Logger log = Logger.getLogger(AbstractConnectorServicesProvider.class.getName());

    @Inject
    EndpointDiscoveryService endpointDiscoveryService;
    @Inject
    SecretsManagerService secretsManagerService;

    private VSDServicePortType vSDServicePortType;
    private KVKServicePortType kvkServicePortType;
    private CardServicePortType cardServicePortType;
    private CertificateServicePortType certificateService;
    private EventServicePortType eventServicePortType;
    private AuthSignatureServicePortType authSignatureServicePortType;
    private SignatureServicePortTypeV740 signatureServicePortType;
    private SignatureServicePortTypeV755 signatureServicePortTypeV755;
    private ContextType contextType;

    public void initializeServices() {
        initializeServices(false);
    }

    public void initializeServices(boolean throwEndpointException) {
        if (endpointDiscoveryService != null) {
            try {
                endpointDiscoveryService.obtainConfiguration(throwEndpointException);
                initializeVSDServicePortType();
                initializeKVKServicePortType();
                initializeCardServicePortType();
                initializeCertificateService();
                initializeEventServicePortType();
                initializeAuthSignatureServicePortType();
                initializeSignatureServicePortType();
                initializeSignatureServicePortTypeV755();
            } catch (Exception e) {
                vSDServicePortType = null;
                kvkServicePortType = null;
                cardServicePortType = null;
                certificateService = null;
                eventServicePortType = null;
                authSignatureServicePortType = null;
                signatureServicePortType = null;
                signatureServicePortTypeV755 = null;
                if (throwEndpointException) {
                    throw new RuntimeException(e);
                } else {
                    log.log(Level.SEVERE, "Could not obtainConfiguration", e);
                }
            }
            initializeContextType();
        } else {
            log.warning("endpointDiscoveryService is null");
        }
    }

    private void initializeVSDServicePortType() {
        URL resource = getClass().getResource("/vsds/VSDService.wsdl");
        VSDServicePortType vsdService = new VSDService(resource).getVSDServicePort();

        BindingProvider bp = (BindingProvider) vsdService;
        if (endpointDiscoveryService.getVSDServiceEndpointAddress() != null) {
            bp.getRequestContext().put(BindingProvider.ENDPOINT_ADDRESS_PROPERTY,
                endpointDiscoveryService.getVSDServiceEndpointAddress());
        } else {
            log.warning("VSDServiceEndpointAddress is null");
        }
        configureBindingProvider(bp);

        vSDServicePortType = vsdService;
    }

    private void initializeKVKServicePortType() {
        URL resource = getClass().getResource("/vsds/KvkService.wsdl");
        KVKServicePortType kvkService = new KVKService(resource).getKVKServicePort();

        BindingProvider bp = (BindingProvider) kvkService;
        // the KVKService is served by the same endpoint as the VSDService
        if (endpointDiscoveryService.getVSDServiceEndpointAddress() != null) {
            bp.getRequestContext().put(BindingProvider.ENDPOINT_ADDRESS_PROPERTY,
                endpointDiscoveryService.getVSDServiceEndpointAddress());
        } else {
            log.warning("KVKServiceEndpointAddress is null");
        }
        configureBindingProvider(bp);

        kvkServicePortType = kvkService;
    }

    private void initializeCardServicePortType() {
        URL resource = getClass().getResource("/conn/CardService_v8_2_1.wsdl");
        CardServicePortType cardService = new CardService(resource).getCardServicePort();

        BindingProvider bp = (BindingProvider) cardService;
        if (endpointDiscoveryService.getCardServiceEndpointAddress() != null) {
            bp.getRequestContext().put(
                BindingProvider.ENDPOINT_ADDRESS_PROPERTY,
                endpointDiscoveryService.getCardServiceEndpointAddress()
            );
        } else {
            log.warning("CardServiceEndpointAddress is null");
        }
        configureBindingProvider(bp);

        cardServicePortType = cardService;
    }

    private void initializeCertificateService() {
        URL resource = getClass().getResource("/CertificateService_v6_0_1.wsdl");
        CertificateServicePortType service = new CertificateService(resource).getCertificateServicePort();

        BindingProvider bp = (BindingProvider) service;
        if (endpointDiscoveryService.getCertificateServiceEndpointAddress() != null) {
            bp.getRequestContext().put(
                BindingProvider.ENDPOINT_ADDRESS_PROPERTY,
                endpointDiscoveryService.getCertificateServiceEndpointAddress()
            );
        } else {
            log.warning("CertificateServiceEndpointAddress is null");
        }
        configureBindingProvider(bp);

        this.certificateService = service;
    }

    private void initializeEventServicePortType() {
        URL resource = getClass().getResource("/EventService.wsdl");
        EventServicePortType service = new EventService(resource).getEventServicePort();

        BindingProvider bp = (BindingProvider) service;
        if (endpointDiscoveryService.getEventServiceEndpointAddress() != null) {
            bp.getRequestContext().put(
                BindingProvider.ENDPOINT_ADDRESS_PROPERTY,
                endpointDiscoveryService.getEventServiceEndpointAddress()
            );
        } else {
            log.warning("EventServiceEndpointAddress is null");
        }
        configureBindingProvider(bp);

        eventServicePortType = service;
    }

    private void initializeAuthSignatureServicePortType() {
        URL resource = getClass().getResource("/AuthSignatureService_v7_4_1.wsdl");
        AuthSignatureServicePortType service = new AuthSignatureService(resource).getAuthSignatureServicePort();
        BindingProvider bp = (BindingProvider) service;
        if (endpointDiscoveryService.getAuthSignatureServiceEndpointAddress() != null) {
            bp.getRequestContext().put(
                BindingProvider.ENDPOINT_ADDRESS_PROPERTY,
                endpointDiscoveryService.getAuthSignatureServiceEndpointAddress()
            );
        } else {
            log.warning("AuthSignatureServiceEndpointAddress is null");
        }
        configureBindingProvider(bp);

        authSignatureServicePortType = service;
    }

    private void initializeSignatureServicePortType() {
        URL resource = getClass().getResource("/SignatureService.wsdl");
        SignatureServicePortTypeV740 service = new SignatureServiceV740(resource).getSignatureServicePortV740();

        BindingProvider bp = (BindingProvider) service;
        if (endpointDiscoveryService.getSignatureServiceEndpointAddress() != null) {
            bp.getRequestContext().put(
                BindingProvider.ENDPOINT_ADDRESS_PROPERTY,
                endpointDiscoveryService.getSignatureServiceEndpointAddress()
            );
        } else {
            log.warning("SignatureServiceEndpointAddress is null");
        }
        configureBindingProvider(bp);

        signatureServicePortType = service;
    }

    private void initializeSignatureServicePortTypeV755() {
        URL resource = getClass().getResource("/SignatureService_V7_5_5.wsdl");
        SignatureServicePortTypeV755 service = new SignatureServiceV755(resource).getSignatureServicePortTypeV755();

        BindingProvider bp = (BindingProvider) service;
        if (endpointDiscoveryService.getSignatureServiceEndpointAddress() != null) {
            bp.getRequestContext().put(
                BindingProvider.ENDPOINT_ADDRESS_PROPERTY,
                endpointDiscoveryService.getSignatureServiceEndpointAddress()
            );
        } else {
            log.warning("SignatureServiceEndpointAddress for V755 is null");
        }
        configureBindingProvider(bp);

        signatureServicePortTypeV755 = service;
    }

    private void initializeContextType() {
        ContextType contextType = new ContextType();
        contextType.setMandantId(getUserConfig().getMandantId());
        contextType.setClientSystemId(getUserConfig().getClientSystemId());
        contextType.setWorkplaceId(getUserConfig().getWorkplaceId());
        contextType.setUserId(getUserConfig().getUserId());

        this.contextType = contextType;
    }

    private void configureBindingProvider(BindingProvider bindingProvider) {
        SSLContext sslContext = secretsManagerService.getSslContext();
        if (sslContext != null) {
            bindingProvider.getRequestContext().put(
                "com.sun.xml.ws.transport.https.client.SSLSocketFactory",
                sslContext.getSocketFactory()
            );
        }
        bindingProvider.getRequestContext().put(
            "com.sun.xml.ws.transport.https.client.hostname.verifier",
            new SSLUtilities.FakeHostnameVerifier()
        );

        IUserConfigurations userConfigurations = getUserConfig().getUserConfigurations();
        String basicAuthUsername = userConfigurations.getBasicAuthUsername();
        String basicAuthPassword = userConfigurations.getBasicAuthPassword();

        // TODO userConfigurations.getKonnektorAuth() == BASIC
        if (basicAuthUsername != null && !basicAuthUsername.isEmpty()) {
            bindingProvider.getRequestContext().put(BindingProvider.USERNAME_PROPERTY, basicAuthUsername);
            bindingProvider.getRequestContext().put(BindingProvider.PASSWORD_PROPERTY, basicAuthPassword);
        }
    }

    @ProvidedConfig
    public CardServicePortType getCardServicePortType() {
        return cardServicePortType;
    }

    @ProvidedConfig
    public CertificateServicePortType getCertificateService() {
        return certificateService;
    }

    @ProvidedConfig
    public EventServicePortType getEventServicePortType() {
        return eventServicePortType;
    }

    @ProvidedConfig
    public AuthSignatureServicePortType getAuthSignatureServicePortType() {
        return authSignatureServicePortType;
    }

    @ProvidedConfig
    public SignatureServicePortTypeV740 getSignatureServicePortType() {
        return signatureServicePortType;
    }

    @ProvidedConfig
    public SignatureServicePortTypeV755 getSignatureServicePortTypeV755() {
        return signatureServicePortTypeV755;
    }

    @ProvidedConfig
    public VSDServicePortType getVSDServicePortType() {
        return vSDServicePortType;
    }

    @ProvidedConfig
    public KVKServicePortType getKVKServicePortType() {
        return kvkServicePortType;
    }

    @ProvidedConfig
    public ContextType getContextType() {
        return contextType;
    }

    public abstract UserRuntimeConfig getUserConfig();
}
