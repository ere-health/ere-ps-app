package health.ere.ps.validation.fhir.bundle;

import ca.uhn.fhir.validation.ResultSeverityEnum;
import de.gematik.refv.commons.validation.ValidationResult;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.stream.Collectors;

/**
 * Validates the bundles the frontend creates for the four medication types (PZN, free text,
 * ingredient, compounding) against the KBV eRezept 1.4 profiles, and a draft stored in the 1.3
 * shape that the frontend migrates before signing.
 * <p>
 * The bundles are written by the frontend's own code, see
 * frontend/__tests__/kbv14/generateBundles.mjs. The frontend test kbv14-bundles.test.mjs fails
 * when the files no longer match what the frontend generates.
 */
public class FrontendBundlesKbv14ValidationTest {

    private static final Path BUNDLES = Paths.get(
        "./src/main/resources/META-INF/resources/frontend/__tests__/fixtures/kbv-1.4");

    // the validator the backend runs on every "SignAndUploadBundles" message of the frontend
    private static PrescriptionBundleValidator prescriptionBundleValidator;

    @BeforeAll
    static void createValidator() {
        prescriptionBundleValidator = new PrescriptionBundleValidator();
        prescriptionBundleValidator.init();
    }

    @ParameterizedTest
    @ValueSource(strings = {"pzn", "freetext", "ingredient", "compounding", "migrated-draft"})
    void frontendBundleIsValidKBV_1_4(String medicationType) throws Exception {
        String json = Files.readString(BUNDLES.resolve(medicationType + ".json"));
        Assertions.assertTrue(json.contains("KBV_PR_ERP_Bundle|1.4"), "bundle uses the 1.4 profile");

        ValidationResult validationResult = prescriptionBundleValidator.validateResource(json, false, null);

        String errors = validationResult.getValidationMessages().stream()
            .filter(m -> m.getSeverity() == ResultSeverityEnum.ERROR || m.getSeverity() == ResultSeverityEnum.FATAL)
            .map(m -> m.getLocationString() + " - " + m.getMessage())
            .collect(Collectors.joining("\n"));
        Assertions.assertTrue(validationResult.isValid(),
            "Frontend bundle for " + medicationType + " is not a valid KBV 1.4 bundle:\n" + errors);
    }
}
