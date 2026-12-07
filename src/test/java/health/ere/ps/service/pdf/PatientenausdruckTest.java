package health.ere.ps.service.pdf;

import ca.uhn.fhir.context.FhirContext;
import health.ere.ps.model.gematik.BundleWithAccessCodeOrThrowable;
import health.ere.ps.service.transformer.XslTransformerProvider;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.hl7.fhir.r4.model.Bundle;
import org.hl7.fhir.r4.model.Patient;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import javax.xml.transform.Transformer;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import java.io.InputStream;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks the "Ausdruck zur Einlösung Ihrer Verordnung: E-Rezept" against chapter 6.2 of the KBV
 * "Technische Anlage zur elektronischen Arzneimittelverordnung (e16A)", version 1.77.
 * The PDFs are written to target/patientenausdruck for a visual comparison with the KBV template.
 */
class PatientenausdruckTest {

    private static final Path TARGET = Paths.get("target/patientenausdruck");
    private static final String ACCESS_CODE = "777bea0e13cc9c42ceec14aec3ddee2263325dc2c6c699db115f58fe423607ea";
    private static final FhirContext fhirContext = FhirContext.forR4();
    private static DocumentService documentService;
    private static XslTransformerProvider transformerProvider;

    @BeforeAll
    static void createDocumentService() throws Exception {
        Files.createDirectories(TARGET);
        transformerProvider = new XslTransformerProvider();
        transformerProvider.init();
        documentService = new DocumentService();
        documentService.xmlTransformerProvider = transformerProvider;
        documentService.init();
    }

    private static Bundle example(String name) throws Exception {
        try (InputStream in = PatientenausdruckTest.class.getResourceAsStream("/examples-kbv-fhir-erp-v1-4/" + name + ".xml")) {
            return fhirContext.newXmlParser().parseResource(Bundle.class, in);
        }
    }

    /**
     * Renders the examples into one PDF and returns the text of each printout. All prescriptions get the
     * insurant of the first example because only prescriptions of one insurant share a printout (P6-22).
     */
    private static List<String> print(String fileName, String... examples) throws Exception {
        List<BundleWithAccessCodeOrThrowable> bundles = new ArrayList<>();
        Patient patient = null;
        for (String example : examples) {
            Bundle bundle = example(example);
            for (Bundle.BundleEntryComponent entry : bundle.getEntry()) {
                if (entry.getResource() instanceof Patient) {
                    if (patient == null) {
                        patient = (Patient) entry.getResource();
                    } else {
                        entry.setResource(patient);
                    }
                }
            }
            bundles.add(new BundleWithAccessCodeOrThrowable(bundle, ACCESS_CODE));
        }
        byte[] pdf = documentService.generateERezeptPdf(bundles).toByteArray();
        Files.write(TARGET.resolve(fileName + ".pdf"), pdf);

        // the text is taken from the XSL-FO document the PDF is rendered from
        StringBuilder xml = new StringBuilder("<root xmlns=\"http://hl7.org/fhir\">");
        for (BundleWithAccessCodeOrThrowable bundle : bundles) {
            xml.append("<bundle><accessCode>").append(bundle.getAccessCode()).append("</accessCode>")
                    .append(fhirContext.newXmlParser().encodeResourceToString(bundle.getBundle())).append("</bundle>");
        }
        xml.append("</root>");
        Transformer transformer = transformerProvider.getTransformer("/fop/ERezeptTemplate.xsl");
        transformer.setParameter("bundleFileUrl", "file:/bundles.xml");
        StringWriter fo = new StringWriter();
        transformer.transform(new StreamSource(new StringReader(xml.toString())), new StreamResult(fo));

        List<String> pages = new ArrayList<>();
        String[] sequences = fo.toString().split("<fo:page-sequence");
        for (int i = 1; i < sequences.length; i++) {
            pages.add(sequences[i].replaceAll("<[^>]*>", " ").replace("\u200B", "").replaceAll("\\s+", " "));
        }
        try (PDDocument document = PDDocument.load(pdf)) {
            assertEquals(pages.size(), document.getNumberOfPages(), "one page per printout");
        }
        return pages;
    }

    @Test
    void pznPrescription() throws Exception {
        List<String> pages = print("pzn", "Beispiel_1");
        assertEquals(1, pages.size());
        String text = pages.get(0);
        assertTrue(text.contains("E-Rezept"), text);
        assertTrue(text.contains("PZN:"), text);
        assertFalse(text.contains("undefined"), text);
    }

    @Test
    void fourPrescriptionTypesOnOnePrintout() throws Exception {
        List<String> pages = print("four-types", "Beispiel_1", "Beispiel_21_1", "Beispiel_25", "Beispiel_22");
        assertEquals(1, pages.size(), "P6-22: up to four prescriptions on one printout");
        String text = pages.get(0);
        assertTrue(text.contains("Rezeptur"), text);
        assertTrue(text.contains("Freitextverordnung"), text);
    }

    @Test
    void fifthPrescriptionStartsNewPrintout() throws Exception {
        List<String> pages = print("five", "Beispiel_1", "Beispiel_2", "Beispiel_3", "Beispiel_4", "Beispiel_5");
        assertEquals(2, pages.size(), "P6-22: not more than four prescriptions on one printout");
    }

    @Test
    void multiplePrescriptionPartsInAscendingOrder() throws Exception {
        List<String> pages = print("mvo", "Beispiel_10_3", "Beispiel_1", "Beispiel_10_1", "Beispiel_10_2", "Beispiel_10_4");
        String first = pages.get(0);
        int part1 = first.indexOf("Teil 1 von 4");
        int part2 = first.indexOf("Teil 2 von 4");
        int part3 = first.indexOf("Teil 3 von 4");
        int part4 = first.indexOf("Teil 4 von 4");
        assertTrue(part1 >= 0 && part1 < part2 && part2 < part3 && part3 < part4, "P6-221: " + first);
    }

    @Test
    void btmAndTPrescriptionAreMarked() throws Exception {
        assertTrue(print("btm", "Beispiel_67_Freitext_BtM").get(0).contains("BtM-Rezept"));
        assertTrue(print("t-rezept", "Beispiel_72_Freitext_TRp").get(0).contains("T-Rezept"));
    }
}
