package de.uni_hamburg.study;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.*;
import java.util.Set;
import org.springframework.context.annotation.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration
class Security {
    @Bean
    HttpSessionSecurityContextRepository contexts() { return new HttpSessionSecurityContextRepository(); }

    @Bean
    SecurityFilterChain filters(HttpSecurity http, HttpSessionSecurityContextRepository contexts) throws Exception {
        return http
                .csrf(csrf -> csrf.disable())
                .securityContext(context -> context.securityContextRepository(contexts))
                .requestCache(cache -> cache.disable())
                .logout(logout -> logout.disable())
                .exceptionHandling(errors -> errors.authenticationEntryPoint((req, res, ex) -> res.setStatus(401)))
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(DispatcherType.ASYNC, DispatcherType.ERROR).permitAll()
                        .requestMatchers("/api/admin/login", "/api/study/**", "/internal/health").permitAll()
                        .requestMatchers("/api/admin/**", "/api-docs/**").hasRole("RESEARCHER")
                        .anyRequest().denyAll())
                .addFilterBefore(new OncePerRequestFilter() {
                    @Override
                    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                                    jakarta.servlet.FilterChain chain)
                            throws java.io.IOException, jakarta.servlet.ServletException {
                        String path = request.getRequestURI().substring(request.getContextPath().length());
                        if (path.startsWith("/api/")) response.setHeader("Cache-Control", "no-store");
                        boolean wrongProxy = (path.startsWith("/api/admin/") || path.startsWith("/api-docs"))
                                && !"researcher".equals(request.getHeader("X-Study-Proxy"));
                        if (wrongProxy) { response.setStatus(404); return; }
                        // A cross-origin browser cannot send this header without a successful CORS preflight.
                        boolean mutating = Set.of("POST", "PUT", "PATCH", "DELETE").contains(request.getMethod());
                        if (mutating && (!"1".equals(request.getHeader("X-Study-Request"))
                                || "cross-site".equals(request.getHeader("Sec-Fetch-Site")))) {
                            response.setStatus(403);
                            return;
                        }
                        chain.doFilter(request, response);
                    }
                }, AuthorizationFilter.class)
                .build();
    }
}

@RestController
@RequestMapping("/api/admin")
class ResearcherLogin {
    record Credentials(String password) {}
    private final BCryptPasswordEncoder bcrypt = new BCryptPasswordEncoder(12);
    private final String encodedPassword = bcrypt.encode("Oktopus!");
    private final HttpSessionSecurityContextRepository contexts;

    ResearcherLogin(HttpSessionSecurityContextRepository contexts) {
        this.contexts = contexts;
    }

    @PostMapping("/login")
    void login(@RequestBody Credentials credentials, HttpServletRequest request, HttpServletResponse response) {
        String password = credentials.password();
        if (password == null || password.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72
                || !bcrypt.matches(password, encodedPassword)) {
            throw new StudyError(org.springframework.http.HttpStatus.UNAUTHORIZED, "Das Passwort ist ungültig.");
        }
        var previous = request.getSession(false);
        if (previous != null) previous.invalidate();
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated("researcher", null,
                AuthorityUtils.createAuthorityList("ROLE_RESEARCHER")));
        SecurityContextHolder.setContext(context);
        contexts.saveContext(context, request, response);
    }

    @PostMapping("/logout")
    void logout(HttpServletRequest request, HttpServletResponse response) {
        var session = request.getSession(false);
        if (session != null) session.invalidate();
        SecurityContextHolder.clearContext();
        response.addHeader("Set-Cookie", "RESEARCHER=; Path=/api/admin; Max-Age=0; HttpOnly; SameSite=Strict");
    }
}
