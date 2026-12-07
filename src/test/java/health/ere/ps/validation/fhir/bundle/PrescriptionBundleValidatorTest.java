package health.ere.ps.validation.fhir.bundle;

import de.gematik.refv.commons.validation.ValidationResult;
import health.ere.ps.profile.TitusTestProfile;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.hl7.fhir.r4.model.Bundle;

import ca.uhn.fhir.context.FhirContext;
import ca.uhn.fhir.validation.ResultSeverityEnum;
import de.gematik.refv.commons.validation.ProfileValidityPeriodCheckStrategy;
import de.gematik.refv.commons.validation.ValidationOptions;
import de.gematik.refv.commons.validation.ValidationModule;
import de.gematik.refv.SupportedValidationModule;
import de.gematik.refv.ValidationModuleFactory;
import health.ere.ps.model.muster16.MedicationString;
import health.ere.ps.model.muster16.Muster16PrescriptionForm;
import health.ere.ps.service.fhir.bundle.PrescriptionBundlesBuilder;

@QuarkusTest
@TestProfile(TitusTestProfile.class)
public class PrescriptionBundleValidatorTest {

    @Inject
    PrescriptionBundleValidator prescriptionBundleValidator;

    @Test
    public void testKBV() throws Exception {
        assertValidBundle("./src/test/resources/examples-kbv-fhir-erp-v1-1-0/Beispiel_1.xml");
        assertValidBundle("./src/test/resources/simplifier_erezept/0428d416-149e-48a4-977c-394887b3d85c.xml");
        assertValidBundle("./src/test/resources/evdga/EVDGA_Bundle.xml");
        assertValidBundle("./src/test/resources/evdga/EVDGA_Bundle_BG_Arbeitsunfall.xml");

        assertValidBundle("./src/test/resources/examples-kbv-fhir-erp-v1-1-0/PZN_Nr1_VerordnungArzt.json");
        assertValidBundle("./src/test/resources/examples-kbv-fhir-erp-v1-3-2/PZN_Nr1_VerordnungArzt.json");
    }

    /**
     * The official KBV examples are dated before 1.4 became valid (2026-07-01), therefore the
     * validity period of the profile is not checked here.
     */
    @Test
    public void testKBV_1_4_Examples() throws Exception {
        // the injected bean is a client proxy, its fields can not be accessed directly
        ValidationModule erpModule = new ValidationModuleFactory().createValidationModule(SupportedValidationModule.ERP);
        ValidationOptions options = ValidationOptions.getDefaults();
        options.setProfileValidityPeriodCheckStrategy(ProfileValidityPeriodCheckStrategy.IGNORE);

        List<Path> examples;
        try (Stream<Path> stream = Files.list(Paths.get("./src/test/resources/examples-kbv-fhir-erp-v1-4"))) {
            examples = stream.filter(p -> p.toString().endsWith(".xml")).sorted().collect(Collectors.toList());
        }
        Assertions.assertFalse(examples.isEmpty(), "KBV 1.4 examples are available");
        List<String> failures = new ArrayList<>();
        for (Path example : examples) {
            // some examples start with an XML comment and no XML declaration which the
            // reference validator rejects as "invalid encoding", the bundle itself is fine
            String xml = Files.readString(example).replaceFirst("^\\s*<!--.*?-->\\s*", "");
            ValidationResult validationResult = erpModule.validateString(xml, options);
            if (!validationResult.isValid()) {
                failures.add(example.getFileName() + ": " + errorsOf(validationResult));
            }
        }
        Assertions.assertTrue(failures.isEmpty(), "Invalid KBV 1.4 examples:\n" + String.join("\n", failures));
    }

    @Test
    public void testMuster16BundleIsValidKBV_1_4() {
        assertValidGeneratedBundle(createMuster16Bundle("1-0-1-0"));
    }

    @Test
    public void testMuster16BundleWithoutDosageIsValidKBV_1_4() {
        Bundle bundle = createMuster16Bundle(null);
        assertValidGeneratedBundle(bundle);
    }

    private Bundle createMuster16Bundle(String dosage) {
        String today = new SimpleDateFormat("yyyy-MM-dd").format(new Date());
        Muster16PrescriptionForm form = new Muster16PrescriptionForm("TK", "101575519", List.of(),
            "Erika", "Mustermann", "Musterstr.", "1", "Berlin", "10623",
            "X110411675", "1964-03-13", "1000000",
            "031234567", "838382202", today,
            "Hans", "Topp-Glücklich", "Musterstr.", "2", "Berlin", "10623",
            "Dr. med.", "0301234567", "030123456789",
            "00", true,
            List.of(new MedicationString("Ibuprofen 600mg 20 St.", "N1", "FTA", dosage, null, "04351736")));
        List<Bundle> bundles = new PrescriptionBundlesBuilder(form).createBundles();
        Assertions.assertEquals(1, bundles.size());
        return bundles.get(0);
    }

    private void assertValidGeneratedBundle(Bundle bundle) {
        Assertions.assertEquals("https://fhir.kbv.de/StructureDefinition/KBV_PR_ERP_Bundle|1.4",
            bundle.getMeta().getProfile().get(0).getValue());
        String xml = FhirContext.forR4().newXmlParser().encodeResourceToString(bundle);
        ValidationResult validationResult = prescriptionBundleValidator.validateResource(xml, false, null);
        Assertions.assertTrue(validationResult.isValid(), "Not a valid KBV 1.4 bundle:\n" + errorsOf(validationResult) + "\n" + xml);
    }

    private static String errorsOf(ValidationResult validationResult) {
        return validationResult.getValidationMessages().stream()
            .filter(m -> m.getSeverity() == ResultSeverityEnum.ERROR || m.getSeverity() == ResultSeverityEnum.FATAL)
            .map(m -> m.getLocationString() + " - " + m.getMessage())
            .collect(Collectors.joining("\n"));
    }

    private void assertValidBundle(String fileName) throws Exception {
        String fileContent = Files.readString(Paths.get(fileName));
        ValidationResult validationResult = prescriptionBundleValidator.validateResource(fileContent, true, new ArrayList<>());
        Assertions.assertTrue(validationResult.isValid(), "Sample simplifier.net bundle has been successfully validated");
    }
}
