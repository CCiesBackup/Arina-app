package de.uni_hamburg.study;

import static de.uni_hamburg.study.Protocol.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import org.springframework.stereotype.Component;

@Component
class ContentCatalog {
    record Content(Workflow workflow, Questionnaire questionnaire, Manifest manifest,
                   List<Step> steps, Map<String, String> illustrations) {}
    private final ObjectMapper json;
    private final Path directory;

    ContentCatalog(ObjectMapper json, StudyApplication.Options options) {
        this.json = json;
        this.directory = options.contentDir().toAbsolutePath().normalize();
    }

    Content read() {
        try {
            Workflow workflow = readFile("workflow.json", Workflow.class);
            Questionnaire questionnaire = readFile("questionnaire.json", Questionnaire.class);
            String manifestFile = Files.isRegularFile(directory.resolve("private-video-manifest.json"))
                    ? "private-video-manifest.json" : "video-manifest.json";
            Manifest manifest = readFile(manifestFile, Manifest.class);
            validVersion(workflow.version());
            validVersion(questionnaire.version());
            validVersion(manifest.version());
            require(workflow.steps().size() >= 3, "Der Ablauf enthält zu wenige Schritte.");
            require(workflow.steps().getFirst().type() == Type.WELCOME
                    && workflow.steps().getLast().type() == Type.COMPLETION, "Start oder Abschluss fehlt.");
            checkQuestions(questionnaire.questions());
            require(!questionnaire.questions().isEmpty(), "Der Fragebogen ist leer.");
            Set<String> ids = new HashSet<>();
            Set<String> videoIds = new HashSet<>();
            Map<String, String> illustrations = new LinkedHashMap<>();
            List<Step> steps = new ArrayList<>();
            for (Step step : workflow.steps()) {
                require(validId(step.id()) && ids.add(step.id()), "Ungültige oder doppelte Schritt-ID.");
                require(step.type() != null && step.title() != null && !step.title().isBlank(), "Ein Schritt hat keinen Typ oder Titel.");
                require(step.condition() == null || (step.type() == Type.EXPLANATION
                        && Set.of(GROUP_ONE_INTRO, GROUP_TWO_INTRO).contains(step.condition())),
                        "Ungültige Bedingung für einen Ablaufschritt.");
                require(step.explanationOnlyParagraph() == null || (step.explanationOnlyParagraph() >= 0
                        && step.explanationOnlyParagraph() < step.content().size()), "Ungültiger Absatzindex.");
                if (step.type() == Type.QUESTIONNAIRE) {
                    require(Objects.equals(questionnaire.id(), step.questionnaireId()), "Der Fragebogen fehlt.");
                    step = step.withQuestions(questionnaire.questions());
                }
                checkQuestions(step.questions());
                checkSlide(step, step.slide());
                if (step.group2Slide() != null) {
                    require(step.slide() != null && step.condition() == null, "Die alternative Einführungsfolie benötigt eine gemeinsame Folie.");
                    checkSlide(step, step.group2Slide());
                }
                boolean needsVideo = switch (step.type()) {
                    case EXAMPLE_VIDEO, EXAMPLE_QUESTION, STUDY_VIDEO, STUDY_QUESTION -> true;
                    default -> false;
                };
                require(!needsVideo || step.videoId() != null, "Ein Videoschritt hat keine Video-ID.");
                if (step.videoId() != null) {
                    require(step.playback() != null && VideoCatalog.validKey(step.videoId()) && videoIds.add(step.videoId()),
                            "Ungültige oder doppelte Video-ID.");
                    String prefix = switch (step.type()) {
                        case EXAMPLE_VIDEO, EXAMPLE_QUESTION -> "example-";
                        case STUDY_VIDEO, STUDY_QUESTION -> "study-";
                        case EXPLANATION -> "explanation-";
                        default -> "";
                    };
                    require(!prefix.isEmpty() && step.videoId().startsWith(prefix), "Video-ID und Schritttyp passen nicht zusammen.");
                }
                require((step.type() != Type.STUDY_QUESTION && step.type() != Type.EXAMPLE_QUESTION)
                        || step.questions().stream().anyMatch(Question::required), "Eine Pflichtantwort für ein Video fehlt.");
                if (step.image() != null) {
                    require(step.imageAlt() != null && !step.imageAlt().isBlank(), "Ein Alternativtext für eine Abbildung fehlt.");
                    Path path = image(step.image());
                    illustrations.put(step.image(), VideoCatalog.fileDigest(path));
                }
                steps.add(step);
            }
            require(steps.stream().filter(s -> s.type() == Type.WELCOME).count() == 1
                    && steps.stream().filter(s -> s.type() == Type.COMPLETION).count() == 1
                    && steps.get(1).type() == Type.ACCESS_CODE && steps.get(2).type() == Type.INFORMATION
                    && steps.stream().filter(s -> s.type() == Type.ACCESS_CODE).count() == 1
                    && steps.stream().noneMatch(s -> s.type() == Type.PARTICIPANT_IDENTIFICATION)
                    && steps.subList(0, 3).stream().allMatch(s -> s.condition() == null && s.questions().isEmpty()),
                    "Der Ablauf benötigt einen Start, einen Teilnahme-Code, eine Informationsseite und einen Abschluss.");
            require(steps.stream().anyMatch(s -> GROUP_ONE_INTRO.equals(s.condition()))
                    && steps.stream().anyMatch(s -> GROUP_TWO_INTRO.equals(s.condition())),
                    "Für jede Gruppe ist eine Einführung erforderlich.");
            require(manifest.developmentFile() != null && manifest.developmentFile().matches("[a-zA-Z0-9-]+[.]mp4"),
                    "Ungültiger Dateiname für das Entwicklungsvideo.");
            require(manifest.overrides() != null && videoIds.containsAll(manifest.overrides().keySet()),
                    "Das Videomanifest verweist auf unbekannte Schritte.");
            return new Content(workflow, questionnaire, manifest, List.copyOf(steps), illustrations);
        } catch (IOException | NullPointerException error) {
            throw new StudyError(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE, "Die Studienkonfiguration konnte nicht gelesen werden.");
        }
    }

    Path image(String name) throws IOException {
        if (!name.matches("[a-z0-9-]+[.]png")) throw new IOException("Invalid illustration ID");
        Path path = directory.resolve("illustrations").resolve(name);
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) > 5_000_000) {
            throw new IOException("Invalid illustration");
        }
        return path;
    }

    private <T> T readFile(String name, Class<T> target) throws IOException {
        return json.readerFor(target).with(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .readValue(Files.readAllBytes(directory.resolve(name)));
    }

    private static void validVersion(String version) {
        require(version != null && version.matches("[0-9]+[.][0-9]+[.][0-9]+([-][a-zA-Z0-9.-]+)?"), "Ungültige Versionsnummer.");
    }

    private static boolean validId(String id) { return id != null && id.matches("[a-z][a-z0-9-]{0,79}"); }

    private static void checkSlide(Step step, Slide slide) {
        if (slide == null) return;
        require(step.content().isEmpty() && !slide.blocks().isEmpty(), "Ungültiger Inhalt für eine formatierte Seite.");
        require(!slide.illustrationStrip() || step.image() != null, "Für das gewünschte Bildformat fehlt die Illustration.");
        require(slide.example() == null || (!slide.example().isBlank() && step.type() == Type.EXPLANATION
                && (step.videoId() != null || step.image() != null)), "Ungültige Beispielgebärde.");
        for (Block block : slide.blocks()) {
            require(block.kind() != null, "Ein Inhaltsblock hat keinen Typ.");
            boolean list = block.kind() == BlockKind.BULLETS || block.kind() == BlockKind.STEPS;
            require(list
                    ? block.text() == null && !block.items().isEmpty() && block.items().stream().noneMatch(String::isBlank)
                    : block.items().isEmpty() && block.text() != null && !block.text().isBlank(), "Ungültiger Inhaltsblock.");
            Integer omit = block.omitWithoutExplanation();
            require(omit == null || (omit >= 0 && omit < block.items().size() && block.items().size() > 1),
                    "Ungültiger Index für einen bedingten Listeneintrag.");
        }
    }

    private static void checkQuestions(List<Question> questions) {
        Map<String, Question> previous = new HashMap<>();
        require(questions != null && questions.size() <= 30, "Ungültige Anzahl von Fragen.");
        for (Question q : questions) {
            require(validId(q.id()) && !previous.containsKey(q.id()) && q.type() != null && q.label() != null && !q.label().isBlank(),
                    "Ungültige oder doppelte Frage.");
            if (Set.of(Field.DROPDOWN, Field.SINGLE_CHOICE, Field.MULTIPLE_CHOICE).contains(q.type())) {
                require(!q.options().isEmpty() && q.options().size() <= 30 && new HashSet<>(q.options()).size() == q.options().size()
                        && q.options().stream().noneMatch(o -> o.isBlank() || o.length() > 200), "Ungültige Antwortoptionen.");
            }
            require(q.maxLength() == null || (q.maxLength() >= 1 && q.maxLength() <= 2000), "Ungültige Feldlänge.");
            require(q.min() == null || q.max() == null || q.min() <= q.max(), "Ungültiger Zahlenbereich.");
            var condition = q.visibleWhen();
            if (condition != null) {
                var parent = previous.get(condition.questionId());
                require(parent != null && parent.visibleWhen() == null
                        && (parent.type() == Field.SINGLE_CHOICE || parent.type() == Field.DROPDOWN)
                        && condition.option() != null && parent.options().contains(condition.option()),
                        "Die Folgefrage benötigt eine frühere Auswahlfrage mit passender Antwortoption.");
            }
            previous.put(q.id(), q);
        }
    }

    private static void require(boolean supported, String message) {
        if (!supported) throw new StudyError(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE, message);
    }
}
