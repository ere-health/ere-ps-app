package health.ere.ps.service.kbv;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.hl7.fhir.r4.model.BooleanType;
import org.hl7.fhir.r4.model.Dosage;
import org.hl7.fhir.r4.model.Extension;
import org.hl7.fhir.r4.model.MedicationRequest;
import org.junit.jupiter.api.Test;

public class KBVFHIRUtilDosageTest {

    @Test
    public void freeTextDosageUsesKbv14Structure() {
        MedicationRequest medicationRequest = new MedicationRequest();

        KBVFHIRUtil.setFreeTextDosage(medicationRequest, "1-0-1-0", true);

        assertTrue(((BooleanType) medicationRequest.getExtensionByUrl(KBVFHIRUtil.DOSAGE_FLAG_URL).getValue()).getValue());
        assertEquals(1, medicationRequest.getDosageInstruction().size());
        Dosage dosage = medicationRequest.getDosageInstructionFirstRep();
        assertEquals("1-0-1-0", dosage.getText());
        assertNull(dosage.getExtensionByUrl(KBVFHIRUtil.DOSAGE_FLAG_URL), "DosageFlag must not be on dosageInstruction anymore");
        assertEquals("1-0-1-0", medicationRequest.getExtensionByUrl(KBVFHIRUtil.RENDERED_DOSAGE_INSTRUCTION_URL).getValue().primitiveValue());
        Extension meta = medicationRequest.getExtensionByUrl(KBVFHIRUtil.GENERATED_DOSAGE_INSTRUCTIONS_META_URL);
        assertEquals("1.0.1", meta.getExtensionByUrl("algorithmVersion").getValue().primitiveValue());
        assertEquals("de-DE", meta.getExtensionByUrl("language").getValue().primitiveValue());
    }

    @Test
    public void dosageFlagFalseHasNoDosageInstruction() {
        MedicationRequest medicationRequest = new MedicationRequest();

        KBVFHIRUtil.setFreeTextDosage(medicationRequest, "ignored", false);

        assertFalse(((BooleanType) medicationRequest.getExtensionByUrl(KBVFHIRUtil.DOSAGE_FLAG_URL).getValue()).getValue());
        assertTrue(medicationRequest.getDosageInstruction().isEmpty());
        assertNull(medicationRequest.getExtensionByUrl(KBVFHIRUtil.RENDERED_DOSAGE_INSTRUCTION_URL));
        assertNull(medicationRequest.getExtensionByUrl(KBVFHIRUtil.GENERATED_DOSAGE_INSTRUCTIONS_META_URL));
    }

    @Test
    public void migratesKbv13FlagFromDosageInstruction() {
        MedicationRequest medicationRequest = new MedicationRequest();
        medicationRequest.addDosageInstruction().setText("2x täglich")
            .addExtension(new Extension(KBVFHIRUtil.DOSAGE_FLAG_URL, new BooleanType(true)));

        KBVFHIRUtil.migrateDosageToV1_4(medicationRequest);

        assertNotNull(medicationRequest.getExtensionByUrl(KBVFHIRUtil.DOSAGE_FLAG_URL));
        assertEquals(1, medicationRequest.getDosageInstruction().size());
        assertFalse(medicationRequest.getDosageInstructionFirstRep().hasExtension());
        assertEquals("2x täglich", medicationRequest.getDosageInstructionFirstRep().getText());
        assertEquals("2x täglich", medicationRequest.getExtensionByUrl(KBVFHIRUtil.RENDERED_DOSAGE_INSTRUCTION_URL).getValue().primitiveValue());
    }

    @Test
    public void migratesPatientInstructionOfCompoundingToText() {
        MedicationRequest medicationRequest = new MedicationRequest();
        medicationRequest.addDosageInstruction().setPatientInstruction("dünn auftragen");

        KBVFHIRUtil.migrateDosageToV1_4(medicationRequest);

        Dosage dosage = medicationRequest.getDosageInstructionFirstRep();
        assertEquals("dünn auftragen", dosage.getText());
        assertFalse(dosage.hasPatientInstruction(), "patientInstruction is 0..0 in DosageDgMP");
        assertTrue(((BooleanType) medicationRequest.getExtensionByUrl(KBVFHIRUtil.DOSAGE_FLAG_URL).getValue()).getValue());
    }

    @Test
    public void migrationWithFlagFalseRemovesDosage() {
        MedicationRequest medicationRequest = new MedicationRequest();
        medicationRequest.addDosageInstruction()
            .addExtension(new Extension(KBVFHIRUtil.DOSAGE_FLAG_URL, new BooleanType(false)));

        KBVFHIRUtil.migrateDosageToV1_4(medicationRequest);

        assertFalse(((BooleanType) medicationRequest.getExtensionByUrl(KBVFHIRUtil.DOSAGE_FLAG_URL).getValue()).getValue());
        assertTrue(medicationRequest.getDosageInstruction().isEmpty());
    }

    @Test
    public void migrationKeepsStructuredDosage() {
        MedicationRequest medicationRequest = new MedicationRequest();
        medicationRequest.addExtension(new Extension(KBVFHIRUtil.DOSAGE_FLAG_URL, new BooleanType(true)));
        medicationRequest.addDosageInstruction().getTiming().getRepeat().setFrequency(1);

        KBVFHIRUtil.migrateDosageToV1_4(medicationRequest);

        assertEquals(1, medicationRequest.getDosageInstruction().size());
        assertTrue(medicationRequest.getDosageInstructionFirstRep().hasTiming());
        assertEquals(1, medicationRequest.getExtensionsByUrl(KBVFHIRUtil.DOSAGE_FLAG_URL).size());
    }
}
