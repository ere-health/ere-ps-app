package health.ere.ps.service.cetp;

import de.health.service.cetp.config.KonnektorConfig;
import de.health.service.cetp.domain.eventservice.card.Card;
import de.health.service.cetp.konnektorconfig.KonnektorsConfigs;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.net.URI;
import java.util.List;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class RegisterSMCBJobTest {

    private RegisterSMCBJob getRegisterSMCBJob() throws Exception {
        RegisterSMCBJob registerSMCBJob = new RegisterSMCBJob();
        assertEquals(0, registerSMCBJob.cardlinkWebsocketClients.size());
        registerSMCBJob.konnektorClient = mock(KonnektorClient.class);
        registerSMCBJob.konnektorsConfigs = mock(KonnektorsConfigs.class);
        when(registerSMCBJob.konnektorClient.getCards(any(), any())).thenReturn(List.of(new Card()));
        when(registerSMCBJob.konnektorClient.isInitialized(any())).thenReturn(true);
        KonnektorConfig konnektorConfig = new KonnektorConfig(
            new File("."),
            8585,
            new URI("wss://cardlink.service-health.de:8444/websocket/80276883662000004801-20220128"),
            new de.health.service.cetp.konnektorconfig.UserConfigurations(new Properties())
        );

        when(registerSMCBJob.konnektorsConfigs.getConfigs()).thenReturn(List.of(konnektorConfig));
        return registerSMCBJob;
    }

    @Test
    public void testRegisterSmcbMaintenance() throws Exception {
        RegisterSMCBJob registerSMCBJob = getRegisterSMCBJob();
        registerSMCBJob.initWSClients();
        assertEquals(1, registerSMCBJob.cardlinkWebsocketClients.size());
        registerSMCBJob.registerSmcbMaintenance();
    }

    @Test
    public void practiceSmcbGetsNoWebsocket() throws Exception {
        RegisterSMCBJob registerSMCBJob = getRegisterSMCBJob();
        Card pharmacy = mock(Card.class);
        when(pharmacy.getCardHandle()).thenReturn("SMC-B-4");
        Card practice = mock(Card.class);
        when(practice.getCardHandle()).thenReturn("SMC-B-66");
        Card unreadable = mock(Card.class);
        when(unreadable.getCardHandle()).thenReturn("SMC-B-99");
        when(registerSMCBJob.konnektorClient.getCards(any(), any())).thenReturn(List.of(pharmacy, practice, unreadable));

        registerSMCBJob.cardCertificateReaderService = mock(health.ere.ps.service.connector.certificate.CardCertificateReaderService.class);
        when(registerSMCBJob.cardCertificateReaderService.retrieveSmcbCardCertificate(org.mockito.ArgumentMatchers.eq("SMC-B-4"), any()))
            .thenReturn(health.ere.ps.service.connector.certificate.SmcbProfessionTest.certificate(
                health.ere.ps.service.connector.certificate.SmcbProfession.OID_OEFFENTLICHE_APOTHEKE, "3-SMC-B-Testkarte-883110000147807"));
        when(registerSMCBJob.cardCertificateReaderService.retrieveSmcbCardCertificate(org.mockito.ArgumentMatchers.eq("SMC-B-66"), any()))
            .thenReturn(health.ere.ps.service.connector.certificate.SmcbProfessionTest.certificate(
                health.ere.ps.service.connector.certificate.SmcbProfessionTest.OID_PRAXIS_ARZT, "1-SMC-B-Testkarte-883110000141773"));
        when(registerSMCBJob.cardCertificateReaderService.retrieveSmcbCardCertificate(org.mockito.ArgumentMatchers.eq("SMC-B-99"), any()))
            .thenThrow(new health.ere.ps.exception.connector.ConnectorCardCertificateReadException("not readable"));

        registerSMCBJob.initWSClients();

        // the pharmacy and the card whose certificate cannot be read are kept, the practice is skipped
        assertEquals(2, registerSMCBJob.cardlinkWebsocketClients.size());
    }
}