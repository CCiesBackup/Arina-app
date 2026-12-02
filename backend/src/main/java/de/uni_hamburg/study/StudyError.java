package de.uni_hamburg.study;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.*;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;

final class StudyError extends ResponseStatusException {
    StudyError(HttpStatus status, String message) { super(status, message); }
    static StudyError invalid(String message) { return new StudyError(HttpStatus.BAD_REQUEST, message); }
    static StudyError missing() { return new StudyError(HttpStatus.NOT_FOUND, "Der angeforderte Inhalt ist nicht verfügbar."); }
    static StudyError conflict() {
        return new StudyError(HttpStatus.CONFLICT, "Dieser Schritt wurde bereits geändert. Bitte laden Sie den aktuellen Stand.");
    }
}

@RestControllerAdvice
class StudyErrors {
    @ExceptionHandler(StudyError.class)
    ResponseEntity<Map<String, String>> study(StudyError error) {
        return ResponseEntity.status(error.getStatusCode()).body(Map.of("message", error.getReason()));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    ResponseEntity<Map<String, String>> invalid() {
        return study(StudyError.invalid("Die Anfrage enthält ungültige Daten."));
    }

    @ExceptionHandler(DataAccessException.class)
    ResponseEntity<Map<String, String>> database(DataAccessException error, HttpServletRequest request) {
        LoggerFactory.getLogger(StudyErrors.class).warn("Database operation failed: {}", error.getClass().getSimpleName());
        return study(new StudyError(HttpStatus.SERVICE_UNAVAILABLE, "Die Verbindung zur Studie ist unterbrochen. Bitte versuchen Sie es erneut."));
    }
}
