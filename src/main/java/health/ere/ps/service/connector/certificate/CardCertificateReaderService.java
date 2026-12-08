package health.ere.ps.service.connector.certificate;

import java.math.BigInteger;
import java.security.cert.X509Certificate;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

import de.gematik.ws.conn.cardservice.v821.VerifyPin;
import de.gematik.ws.conn.cardservice.wsdl.v8_2.CardServicePortType;
import de.gematik.ws.conn.cardservicecommon.v2.PinResponseType;
import de.gematik.ws.conn.certificateservice.wsdl.v6.CertificateServicePortType;
import de.gematik.ws.conn.connectorcontext.v2.ContextType;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.ArrayUtils;

import de.gematik.ws.conn.cardservicecommon.v2.PinResultEnum;
import de.gematik.ws.conn.certificateservice.v6.CryptType;
import de.gematik.ws.conn.certificateservice.v6.ReadCardCertificate;
import de.gematik.ws.conn.certificateservice.v6.ReadCardCertificateResponse;
import de.gematik.ws.conn.certificateservice.wsdl.v6.FaultMessage;
import de.gematik.ws.conn.certificateservicecommon.v2.CertRefEnum;
import de.gematik.ws.conn.certificateservicecommon.v2.X509DataInfoListType;
import de.gematik.ws.conn.connectorcommon.v5.Status;
import health.ere.ps.config.RuntimeConfig;
import health.ere.ps.exception.connector.ConnectorCardCertificateReadException;
import health.ere.ps.service.connector.provider.MultiConnectorServicesProvider;
import health.ere.ps.service.idp.crypto.CryptoLoader;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.xml.ws.Holder;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.ArrayUtils;

import java.math.BigInteger;
import java.security.cert.X509Certificate;
import java.util.List;
import java.util.logging.Logger;

@ApplicationScoped
public class CardCertificateReaderService {

    private static final Logger log = Logger.getLogger(CardCertificateReaderService.class.getName());
    private static final String STATUS_OK = "OK";
  
    @Inject
    MultiConnectorServicesProvider connectorServicesProvider;

    public X509Certificate retrieveSmcbCardCertificate(String cardHandle)
        throws ConnectorCardCertificateReadException {
        return retrieveSmcbCardCertificate(cardHandle, null);
    }

    /**
     * Reads the AUT certificate of a card managed in the connector.
     *
     * @param cardHandle The handle of the card.
     * @return The card's AUT certificate.
     */
    public X509Certificate retrieveSmcbCardCertificate(String cardHandle, RuntimeConfig runtimeConfig)
            throws ConnectorCardCertificateReadException {

        byte[] connector_cert_auth = new byte[0];

        ReadCardCertificateResponse readCardCertificateResponse = doReadCardCertificate(cardHandle, runtimeConfig);

        Status status = readCardCertificateResponse.getStatus();
        if (status != null && status.getResult().equals(STATUS_OK)) {
            X509DataInfoListType x509DataInfoList = readCardCertificateResponse.getX509DataInfoList();
            List<X509DataInfoListType.X509DataInfo> x509DataInfos = x509DataInfoList.getX509DataInfo();
            if (CollectionUtils.isNotEmpty(x509DataInfos)) {
                log.fine("Certificate list size = " + x509DataInfos.size());

                connector_cert_auth = x509DataInfos.get(0).getX509Data().getX509Certificate();
            }
        }

        if (ArrayUtils.isEmpty(connector_cert_auth)) {
            throw new ConnectorCardCertificateReadException("Could not retrieve connector smart " +
                    "card certificate from the connector.");
        }
        X509Certificate x509Certificate;

        try {
            x509Certificate = CryptoLoader.getCertificateFromAsn1DERCertBytes(connector_cert_auth);
        } catch (Throwable e) {
            throw new ConnectorCardCertificateReadException("Error getting X509Certificate", e);
        }

        return x509Certificate;
    }

    public ReadCardCertificateResponse doReadCardCertificate(String cardHandle, RuntimeConfig runtimeConfig)
            throws ConnectorCardCertificateReadException {
        CryptType crypt = CryptType.ECC;
        return doReadCardCertificate(cardHandle, runtimeConfig, crypt);
    }

    /**
     * Reads the AUT certificate of a card.
     *
     * @param cardHandle The handle of the card whose AUT certificate is to be read.
     * @return The read AUT certificate.
     */
    public ReadCardCertificateResponse doReadCardCertificate(
        String cardHandle,
        RuntimeConfig runtimeConfig,
        CryptType crypt
    ) throws ConnectorCardCertificateReadException {

        ReadCardCertificate.CertRefList certRefList = new ReadCardCertificate.CertRefList();
        certRefList.getCertRef().add(CertRefEnum.C_AUT);

        Holder<Status> statusHolder = new Holder<>();
        Holder<X509DataInfoListType> certHolder = new Holder<>();

        ContextType contextType = connectorServicesProvider.getContextType(runtimeConfig);
        try {
            CertificateServicePortType certificateService = connectorServicesProvider.getCertificateServicePortType(runtimeConfig);
            certificateService.readCardCertificate(cardHandle, contextType, certRefList, crypt, statusHolder, certHolder);
        } catch (FaultMessage faultMessage) {

            // Datei nicht vorhanden (Secunet)
            boolean code4087 = faultMessage.getFaultInfo().getTrace().stream()
                    .anyMatch(t -> t.getCode().equals(BigInteger.valueOf(4087L)));

            // ECC-Zertifikate nicht vorhanden auf Karte: (KocoBox)
            boolean code4258 = faultMessage
                .getFaultInfo()
                .getTrace()
                .stream()
                .anyMatch(t -> t.getCode().equals(BigInteger.valueOf(4258L)));
            if((code4087 || code4258)  && crypt.equals(CryptType.ECC)) {
                return doReadCardCertificate(cardHandle, runtimeConfig, CryptType.RSA);
            }

            // Zugriffsbedingungen nicht erfüllt
            boolean code4085 = faultMessage.getFaultInfo().getTrace().stream()
                    .anyMatch(t -> t.getCode().equals(BigInteger.valueOf(4085L)));

            if (code4085) {
                PinResponseType pinResponse;
                try {
                    CardServicePortType cardService = connectorServicesProvider.getCardServicePortType(runtimeConfig);
                    VerifyPin verifyPin = new VerifyPin();
                    verifyPin.setCardHandle(cardHandle);
                    verifyPin.setContext(contextType);
                    verifyPin.setPinTyp("PIN.SMC");

                    pinResponse = cardService.verifyPin(verifyPin);
                    doReadCardCertificate(cardHandle, runtimeConfig);
                } catch (de.gematik.ws.conn.cardservice.wsdl.v8_2.FaultMessage e) {
                    throw new ConnectorCardCertificateReadException("Could not get certificate", faultMessage);
                }
            } else {
                throw new ConnectorCardCertificateReadException("Could not get certificate", faultMessage);
            }
        }

        ReadCardCertificateResponse readCardCertificateResponse = new ReadCardCertificateResponse();

        readCardCertificateResponse.setStatus(statusHolder.value);
        readCardCertificateResponse.setX509DataInfoList(certHolder.value);

        return readCardCertificateResponse;
    }

    /**
     * Lets the connector verify a certificate (TUC_KON_037, incl. the OCSP check inside the TI).
     * Used for diagnostics, e.g. when the IDP rejects the AUT certificate.
     *
     * @return human readable verification result, never throws
     */
    public String verifyCertificate(X509Certificate certificate, RuntimeConfig runtimeConfig) {
        try {
            Holder<Status> statusHolder = new Holder<>();
            Holder<de.gematik.ws.conn.certificateservice.v6.VerifyCertificateResponse.VerificationStatus> verificationHolder = new Holder<>();
            Holder<de.gematik.ws.conn.certificateservice.v6.VerifyCertificateResponse.RoleList> roleHolder = new Holder<>();
            connectorServicesProvider.getCertificateServicePortType(runtimeConfig).verifyCertificate(
                connectorServicesProvider.getContextType(runtimeConfig), certificate.getEncoded(),
                javax.xml.datatype.DatatypeFactory.newInstance().newXMLGregorianCalendar(new java.util.GregorianCalendar()),
                statusHolder, verificationHolder, roleHolder);
            String result = "verificationResult=" + verificationHolder.value.getVerificationResult();
            if (verificationHolder.value.getError() != null) {
                result += ", errors=" + verificationHolder.value.getError().getTrace().stream()
                    .map(t -> t.getCode() + " " + t.getErrorText()).collect(java.util.stream.Collectors.joining("; "));
            }
            if (roleHolder.value != null) {
                result += ", roles=" + roleHolder.value.getRole();
            }
            return result;
        } catch (Exception e) {
            return "connector could not verify the certificate: " + e;
        }
    }
}
