package de.uni_hamburg.study;

import static de.uni_hamburg.study.ResearchData.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.nio.file.*;
import java.time.*;
import java.util.*;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

class ReportsLayoutTest {
    @Test
    void wrapsLongGermanResponsesAndPreservesUnicodeAndPageHeaders() throws Exception {
        var options = mock(StudyApplication.Options.class);
        var windowsFont = Path.of("C:/Windows/Fonts/arial.ttf");
        when(options.pdfFont()).thenReturn(Files.isRegularFile(windowsFont)
                ? windowsFont : Path.of("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"));
        when(options.logo()).thenReturn(Path.of("../frontend/projects/shared/assets/uhh.png"));
        when(options.reportZone()).thenReturn(ZoneId.of("Europe/Berlin"));
        var time = Instant.parse("2026-12-02T09:00:00Z");
        var summary = new Summary(UUID.randomUUID(), 18, "Ilie-Muller#18", "İlie Müller", Protocol.Status.COMPLETED,
                "WITH_EXPLANATION", true, "1.0.0", "1.0.0", "complete", "Danke", Protocol.Type.COMPLETION,
                null, 108, 108, 100, time, time, time.plusSeconds(60), time.plusSeconds(3600), false, 87, null, List.of());
        String longAnswer = "Die Gebärde könnte etwas über einen Gegenstand erzählen. ".repeat(24)
                + "\n" + "ÄÖÜ".repeat(90) + " Letztes Wort: Überraschung.";
        var gestures = new ArrayList<Gesture>();
        for (int n = 1; n <= 87; n++) gestures.add(new Gesture(n, "Grüße aus Köln", n == 1 ? longAnswer : "Vermutung", time));
        var detail = new Detail(summary, "İlie", "Müller", List.of(), List.of(), gestures, List.of());
        var reports = new Reports(options, Clock.fixed(time, ZoneOffset.UTC));
        try (var document = Loader.loadPDF(reports.pdf(detail, false))) {
            var extract = new PDFTextStripper();
            extract.setStartPage(1);
            extract.setEndPage(1);
            assertThat(extract.getText(document)).contains("İlie Müller").doesNotContain("Experimentelle Antworten");
            for (int page = 2; page <= document.getNumberOfPages(); page++) {
                extract.setStartPage(page);
                extract.setEndPage(page);
                assertThat(extract.getText(document)).contains("Experimentelle Antworten", "Antwort der Versuchsperson");
            }
            extract.setStartPage(2);
            extract.setEndPage(document.getNumberOfPages());
            assertThat(extract.getText(document)).contains("Letztes Wort:", "Überraschung.", "Grüße aus Köln", "87");
        }
        try (var document = Loader.loadPDF(reports.pdf(detail, true))) {
            assertThat(new PDFTextStripper().getText(document)).contains("P018").doesNotContain("İlie Müller", "Ilie-Muller");
        }
    }
}
