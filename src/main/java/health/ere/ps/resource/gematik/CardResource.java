package health.ere.ps.resource.gematik;

import static health.ere.ps.resource.gematik.Extractors.extractRuntimeConfigFromHeaders;

import de.gematik.ws.conn.cardservice.wsdl.v8_2.FaultMessage;
import health.ere.ps.config.RuntimeConfig;
import health.ere.ps.config.UserConfig;
import health.ere.ps.model.gematik.ChangePinResponse;
import health.ere.ps.model.gematik.GetPinStatusResponse;
import health.ere.ps.model.gematik.UnblockPinResponse;
import health.ere.ps.model.gematik.VerifyPinResponse;
import health.ere.ps.service.connector.cards.ConnectorCardsService;
import jakarta.inject.Inject;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Context;

@Path("/card")
public class CardResource {

    @Inject
    ConnectorCardsService connectorCardsService;

    @Inject
    UserConfig userConfig;
    @Inject
    health.ere.ps.service.connector.certificate.CardCertificateReaderService cardCertificateReaderService;

    @Context
    HttpServletRequest httpServletRequest;

    @POST
    @Path("/change-pin")
    public ChangePinResponse changePin(ChangePinParameter parameterObject) throws FaultMessage {
        RuntimeConfig runtimeConfig = extractRuntimeConfigFromHeaders(httpServletRequest, userConfig);
        return connectorCardsService.changePin(parameterObject.cardHandle, parameterObject.pinType, runtimeConfig);
    }

    @POST
    @Path("/verify-pin")
    public VerifyPinResponse verifyPin(String cardHandle) throws FaultMessage {
        RuntimeConfig runtimeConfig = extractRuntimeConfigFromHeaders(httpServletRequest, userConfig);
        return connectorCardsService.verifyPin(cardHandle, runtimeConfig);
    }

    @POST
    @Path("/unblock-pin")
    public UnblockPinResponse unblockPin(String cardHandle, String pinType, Boolean setNewPin) throws FaultMessage {
        RuntimeConfig runtimeConfig = extractRuntimeConfigFromHeaders(httpServletRequest, userConfig);
        return connectorCardsService.unblockPin(cardHandle, pinType, setNewPin, runtimeConfig);
    }

    @GET
    @Path("/pin-status")
    public GetPinStatusResponse getPinStatus(
        @QueryParam("cardHandle") String cardHandle,
        @QueryParam("pinType") String pinType
    ) throws FaultMessage {
        RuntimeConfig runtimeConfig = extractRuntimeConfigFromHeaders(httpServletRequest, userConfig);
        return connectorCardsService.getPinStatus(cardHandle, pinType, runtimeConfig);
    }

    /**
     * Diagnostics: reads the ECC and the RSA AUT certificate of a card and lets the connector verify both.
     */
    @GET
    @Path("/aut-certificates")
    @jakarta.ws.rs.Produces("text/plain")
    public String autCertificates(@QueryParam("cardHandle") String cardHandle) {
        RuntimeConfig runtimeConfig = extractRuntimeConfigFromHeaders(httpServletRequest, userConfig);
        StringBuilder result = new StringBuilder();
        for (de.gematik.ws.conn.certificateservice.v6.CryptType crypt : de.gematik.ws.conn.certificateservice.v6.CryptType.values()) {
            result.append(crypt).append(": ");
            try {
                byte[] der = cardCertificateReaderService.doReadCardCertificate(cardHandle, runtimeConfig, crypt)
                    .getX509DataInfoList().getX509DataInfo().get(0).getX509Data().getX509Certificate();
                java.security.cert.X509Certificate certificate = health.ere.ps.service.idp.crypto.CryptoLoader.getCertificateFromAsn1DERCertBytes(der);
                result.append(String.format("algorithm=%s, serial=%s, issuer=%s, valid %s - %s, connector check: %s",
                    certificate.getPublicKey().getAlgorithm(), certificate.getSerialNumber().toString(16),
                    certificate.getIssuerX500Principal(), certificate.getNotBefore(), certificate.getNotAfter(),
                    cardCertificateReaderService.verifyCertificate(certificate, runtimeConfig)));
            } catch (Exception e) {
                result.append("could not read certificate: ").append(e).append(e.getCause() != null ? " / " + e.getCause() : "");
            }
            result.append("\n");
        }
        return result.toString();
    }
}
