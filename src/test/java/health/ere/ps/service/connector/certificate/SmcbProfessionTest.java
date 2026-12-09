package health.ere.ps.service.connector.certificate;

import org.bouncycastle.asn1.ASN1ObjectIdentifier;
import org.bouncycastle.asn1.isismtt.ISISMTTObjectIdentifiers;
import org.bouncycastle.asn1.isismtt.x509.AdmissionSyntax;
import org.bouncycastle.asn1.isismtt.x509.Admissions;
import org.bouncycastle.asn1.isismtt.x509.ProfessionInfo;
import org.bouncycastle.asn1.x500.DirectoryString;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.asn1.DERSequence;
import org.bouncycastle.cert.X509v3CertificateBuilder;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.cert.X509Certificate;
import java.util.Date;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class SmcbProfessionTest {

    public static final String OID_PRAXIS_ARZT = "1.2.276.0.76.4.50";

    /**
     * Self signed certificate with the admission extension of an SMC-B, or without one if professionOid is null.
     */
    public static X509Certificate certificate(String professionOid, String telematikId) throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(256);
        KeyPair keyPair = generator.generateKeyPair();
        X500Name name = new X500Name("CN=Test TEST-ONLY");
        Date now = new Date();
        X509v3CertificateBuilder builder = new JcaX509v3CertificateBuilder(
            name, BigInteger.ONE, new Date(now.getTime() - 60_000), new Date(now.getTime() + 3_600_000), name, keyPair.getPublic()
        );
        if (professionOid != null) {
            ProfessionInfo professionInfo = new ProfessionInfo(
                null,
                new DirectoryString[]{new DirectoryString("Institution")},
                new ASN1ObjectIdentifier[]{new ASN1ObjectIdentifier(professionOid)},
                telematikId,
                null
            );
            Admissions admissions = new Admissions(null, null, new ProfessionInfo[]{professionInfo});
            AdmissionSyntax admissionSyntax = new AdmissionSyntax(null, new DERSequence(admissions));
            builder.addExtension(ISISMTTObjectIdentifiers.id_isismtt_at_admission, false, admissionSyntax);
        }
        return new JcaX509CertificateConverter().getCertificate(
            builder.build(new JcaContentSignerBuilder("SHA256withECDSA").build(keyPair.getPrivate()))
        );
    }

    @Test
    public void pharmacyIsRecognised() throws Exception {
        X509Certificate certificate = certificate(SmcbProfession.OID_OEFFENTLICHE_APOTHEKE, "3-SMC-B-Testkarte-883110000147807");
        assertEquals(Set.of(SmcbProfession.OID_OEFFENTLICHE_APOTHEKE), SmcbProfession.professionOids(certificate));
        assertTrue(SmcbProfession.isPharmacyOrUnknown(certificate));
    }

    @Test
    public void practiceIsNotAPharmacy() throws Exception {
        X509Certificate certificate = certificate(OID_PRAXIS_ARZT, "1-SMC-B-Testkarte-883110000141773");
        assertEquals(Set.of(OID_PRAXIS_ARZT), SmcbProfession.professionOids(certificate));
        assertFalse(SmcbProfession.isPharmacyOrUnknown(certificate));
    }

    @Test
    public void certificateWithoutAdmissionIsKept() throws Exception {
        X509Certificate certificate = certificate(null, null);
        assertTrue(SmcbProfession.professionOids(certificate).isEmpty());
        assertTrue(SmcbProfession.isPharmacyOrUnknown(certificate));
        assertTrue(SmcbProfession.isPharmacyOrUnknown(null));
    }
}
