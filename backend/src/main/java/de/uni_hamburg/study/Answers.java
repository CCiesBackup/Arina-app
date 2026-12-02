package de.uni_hamburg.study;

import static de.uni_hamburg.study.Protocol.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.TextNode;
import java.text.Normalizer;
import java.util.*;

final class Answers {
    private Answers() {}

    static Map<String, JsonNode> validate(Step step, Map<String, JsonNode> raw, boolean commit) {
        Map<String, JsonNode> input = raw == null ? Map.of() : raw;
        var normalized = new LinkedHashMap<String, JsonNode>();
        var ids = step.questions().stream().map(Question::id).toList();
        if (!ids.containsAll(input.keySet())) throw StudyError.invalid("Die Antworten gehören nicht zu diesem Schritt.");
        for (Question question : step.questions()) {
            JsonNode value = input.get(question.id());
            if (value == null || value.isNull() || (value.isTextual() && value.asText().isBlank())
                    || (value.isArray() && value.isEmpty())) {
                if (commit && question.required()) throw StudyError.invalid("Bitte beantworten Sie alle Pflichtfragen.");
                continue;
            }
            boolean valid = switch (question.type()) {
                case TEXT, MULTILINE -> value.isTextual()
                        && value.asText().length() <= (question.maxLength() == null ? 2000 : question.maxLength())
                        && value.asText().codePoints().noneMatch(c -> Character.isISOControl(c)
                            && (question.type() == Field.TEXT || (c != 10 && c != 13 && c != 9)));
                case NUMBER -> value.isIntegralNumber() && value.canConvertToInt()
                        && (!commit || (question.min() == null || value.intValue() >= question.min())
                        && (question.max() == null || value.intValue() <= question.max()));
                case SINGLE_CHOICE, DROPDOWN -> value.isTextual() && question.options().contains(value.asText());
                case MULTIPLE_CHOICE -> {
                    var choices = new HashSet<String>();
                    boolean accepted = value.isArray() && value.size() <= question.options().size();
                    if (accepted) {
                        for (JsonNode choice : value) {
                            if (!choice.isTextual() || !question.options().contains(choice.asText()) || !choices.add(choice.asText())) {
                                accepted = false;
                                break;
                            }
                        }
                    }
                    yield accepted;
                }
            };
            if (!valid) throw StudyError.invalid("Bitte prüfen Sie Ihre Eingaben.");
            if (step.type() == Type.PARTICIPANT_IDENTIFICATION) {
                String name = value.asText().strip();
                if (commit && !name.matches("[\\p{L}\\p{M}][\\p{L}\\p{M} .’'\\p{Pd}]*")) {
                    throw StudyError.invalid("Bitte geben Sie einen gültigen Vor- und Nachnamen ein.");
                }
                if (commit) value = TextNode.valueOf(name);
            }
            normalized.put(question.id(), value);
        }
        return normalized;
    }

    static String identifier(String first, String last, long number) {
        return namePart(first) + "_" + namePart(last) + "#" + number;
    }

    private static String namePart(String name) {
        return Normalizer.normalize(name, Normalizer.Form.NFKD).replaceAll("\\p{M}+", "")
                .replaceAll("[^\\p{L}\\p{N}-]+", "_").replaceAll("^_+|_+$", "");
    }
}
