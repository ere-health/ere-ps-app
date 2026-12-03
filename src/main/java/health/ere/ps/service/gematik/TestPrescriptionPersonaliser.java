package health.ere.ps.service.gematik;

import org.hl7.fhir.r4.model.Bundle;
import org.hl7.fhir.r4.model.Coverage;
import org.hl7.fhir.r4.model.Extension;
import org.hl7.fhir.r4.model.HumanName;
import org.hl7.fhir.r4.model.Identifier;
import org.hl7.fhir.r4.model.Medication;
import org.hl7.fhir.r4.model.MedicationRequest;
import org.hl7.fhir.r4.model.Patient;
import org.hl7.fhir.r4.model.Resource;
import org.hl7.fhir.r4.model.StringType;

/**
 * Puts a given patient, insurer and medicine into a test prescription, so that test prescriptions
 * can be created for a specific test eGK. Arguments that are null leave the prescription as it is.
 */
public final class TestPrescriptionPersonaliser {

    private static final String OWN_NAME = "http://hl7.org/fhir/StructureDefinition/humanname-own-name";
    private static final String EMP_IDENTIFIER = "https://gematik.de/fhir/sid/emp-identifier";

    private TestPrescriptionPersonaliser() {
    }

    public static void personalise(
        final Bundle prescription,
        final String kvnr,
        final String given,
        final String family,
        final String iknr,
        final String medication
    ) {
        for (final Bundle.BundleEntryComponent entry : prescription.getEntry()) {
            final Resource resource = entry.getResource();
            if (resource instanceof Patient patient) {
                if (kvnr != null) {
                    patient.getIdentifierFirstRep().setValue(kvnr);
                }
                final HumanName name = patient.getNameFirstRep();
                if (given != null) {
                    name.getGiven().clear();
                    name.addGiven(given);
                }
                if (family != null) {
                    name.setFamily(family);
                    final Extension ownName = name.getFamilyElement().getExtensionByUrl(OWN_NAME);
                    if (ownName != null) {
                        ownName.setValue(new StringType(family));
                    }
                }
            } else if (resource instanceof Coverage coverage && iknr != null) {
                coverage.getPayorFirstRep().getIdentifier().setValue(iknr);
            } else if (resource instanceof Medication medicine && medication != null) {
                medicine.getCode().setText(medication);
            }
        }
    }

    /**
     * Names the entry of the electronic medication plan (eMP) the prescription belongs to, so that
     * the ePA links the prescription to that entry. A null identifier leaves the prescription as it is.
     */
    public static void linkToMedicationPlan(final Bundle prescription, final String empIdentifier) {
        if (empIdentifier == null) {
            return;
        }
        for (final Bundle.BundleEntryComponent entry : prescription.getEntry()) {
            if (entry.getResource() instanceof MedicationRequest medicationRequest) {
                medicationRequest.addBasedOn().setIdentifier(
                    new Identifier().setSystem(EMP_IDENTIFIER).setValue(empIdentifier));
            }
        }
    }
}
