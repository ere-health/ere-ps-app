package health.ere.ps.service.connector.provider;

import de.gematik.ws.conn.authsignatureservice.wsdl.v7.AuthSignatureServicePortType;
import de.gematik.ws.conn.cardservice.wsdl.v8_2.CardServicePortType;
import de.gematik.ws.conn.certificateservice.wsdl.v6.CertificateServicePortType;
import de.gematik.ws.conn.connectorcontext.v2.ContextType;
import de.gematik.ws.conn.eventservice.wsdl.v7.EventServicePortType;
import de.gematik.ws.conn.signatureservice.wsdl.v7.SignatureServicePortTypeV740;
import de.gematik.ws.conn.signatureservice.wsdl.v7.SignatureServicePortTypeV755;
import de.gematik.ws.conn.vsds.kvkservice.v4.KVKServicePortType;
import de.gematik.ws.conn.vsds.vsdservice.v5.VSDServicePortType;
import de.health.service.config.api.UserRuntimeConfig;
import health.ere.ps.config.UserConfig;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;

import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

@ApplicationScoped
public class MultiConnectorServicesProvider {

    private static final Logger log = Logger.getLogger(MultiConnectorServicesProvider.class.getName());

    @Inject
    DefaultConnectorServicesProvider defaultConnectorServicesProvider;

    @Inject
    Event<Exception> eventException;

    ConcurrentHashMap<KonnektorKey, SingleConnectorServicesProvider> portMap = new ConcurrentHashMap<>();

    public AbstractConnectorServicesProvider getSingleConnectorServicesProvider(UserRuntimeConfig userConfig) {
        if (userConfig == null) {
            return defaultConnectorServicesProvider;
        } else {
            return portMap.computeIfAbsent(new KonnektorKey(userConfig), kk ->
                new SingleConnectorServicesProvider(userConfig, eventException)
            );
        }
    }

    public boolean isInitialized(Set<KonnektorKey> keys) {
        Collection<SingleConnectorServicesProvider> providers = portMap.entrySet().stream()
            .filter(e -> keys.isEmpty() || keys.contains(e.getKey()))
            .map(Map.Entry::getValue)
            .toList();
        return providers.stream().allMatch(SingleConnectorServicesProvider::isInitialized);
    }

    public CardServicePortType getCardServicePortType(UserRuntimeConfig userConfig) {
        return getSingleConnectorServicesProvider(userConfig).getCardServicePortType();
    }

    public CertificateServicePortType getCertificateServicePortType(UserRuntimeConfig userConfig) {
        return checkNull("certificateService", getSingleConnectorServicesProvider(userConfig).getCertificateService());
    }

    public EventServicePortType getEventServicePortType(UserRuntimeConfig userConfig) {
        return checkNull("eventServicePortType", getSingleConnectorServicesProvider(userConfig).getEventServicePortType());
    }

    public AuthSignatureServicePortType getAuthSignatureServicePortType(UserRuntimeConfig userConfig) {
        return checkNull("authSignatureServicePortType", getSingleConnectorServicesProvider(userConfig).getAuthSignatureServicePortType());
    }

    public SignatureServicePortTypeV740 getSignatureServicePortType(UserRuntimeConfig userConfig) {
        return checkNull("signatureServicePortType", getSingleConnectorServicesProvider(userConfig).getSignatureServicePortType());
    }

    public SignatureServicePortTypeV755 getSignatureServicePortTypeV755(UserRuntimeConfig userConfig) {
        return checkNull("signatureServicePortTypeV755", getSingleConnectorServicesProvider(userConfig).getSignatureServicePortTypeV755());
    }

    public VSDServicePortType getVSDServicePortType(UserRuntimeConfig userConfig) {
        return checkNull("vsdServicePortType", getSingleConnectorServicesProvider(userConfig).getVSDServicePortType());
    }

    public KVKServicePortType getKVKServicePortType(UserRuntimeConfig userConfig) {
        return checkNull("kvkServicePortType", getSingleConnectorServicesProvider(userConfig).getKVKServicePortType());
    }

    // ERE-738 enhanced logging for null pointer exceptions
    private <T> T checkNull(String serviceName, T service) {
        if (service == null) {
            log.warning(serviceName + " is null. This means it was not properly initialized when communicating with the connector. Please check the log for more information.");
        }
        return service;
    }

    public ContextType getContextType(UserRuntimeConfig userConfig) {
        if (userConfig == null) {
            return defaultConnectorServicesProvider.getContextType();
        }
        ContextType contextType = new ContextType();
        // Use deprecated until default Konnektor config is still used
        contextType.setMandantId(userConfig.getMandantId());
        contextType.setClientSystemId(userConfig.getClientSystemId());
        contextType.setWorkplaceId(userConfig.getWorkplaceId());
        contextType.setUserId(userConfig.getUserId());
        return contextType;
    }

    public void clearAll() {
        portMap.clear();
    }
}
