package de.uni_hamburg.study;

import static de.uni_hamburg.study.Protocol.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class ProtocolTest {
    @Test
    void infersUnicodeMeaningAndFinalNumber() {
        var parsed = VideoCatalog.parse("study-sich-über-etwas-freuen-85.mp4");
        assertThat(parsed.key()).isEqualTo("study-85");
        assertThat(parsed.meaning()).isEqualTo("sich über etwas freuen");
        assertThat(parsed.number()).isEqualTo(85);
        assertThatThrownBy(() -> VideoCatalog.parse("../study-Haus-1.mp4")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> VideoCatalog.parse("study-Haus-01.mov")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void normalizesIdentifierAndPreservesUnicodeInTheSubmittedName() {
        var step = new Step("identify", Type.PARTICIPANT_IDENTIFICATION, "Name", null, null, null, null, null,
                null, null, null, null, List.of(new Question("first", "Name", Field.TEXT, true, null, null, 100, null)), null);
        var answer = Answers.validate(step, Map.of("first", TextNode.valueOf("  Élodie-Łucja ")), true);
        assertThat(answer.get("first").asText()).isEqualTo("Élodie-Łucja");
        assertThat(Answers.identifier("Élodie-Łucja", "von Müller", 3)).isEqualTo("Elodie-Łucja_von_Muller#3");
        assertThatThrownBy(() -> Answers.validate(step, Map.of("first", TextNode.valueOf(" ")), true)).isInstanceOf(StudyError.class);
    }

    @Test
    void validatesMultipleChoicesAndNumericBounds() {
        var step = new Step("demographics", Type.QUESTIONNAIRE, "Fragebogen", null, null, null, null, null, null,
                null, null, null, List.of(new Question("number", "Zahl", Field.NUMBER, true, 18, 130, null, null),
                new Question("choices", "Auswahl", Field.MULTIPLE_CHOICE, false, null, null, null, List.of("A", "B"))), null);
        assertThat(Answers.validate(step, Map.of("number", IntNode.valueOf(40)), true)).hasSize(1);
        assertThat(Answers.validate(step, Map.of("number", IntNode.valueOf(1)), false)).hasSize(1);
        assertThatThrownBy(() -> Answers.validate(step, Map.of("number", IntNode.valueOf(1)), true)).isInstanceOf(StudyError.class);
        var duplicate = new ObjectMapper().createArrayNode().add("A").add("A");
        assertThatThrownBy(() -> Answers.validate(step, Map.of("number", IntNode.valueOf(18), "choices", duplicate), true))
                .isInstanceOf(StudyError.class);
    }

    @Test
    void filtersOnlyTheExplanationItemFromTheStructuredProcedure() {
        var procedure = new Block(BlockKind.STEPS, null, null, List.of("Information", "Einführung", "Übung"), 1);
        var slide = new Slide(List.of(procedure), null, false);

        assertThat(slide.forCondition(false).blocks().getFirst().items()).containsExactly("Information", "Übung");
        assertThat(slide.forCondition(true).blocks().getFirst().items()).containsExactly("Information", "Einführung", "Übung");
        assertThat(procedure.items()).containsExactly("Information", "Einführung", "Übung");
    }

    @Test
    void quotesCsvAndNeutralizesSpreadsheetFormulas() {
        var csv = new Reports.Csv(true);
        csv.row(" =HYPERLINK()", "a;\"ü\"", "line one\nline two", null, "＠formula");
        assertThat(new String(csv.bytes(), java.nio.charset.StandardCharsets.UTF_8))
                .isEqualTo("\ufeff\"' =HYPERLINK()\";\"a;\"\"ü\"\"\";\"line one\nline two\";\"\";\"'＠formula\"\r\n");
    }

    @Test
    void realModeReadinessRequiresFinalQuestionnaireEvenWithCompleteVideos() {
        var options = mock(StudyApplication.Options.class);
        when(options.mediaMode()).thenReturn("stream");
        var inventory = new VideoCatalog.Inventory(88, 88, List.of(), List.of(), false, false, Map.of());
        assertThat(inventory.ready()).isFalse();
        assertThat(new VideoCatalog.Inventory(88, 88, List.of(), List.of(), false, true, Map.of()).ready()).isTrue();
    }
}
