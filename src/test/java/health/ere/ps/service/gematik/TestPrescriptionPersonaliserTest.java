package health.ere.ps.service.gematik;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ca.uhn.fhir.context.FhirContext;
import ca.uhn.fhir.parser.IParser;
import de.gematik.refv.SupportedValidationModule;
import de.gematik.refv.ValidationModuleFactory;
import de.gematik.refv.commons.validation.ProfileValidityPeriodCheckStrategy;
import de.gematik.refv.commons.validation.ValidationOptions;
import de.gematik.refv.commons.validation.ValidationResult;
import java.nio.file.Files;
import java.nio.file.Path;
import org.hl7.fhir.r4.model.Bundle;
import org.hl7.fhir.r4.model.Coverage;
import org.hl7.fhir.r4.model.Identifier;
import org.hl7.fhir.r4.model.Medication;
import org.hl7.fhir.r4.model.MedicationRequest;
import org.hl7.fhir.r4.model.Patient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class TestPrescriptionPersonaliserTest {

    private Bundle prescription;

    @BeforeEach
    void loadExample() throws Exception {
        prescription = FhirContext.forR4().newXmlParser().parseResource(Bundle.class, Files.readString(
            Path.of("src/test/resources/examples-kbv-fhir-erp-v1-3/Beispiel_1_PZN.xml")));
    }

    @Test
    void writesPatientInsurerAndMedicineIntoThePrescription() {
        TestPrescriptionPersonaliser.personalise(
            prescription, "X110678950", "Erika", "Musterfrau", "109500969", "Ibuprofen 600 mg");

        final Patient patient = first(Patient.class);
        assertEquals("X110678950", patient.getIdentifierFirstRep().getValue());
        assertEquals("Erika Musterfrau", patient.getNameFirstRep().getNameAsSingleString());
        assertEquals("109500969", first(Coverage.class).getPayorFirstRep().getIdentifier().getValue());
        assertEquals("Ibuprofen 600 mg", first(Medication.class).getCode().getText());
    }

    @Test
    void leavesWhatIsNotGivenUnchanged() {
        TestPrescriptionPersonaliser.personalise(prescription, null, null, null, null, null);

        assertEquals("Ludger Königsstein", first(Patient.class).getNameFirstRep().getNameAsSingleString());
        assertEquals("Januvia® 50 mg 28 Filmtabletten N1", first(Medication.class).getCode().getText());
    }

    @Test
    void linksThePrescriptionToTheMedicationPlanEntry() {
        TestPrescriptionPersonaliser.linkToMedicationPlan(prescription, "8cc8e04b-6df7-43b5-b847-508268e95ba7");

        final Identifier planEntry = first(MedicationRequest.class).getBasedOnFirstRep().getIdentifier();
        assertEquals("https://gematik.de/fhir/sid/emp-identifier", planEntry.getSystem());
        assertEquals("8cc8e04b-6df7-43b5-b847-508268e95ba7", planEntry.getValue());
    }

    @Test
    void withoutIdentifierThePrescriptionStaysUnlinked() {
        TestPrescriptionPersonaliser.linkToMedicationPlan(prescription, null);

        assertTrue(first(MedicationRequest.class).getBasedOn().isEmpty());
    }

    @Test
    void linkedPrescriptionIsValidKbv14() throws Exception {
        // keep the resource ids of the example, by default the parser replaces them with the fullUrl
        final IParser xml = FhirContext.forR4().newXmlParser().setOverrideResourceIdWithBundleEntryFullUrl(false);
        final Bundle example = xml.parseResource(Bundle.class, Files.readString(
            Path.of("src/test/resources/examples-kbv-fhir-erp-v1-4/Beispiel_1.xml")));
        TestPrescriptionPersonaliser.linkToMedicationPlan(example, "8cc8e04b-6df7-43b5-b847-508268e95ba7");

        // the KBV examples are dated before 1.4 became valid, so the validity period is not checked
        final ValidationOptions options = ValidationOptions.getDefaults();
        options.setProfileValidityPeriodCheckStrategy(ProfileValidityPeriodCheckStrategy.IGNORE);
        final ValidationResult result = new ValidationModuleFactory()
            .createValidationModule(SupportedValidationModule.ERP)
            .validateString(xml.encodeResourceToString(example), options);

        assertTrue(result.isValid(), () -> result.getValidationMessages().toString());
    }

    private <T> T first(final Class<T> type) {
        return prescription.getEntry().stream()
            .map(Bundle.BundleEntryComponent::getResource)
            .filter(type::isInstance)
            .map(type::cast)
            .findFirst()
            .orElseThrow();
    }
}
