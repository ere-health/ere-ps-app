package health.ere.ps.service.connector.certificate;

import org.bouncycastle.asn1.ASN1InputStream;
import org.bouncycastle.asn1.ASN1ObjectIdentifier;
import org.bouncycastle.asn1.ASN1OctetString;
import org.bouncycastle.asn1.isismtt.ISISMTTObjectIdentifiers;
import org.bouncycastle.asn1.isismtt.x509.AdmissionSyntax;
import org.bouncycastle.asn1.isismtt.x509.Admissions;
import org.bouncycastle.asn1.isismtt.x509.ProfessionInfo;

import java.security.cert.X509Certificate;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Reads the institution type (professionOID, gemSpec_OID) from the admission extension of an SMC-B certificate.
 */
public final class SmcbProfession {

    private static final Logger log = Logger.getLogger(SmcbProfession.class.getName());

    public static final String OID_OEFFENTLICHE_APOTHEKE = "1.2.276.0.76.4.54";
    public static final String OID_KRANKENHAUSAPOTHEKE = "1.2.276.0.76.4.55";
    public static final String OID_BUNDESWEHRAPOTHEKE = "1.2.276.0.76.4.56";

    public static final Set<String> PHARMACY_OIDS = Set.of(
        OID_OEFFENTLICHE_APOTHEKE, OID_KRANKENHAUSAPOTHEKE, OID_BUNDESWEHRAPOTHEKE
    );

    private SmcbProfession() {
    }

    /**
     * @return the professionOIDs of the certificate, empty if it has no readable admission extension
     */
    public static Set<String> professionOids(X509Certificate certificate) {
        Set<String> oids = new LinkedHashSet<>();
        if (certificate == null) {
            return oids;
        }
        // https://oidref.com/1.3.36.8.3.3
        byte[] admission = certificate.getExtensionValue(ISISMTTObjectIdentifiers.id_isismtt_at_admission.getId());
        if (admission == null) {
            return oids;
        }
        try (ASN1InputStream outer = new ASN1InputStream(admission)) {
            byte[] octets = ASN1OctetString.getInstance(outer.readObject()).getOctets();
            try (ASN1InputStream inner = new ASN1InputStream(octets)) {
                AdmissionSyntax admissionSyntax = AdmissionSyntax.getInstance(inner.readObject());
                for (Admissions admissions : admissionSyntax.getContentsOfAdmissions()) {
                    for (ProfessionInfo professionInfo : admissions.getProfessionInfos()) {
                        ASN1ObjectIdentifier[] professionOids = professionInfo.getProfessionOIDs();
                        if (professionOids != null) {
                            for (ASN1ObjectIdentifier professionOid : professionOids) {
                                oids.add(professionOid.getId());
                            }
                        }
                    }
                }
            }
        } catch (Exception e) {
            log.log(Level.WARNING, "Could not read the professionOIDs of " + certificate.getSubjectX500Principal(), e);
        }
        return oids;
    }

    /**
     * @return false only if the certificate names its institution types and none of them is a pharmacy
     */
    public static boolean isPharmacyOrUnknown(X509Certificate certificate) {
        Set<String> oids = professionOids(certificate);
        return oids.isEmpty() || oids.stream().anyMatch(PHARMACY_OIDS::contains);
    }
}
