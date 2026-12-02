package de.uni_hamburg.study;

import java.util.List;
import java.util.UUID;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/admin")
class ResearcherController {
    private final ResearchData research;
    private final Reports reports;
    private final LiveUpdates live;
    record Confirmation(String confirmation) {}

    ResearcherController(ResearchData research, Reports reports, LiveUpdates live) {
        this.research = research;
        this.reports = reports;
        this.live = live;
    }

    @GetMapping("/sessions")
    List<ResearchData.Summary> sessions() { return research.summaries(); }

    @GetMapping("/sessions/{id}")
    ResearchData.Detail detail(@PathVariable UUID id) { return research.detail(id); }

    @GetMapping("/sessions/{id}/events")
    List<StudyData.Event> events(@PathVariable UUID id) { return research.detail(id).events(); }

    @PostMapping("/sessions/{id}/abandon")
    void abandon(@PathVariable UUID id, @RequestBody Confirmation confirmation) {
        if (!"ABBRECHEN".equals(confirmation.confirmation())) throw StudyError.invalid("Bitte bestätigen Sie den Abbruch.");
        research.abandon(id);
    }

    @DeleteMapping("/sessions/{id}")
    void delete(@PathVariable UUID id, @RequestBody Confirmation confirmation) {
        if (!"LÖSCHEN".equals(confirmation.confirmation())) throw StudyError.invalid("Bitte bestätigen Sie die Löschung.");
        research.delete(id);
    }

    @GetMapping("/settings")
    ResearchData.Configuration configuration() { return research.configuration(); }

    @PatchMapping("/settings")
    ResearchData.Configuration configure(@RequestBody ResearchData.SettingsChange change) { return research.configure(change); }

    @GetMapping({"/videos", "/readiness"})
    ResearchData.Readiness readiness() { return research.readiness(research.realMode(), false); }

    @PostMapping("/videos/validate")
    ResearchData.Readiness validate(@RequestParam(defaultValue = "true") boolean real) {
        return research.readiness(real, true);
    }

    @GetMapping(path = "/live", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter live() { return live.connect(); }

    @GetMapping("/sessions/{id}/report.pdf")
    ResponseEntity<byte[]> pdf(@PathVariable UUID id, @RequestParam(defaultValue = "false") boolean anonymous) {
        var detail = research.detail(id);
        return download(reports.pdf(detail, anonymous), reports.filename(detail, anonymous) + "_Studienbericht.pdf", MediaType.APPLICATION_PDF);
    }

    @GetMapping("/sessions/{id}/answers.csv")
    ResponseEntity<byte[]> csv(@PathVariable UUID id, @RequestParam(defaultValue = "false") boolean anonymous,
                               @RequestParam(defaultValue = "false") boolean excel) {
        var detail = research.detail(id);
        return csv(reports.answers(List.of(detail), anonymous, excel), reports.filename(detail, anonymous) + "_Antworten.csv");
    }

    @GetMapping("/sessions/{id}/participants.csv")
    ResponseEntity<byte[]> participantCsv(@PathVariable UUID id, @RequestParam(defaultValue = "false") boolean anonymous,
                                          @RequestParam(defaultValue = "false") boolean excel) {
        var detail = research.detail(id);
        return csv(reports.participants(List.of(detail), anonymous, excel), reports.filename(detail, anonymous) + "_Fragebogen.csv");
    }

    @GetMapping("/exports/{dataset}.csv")
    ResponseEntity<byte[]> combined(@PathVariable String dataset, @RequestParam(defaultValue = "true") boolean anonymous,
                                    @RequestParam(defaultValue = "false") boolean excel) {
        var details = research.details();
        byte[] output = switch (dataset) {
            case "answers" -> reports.answers(details, anonymous, excel);
            case "participants" -> reports.participants(details, anonymous, excel);
            case "events" -> reports.events(details, anonymous, excel);
            default -> throw StudyError.missing();
        };
        return csv(output, "studie_" + dataset + ".csv");
    }

    private static ResponseEntity<byte[]> csv(byte[] content, String filename) {
        return download(content, filename, MediaType.parseMediaType("text/csv;charset=UTF-8"));
    }

    private static ResponseEntity<byte[]> download(byte[] content, String filename, MediaType type) {
        return ResponseEntity.ok().contentType(type).cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(filename, java.nio.charset.StandardCharsets.UTF_8).build().toString()).body(content);
    }
}
