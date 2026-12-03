package de.uni_hamburg.study;

import static de.uni_hamburg.study.Protocol.*;

import java.time.Duration;
import java.util.UUID;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/study")
class ParticipantController {
    private static final String COOKIE = "STUDY_SESSION";
    private final SessionService sessions;
    private final StudyApplication.Options options;

    ParticipantController(SessionService sessions, StudyApplication.Options options) {
        this.sessions = sessions;
        this.options = options;
    }

    @GetMapping("/welcome")
    Welcome welcome() { return sessions.welcome(); }

    @PostMapping("/sessions")
    ResponseEntity<State> start(@RequestBody Create request) {
        var started = sessions.create(request);
        var cookie = ResponseCookie.from(COOKIE, started.token()).path("/api/study")
                .httpOnly(true).secure(options.secureCookie()).sameSite("Strict")
                .maxAge(Duration.ofDays(1)).build();
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, cookie.toString()).body(started.state());
    }

    @GetMapping("/session")
    State current(@CookieValue(name = COOKIE, required = false) String token) { return sessions.current(token); }

    @PostMapping("/session/advance")
    State advance(@CookieValue(name = COOKIE, required = false) String token, @RequestBody Change request) {
        return sessions.advance(token, request);
    }

    @PostMapping("/session/access")
    State claim(@CookieValue(name = COOKIE, required = false) String token, @RequestBody AccessCode request) {
        return sessions.claim(token, request);
    }

    @PostMapping("/session/back")
    State back(@CookieValue(name = COOKIE, required = false) String token, @RequestBody Change request) {
        return sessions.back(token, request);
    }

    @PostMapping("/session/jump")
    State jump(@CookieValue(name = COOKIE, required = false) String token, @RequestBody Jump request) {
        return sessions.jump(token, request);
    }

    @PostMapping("/session/reset")
    ResponseEntity<Welcome> reset(@CookieValue(name = COOKIE, required = false) String token) {
        var welcome = sessions.reset(token);
        var cookie = ResponseCookie.from(COOKIE, "").path("/api/study")
                .httpOnly(true).secure(options.secureCookie()).sameSite("Strict").maxAge(Duration.ZERO).build();
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, cookie.toString()).body(welcome);
    }

    @PutMapping("/session/draft-answers")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void draft(@CookieValue(name = COOKIE, required = false) String token, @RequestBody Change request) {
        sessions.draft(token, request);
    }

    @PostMapping("/session/events")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void event(@CookieValue(name = COOKIE, required = false) String token, @RequestBody ClientEvent event) {
        sessions.clientEvent(token, event);
    }

    @PostMapping("/session/heartbeat")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void heartbeat(@CookieValue(name = COOKIE, required = false) String token) { sessions.heartbeat(token); }

    @GetMapping("/media/{opaque}")
    ResponseEntity<Resource> media(@CookieValue(name = COOKIE, required = false) String token, @PathVariable UUID opaque) {
        return ResponseEntity.ok().contentType(MediaType.valueOf("video/mp4")).cacheControl(CacheControl.noStore())
                .body(new FileSystemResource(sessions.video(token, opaque)));
    }

    @GetMapping("/image/{filename}")
    ResponseEntity<Resource> image(@CookieValue(name = COOKIE, required = false) String token, @PathVariable String filename) {
        return ResponseEntity.ok().contentType(MediaType.IMAGE_PNG).cacheControl(CacheControl.noStore())
                .body(new FileSystemResource(sessions.illustration(token, filename)));
    }
}

@RestController
class HealthController {
    private final StudyData data;
    HealthController(StudyData data) { this.data = data; }

    @GetMapping("/internal/health")
    java.util.Map<String, Boolean> health() { return java.util.Map.of("database", data.check() == 1); }
}
