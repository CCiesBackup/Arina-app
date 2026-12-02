package de.uni_hamburg.study;

import static de.uni_hamburg.study.ResearchData.*;

import java.awt.Color;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.*;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

@Component
class Reports {
    private static final Color INK = new Color(17, 40, 54);
    private static final Color ACCENT = new Color(54, 100, 98);
    private static final Color RULE = new Color(207, 220, 217);
    private final StudyApplication.Options options;
    private final Clock clock;
    private final DateTimeFormatter timestamp;

    Reports(StudyApplication.Options options, Clock clock) {
        this.options = options;
        this.clock = clock;
        this.timestamp = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm").withZone(options.reportZone());
    }

    String filename(Detail detail, boolean anonymous) {
        return participantId(detail.session(), anonymous).replaceAll("[^\\p{L}\\p{N}_-]", "_");
    }

    private static String participantId(Summary s, boolean anonymous) {
        return anonymous ? "P%03d".formatted(s.number()) : s.identifier();
    }

    byte[] answers(List<Detail> details, boolean anonymous, boolean excel) {
        var csv = new Csv(excel);
        csv.row("participant_id", "session_number", "session_status", "experimental_condition", "workflow_version",
                "questionnaire_version", "study_mode", "gesture_number", "gesture_meaning", "participant_answer", "answer_timestamp");
        for (Detail detail : details) {
            var s = detail.session();
            for (Gesture g : detail.gestures()) {
                csv.row(participantId(s, anonymous), s.number(), s.status(), s.condition(), s.workflowVersion(),
                        s.questionnaireVersion(), s.realMode() ? "REAL" : "DEVELOPMENT", g.number(), g.meaning(),
                        g.answer(), g.submittedAt());
            }
        }
        return csv.bytes();
    }

    byte[] participants(List<Detail> details, boolean anonymous, boolean excel) {
        var csv = new Csv(excel);
        var header = new ArrayList<Object>(List.of("participant_id", "session_number", "session_status",
                "experimental_condition", "workflow_version", "questionnaire_version", "study_mode", "started_at", "completed_at"));
        if (!anonymous) header.addAll(List.of("first_name", "last_name"));
        header.addAll(List.of("step_id", "question_id", "question", "answer", "answer_timestamp"));
        csv.row(header.toArray());
        for (Detail detail : details) {
            var s = detail.session();
            List<Response> responses = detail.questionnaire().isEmpty()
                    ? Collections.singletonList(null) : detail.questionnaire();
            for (Response q : responses) {
                var row = new ArrayList<Object>(List.of(participantId(s, anonymous), s.number(), s.status(),
                        s.condition(), s.workflowVersion(), s.questionnaireVersion(), s.realMode() ? "REAL" : "DEVELOPMENT", s.createdAt()));
                row.add(s.completedAt());
                if (!anonymous) { row.add(detail.firstName()); row.add(detail.lastName()); }
                if (q == null) row.addAll(Collections.nCopies(5, null));
                else Collections.addAll(row, q.stepId(), q.questionId(), q.question(), q.answer(), q.submittedAt());
                csv.row(row.toArray());
            }
        }
        return csv.bytes();
    }

    byte[] events(List<Detail> details, boolean anonymous, boolean excel) {
        var csv = new Csv(excel);
        csv.row("participant_id", "step_id", "event_type", "client_timestamp", "server_timestamp", "revision");
        for (Detail detail : details) {
            for (var event : detail.events()) {
                csv.row(participantId(detail.session(), anonymous), event.stepId(), event.type(), event.clientAt(),
                        event.receivedAt(), event.revision());
            }
        }
        return csv.bytes();
    }

    byte[] pdf(Detail detail, boolean anonymous) {
        try (var document = new PDDocument(); var output = new ByteArrayOutputStream()) {
            var font = PDType0Font.load(document, options.pdfFont().toFile());
            var logo = PDImageXObject.createFromFileByContent(options.logo().toFile(), document);
            var s = detail.session();
            String id = participantId(s, anonymous);
            var pdf = new Layout(document, font, logo, id, timestamp.format(clock.instant()));
            pdf.page("Studienbericht", false);
            if (!anonymous) pdf.field("Name der Versuchsperson", s.participantName());
            pdf.field("Sitzungskennung", id);
            pdf.field("Status", status(s.status()) + (s.realMode() ? " · Studienmodus" : " · Entwicklungsmodus"));
            pdf.field("Studienbeginn", timestamp.format(s.createdAt()));
            pdf.field("Abschluss · Dauer", s.completedAt() == null ? "—" : timestamp.format(s.completedAt()) + " · "
                    + Duration.between(s.createdAt(), s.completedAt()).toMinutes() + " Min.");
            pdf.field("Versuchsbedingung", s.condition().equals("WITH_EXPLANATION") ? "Mit Gebärdenerklärung" : "Ohne Gebärdenerklärung");
            pdf.field("Ablauf · Fragebogen", s.workflowVersion() + "  /  " + s.questionnaireVersion());
            pdf.field("Abgegebene Studienantworten", detail.gestures().stream().filter(g -> g.answer() != null).count() + " von " + detail.gestures().size());
            pdf.heading("Fragebogen");
            if (detail.questionnaire().isEmpty()) pdf.field("Antworten", "—");
            for (Response response : detail.questionnaire()) pdf.field(response.question(), response.answer());
            pdf.page("Experimentelle Antworten", true);
            for (Gesture gesture : detail.gestures()) pdf.gesture(gesture);
            pdf.closePage();
            document.save(output);
            return output.toByteArray();
        } catch (IOException | IllegalArgumentException error) {
            org.slf4j.LoggerFactory.getLogger(Reports.class).warn("PDF generation failed: {}", error.getClass().getSimpleName());
            throw new StudyError(HttpStatus.SERVICE_UNAVAILABLE, "Der PDF-Bericht konnte nicht erstellt werden.");
        }
    }

    private static String status(Protocol.Status status) {
        return switch (status) {
            case UNINITIALIZED -> "Ohne Namensangabe";
            case IN_PROGRESS -> "Läuft";
            case COMPLETED -> "Abgeschlossen";
            case ABANDONED -> "Abgebrochen";
            case EXPIRED -> "Abgelaufen";
        };
    }

    static final class Csv {
        private final StringBuilder data = new StringBuilder();
        private final char delimiter;

        Csv(boolean excel) {
            delimiter = excel ? ';' : ',';
            if (excel) data.append('\ufeff');
        }

        void row(Object... columns) {
            for (int i = 0; i < columns.length; i++) {
                if (i > 0) data.append(delimiter);
                String value = Objects.toString(columns[i], "");
                String probe = value.stripLeading();
                if ((!probe.isEmpty() && "=+-@＝＋－＠".indexOf(probe.charAt(0)) >= 0)
                        || (!value.isEmpty() && "\t\r\n".indexOf(value.charAt(0)) >= 0)) value = "'" + value;
                data.append('"').append(value.replace("\"", "\"\"")).append('"');
            }
            data.append("\r\n");
        }

        byte[] bytes() { return data.toString().getBytes(StandardCharsets.UTF_8); }
    }

    private static final class Layout {
        private final PDDocument document;
        private final PDFont font;
        private final PDImageXObject logo;
        private final String id;
        private final String generatedAt;
        private PDPageContentStream stream;
        private float y;
        private int number;

        Layout(PDDocument document, PDFont font, PDImageXObject logo, String id, String generatedAt) {
            this.document = document;
            this.font = font;
            this.logo = logo;
            this.id = id;
            this.generatedAt = generatedAt;
        }

        void page(String title, boolean table) throws IOException {
            closePage();
            PDPage page = new PDPage(PDRectangle.A4);
            document.addPage(page);
            stream = new PDPageContentStream(document, page);
            number++;
            stream.drawImage(logo, 46, 758, 159, 53);
            text(337, 791, 10, "FAKULTÄT", INK);
            text(337, 775, 10, "FÜR GEISTESWISSENSCHAFTEN", ACCENT);
            line(748);
            text(46, 710, 24, title, INK);
            y = 677;
            if (table) {
                text(46, y, 9, "Gebärde Nr.", ACCENT);
                text(118, y, 9, "Bedeutung der Gebärde", ACCENT);
                text(275, y, 9, "Antwort der Versuchsperson", ACCENT);
                y -= 10;
                line(y);
                y -= 18;
            }
        }

        void heading(String title) throws IOException {
            if (y < 105) page("Studienbericht · Fragebogen", false);
            y -= 8;
            text(46, y, 15, title, ACCENT);
            y -= 23;
        }

        void field(String label, String value) throws IOException {
            if (y < 96) page("Studienbericht · Fortsetzung", false);
            for (String line : wrap(label, 503, 9)) { text(46, y, 9, line, ACCENT); y -= 12; }
            for (String line : wrap(Objects.toString(value, "—"), 503, 11)) {
                if (y < 68) page("Studienbericht · Fortsetzung", false);
                text(46, y, 11, line, INK);
                y -= 14;
            }
            y -= 9;
        }

        void gesture(Gesture gesture) throws IOException {
            var meanings = wrap(Objects.toString(gesture.meaning(), "—"), 140, 10);
            var answers = wrap(Objects.toString(gesture.answer(), "—"), 273, 10);
            int rows = Math.max(meanings.size(), answers.size());
            if (y - Math.min(rows, 42) * 13 < 65) page("Experimentelle Antworten", true);
            for (int i = 0; i < rows; i++) {
                if (y < 70) {
                    page("Experimentelle Antworten", true);
                    text(46, y, 9, gesture.number() + " (Forts.)", ACCENT);
                } else if (i == 0) text(46, y, 10, Integer.toString(gesture.number()), INK);
                if (i < meanings.size()) text(118, y, 10, meanings.get(i), INK);
                if (i < answers.size()) text(275, y, 10, answers.get(i), INK);
                y -= 13;
            }
            line(y + 5);
            y -= 7;
        }

        void closePage() throws IOException {
            if (stream == null) return;
            line(54);
            text(46, 38, 8, id + "  ·  Erstellt am " + generatedAt, ACCENT);
            text(515, 38, 8, "Seite " + number, ACCENT);
            stream.close();
            stream = null;
        }

        private void line(float at) throws IOException {
            stream.setStrokingColor(RULE);
            stream.moveTo(46, at);
            stream.lineTo(549, at);
            stream.stroke();
        }

        private void text(float x, float at, float size, String value, Color color) throws IOException {
            stream.setNonStrokingColor(color);
            stream.beginText();
            stream.setFont(font, size);
            stream.newLineAtOffset(x, at);
            stream.showText(supported(value));
            stream.endText();
        }

        private String supported(String text) {
            var safe = new StringBuilder();
            text.codePoints().forEach(cp -> {
                if (Character.isISOControl(cp)) { safe.append(' '); return; }
                String character = Character.toString(cp);
                try { font.encode(character); safe.append(character); }
                catch (IllegalArgumentException | IOException error) { safe.append('□'); }
            });
            return safe.toString();
        }

        private List<String> wrap(String value, float width, float size) throws IOException {
            List<String> lines = new ArrayList<>();
            for (String paragraph : value.split("\\R", -1)) {
                String remaining = supported(paragraph);
                while (font.getStringWidth(remaining) * size / 1000 > width) {
                    int end = 0;
                    while (end < remaining.length()) {
                        int next = remaining.offsetByCodePoints(end, 1);
                        if (font.getStringWidth(remaining.substring(0, next)) * size / 1000 > width) break;
                        end = next;
                    }
                    int space = remaining.lastIndexOf(' ', end);
                    if (space > 0) end = space;
                    lines.add(remaining.substring(0, end));
                    remaining = remaining.substring(end).stripLeading();
                }
                lines.add(remaining);
            }
            return lines;
        }
    }
}
