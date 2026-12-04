package de.uni_hamburg.study;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class Protocol {
    enum Type { WELCOME, ACCESS_CODE, INFORMATION, PARTICIPANT_IDENTIFICATION, QUESTIONNAIRE, EXPLANATION,
        EXAMPLE_VIDEO, EXAMPLE_QUESTION, STUDY_VIDEO, STUDY_QUESTION, COMPLETION }
    enum Field { TEXT, MULTILINE, NUMBER, SINGLE_CHOICE, MULTIPLE_CHOICE, DROPDOWN }
    enum Status { UNINITIALIZED, IN_PROGRESS, COMPLETED, ABANDONED, EXPIRED }
    static final String GROUP_ONE_INTRO = "explanationEnabled";
    static final String GROUP_TWO_INTRO = "group2";

    record VisibleWhen(String questionId, String option) {}

    record Question(String id, String label, Field type, boolean required, Integer min, Integer max,
                    Integer maxLength, List<String> options,
                    @JsonInclude(JsonInclude.Include.NON_NULL) VisibleWhen visibleWhen) {
        Question {
            options = options == null ? List.of() : List.copyOf(options);
        }
    }

    @com.fasterxml.jackson.annotation.JsonIgnoreProperties("loop")
    record Playback(boolean autoplay, boolean seek) {}

    enum BlockKind { LEAD, TEXT, BULLETS, STEPS, NOTE }

    record Block(BlockKind kind, String heading, String text, List<String> items, Integer omitWithoutExplanation) {
        Block {
            items = items == null ? List.of() : List.copyOf(items);
        }

        Block forCondition(boolean explanation) {
            if (omitWithoutExplanation == null) return this;
            var shown = new ArrayList<>(items);
            if (!explanation) shown.remove(omitWithoutExplanation.intValue());
            return new Block(kind, heading, text, shown, null);
        }
    }

    record Slide(List<Block> blocks, String example, boolean illustrationStrip) {
        Slide {
            blocks = List.copyOf(blocks);
        }

        Slide forCondition(boolean explanation) {
            return new Slide(blocks.stream().map(block -> block.forCondition(explanation)).toList(), example, illustrationStrip);
        }
    }

    record Step(String id, Type type, String title, Integer sourceSlide, List<String> content,
                String condition, Integer explanationOnlyParagraph, String questionnaireId, String videoId,
                Playback playback, String image, String imageAlt, List<Question> questions, Slide slide, Slide group2Slide) {
        Step {
            content = content == null ? List.of() : List.copyOf(content);
            questions = questions == null ? List.of() : List.copyOf(questions);
        }
        Step withQuestions(List<Question> definitions) {
            return new Step(id, type, title, sourceSlide, content, condition, explanationOnlyParagraph,
                    questionnaireId, videoId, playback, image, imageAlt, definitions, slide, group2Slide);
        }
        boolean included(Integer groupId, boolean legacyExplanation) {
            if (condition == null) return true;
            boolean groupTwo = Integer.valueOf(2).equals(groupId);
            return switch (condition) {
                case GROUP_ONE_INTRO -> groupId == null ? legacyExplanation : !groupTwo;
                case GROUP_TWO_INTRO -> groupTwo;
                default -> false;
            };
        }
        Slide presentation(Integer groupId, boolean legacyExplanation) {
            Slide selected = Integer.valueOf(2).equals(groupId) && group2Slide != null ? group2Slide : slide;
            return selected == null ? null : selected.forCondition(groupId != null || legacyExplanation);
        }
        List<String> paragraphs(boolean explanation) {
            var paragraphs = new ArrayList<>(content);
            if (!explanation && explanationOnlyParagraph != null) paragraphs.remove(explanationOnlyParagraph.intValue());
            if ("task".equals(id)) {
                paragraphs.replaceAll(text -> text.equals("Das Video läuft automatisch und wiederholt sich.")
                        ? "Das Video läuft automatisch einmal ab. Mit „Video neu starten“ können Sie es erneut abspielen."
                        : text);
            }
            return paragraphs;
        }
    }

    record Workflow(String version, List<Step> steps) {}
    record Questionnaire(String id, String version, boolean finalized, List<Question> questions) {}
    record Override(String file, String meaning) {}
    record Manifest(String version, String developmentFile, Map<String, Override> overrides) {}
    record Asset(UUID opaqueId, String key, int number, String kind, String meaning, String file, long size,
                 String digest, boolean placeholder) {}
    record Snapshot(String workflowVersion, String questionnaireVersion, String manifestVersion,
                    List<Step> steps, Map<String, Asset> assets, Map<String, String> illustrations) {
        List<Step> forGroup(Integer groupId, boolean legacyExplanation) {
            return steps.stream().filter(s -> s.included(groupId, legacyExplanation)).toList();
        }
    }

    // Only the fields in these DTOs are serialized to participants.
    record Player(String url, String mode, boolean autoplay, boolean seek) {}
    record Picture(String url, String alt) {}
    record View(String id, Type type, String title, List<String> content, List<Question> questions,
                Player video, Picture illustration, Slide slide) {}
    record State(Status status, int revision, int draftSequence, int position, int total, Instant expiresAt,
                 View step, Map<String, JsonNode> draft, boolean canBack, Integer groupId) {}
    record Welcome(View step, int total) {}
    record Create(String startKey) {}
    record AccessCode(int revision, String code) {}
    record Jump(int revision, int position) {}
    record Change(String stepId, int revision, int draftSequence, Map<String, JsonNode> answers) {}
    record ClientEvent(UUID id, String stepId, int revision, String type, Instant clientAt) {}
}
