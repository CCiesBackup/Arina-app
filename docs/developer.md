# Developer guide

## Architecture

Only the two unprivileged Nginx services publish loopback ports. The public proxy allows a defined set of participant routes and strips Authorization before proxying. The backend checks the researcher ingress marker and authenticates a role-bearing server-side HttpSession. The single researcher signs in with a fixed backend password. The control panel requires an additional custom same-origin request header for writes, as does the participant application. There is no CORS allowlist for foreign origins. An optional access code, shared with the research participant out of band, gates creation. Media and reports use private/no-store caching. Source assets and fonts are bundled or served locally.

The study backend uses Spring MVC, Spring Security, JPA for session/settings aggregates, and Spring JDBC for immutable JSONB snapshots and append-oriented events and revisions. Flyway manages the schema. Browser session credentials are kept in an HttpOnly SameSite cookie. The browser stores only an in-progress random startup key and a recovery deadline. Tokens in the database are hashed. A per-session opaque media ID is derived from the session secret hash and the asset. The backend verifies the current step, rejects symlinks, and verifies the file hash before handing off a file resource to Spring's byte range support.

A database lock on the settings row linearizes starts and settings updates. The database sequence provides unique numbers. A 256-bit startup nonce makes retries idempotent and binds the server-generated token to the internal UUID. A pessimistic session lock plus a client step revision guards each advance. An older duplicate advance returns current authoritative state. Draft writes use a step-local increasing sequence, while committed answers and transition are saved in one transaction. Raw draft and committed history are stored separately and event IDs are unique. All persisted instants are UTC. The dashboard uses the browser time zone and reports use `REPORT_ZONE`.

```mermaid
stateDiagram-v2
  [*] --> UNINITIALIZED
  UNINITIALIZED --> IN_PROGRESS: identification committed
  IN_PROGRESS --> COMPLETED: completion entered
  UNINITIALIZED --> ABANDONED: researcher ends session
  IN_PROGRESS --> ABANDONED: researcher ends session
  UNINITIALIZED --> EXPIRED: recovery deadline
  IN_PROGRESS --> EXPIRED: recovery deadline
```

## Configuration

- `workflow.json` has a semantic `version` and an ordered `steps` array. The first and last steps are `WELCOME` and `COMPLETION`. Each has a unique ID, type, German title and optional `content` paragraphs and `sourceSlide`. Optional explanations use `condition: "explanationEnabled"`. On an informational step, `explanationOnlyParagraph` is a zero-based paragraph to remove in the control condition. `questionnaireId` references the currently mounted questionnaire. Media steps have a unique `videoId` and Boolean `playback` settings for `autoplay` and `seek`. Playback stops at the end and can be restarted explicitly. `image` refers to a PNG in the protected illustrations directory and requires `imageAlt`.
- A formatted step uses `slide.blocks` in place of `content`. Blocks have a kind (`LEAD`, `TEXT`, `NOTE`, `BULLETS`, or `STEPS`), optional `heading`, and either `text` or `items`. Double asterisks mark bold emphasis. `omitWithoutExplanation` can hide a zero-based list item in the control condition. Strategy slides use `slide.example` as the media caption.
- `questionnaire.json` has `id`, `version`, `finalized` and `questions`. Fields include `id`, `label`, `type`, `required`, and applicable `min`, `max`, `maxLength` or `options`. Types are `TEXT`, `MULTILINE`, `NUMBER` (integer), `SINGLE_CHOICE`, `MULTIPLE_CHOICE` and `DROPDOWN`.
- `video-manifest.json` has a `version`, `developmentFile` and `overrides` map keyed by video slot ID. Each override has `file` and, for study videos, an explicit `meaning`. Normal filename indexing covers the ordinary study and practice slots. Use the ignored `private-video-manifest.json` for answer keys and private overrides. It takes precedence if present.
- Snapshots copy applied step content, question definitions and per-slot meanings, file references and hashes into PostgreSQL. Condition and mode are copied into the session record. An old configuration can still be interpreted after changing the mounted JSON. Keep the matching media files available if an existing session might resume. The database stores metadata only.

## APIs

Participant routes are `/api/study/welcome`, `/api/study/sessions`, `/api/study/session`, nested `advance`, `back`, `jump`, `reset`, `draft-answers`, `events`, `heartbeat`, and current-step media and image routes. Participant errors use German messages and HTTP failure codes, including 409 for conflicting revisions and 410 for expired or abandoned sessions. The private control API under `/api/admin` exposes login/logout, session lists and details, SSE, current settings, configuration validation, and reports. The OpenAPI document is at `/api/admin/api-docs` on the control panel origin after login. SSE sends invalidation signals and keepalives. The UI refreshes data on signals and polls during reconnection.

The back action preserves the current draft and reopens the immediately preceding step once. Submission updates the canonical answer and appends the correction to the revision history, then returns to the saved current draft. The PostgreSQL session row carries the navigation state, including through reloads. The same-origin console accepts jump and reset commands in both modes. A reset ends an active session and clears its browser session. Its historical answers stay in PostgreSQL.

The header uses the university wordmark served by the [Faculty of Humanities website](https://www.gw.uni-hamburg.de/). The same official branding is used in the PDF reports. [University Hamburg logo guidance](https://www.kus.uni-hamburg.de/themen/oeffentlichkeitsarbeit/corporate-design/logo.html)

## Research exports

- `answers.csv` contains one row per expected number per session, including incomplete sessions. Empty answer and timestamp fields indicate a missing submission. Empty `gesture_meaning` indicates a missing configured meaning.
- `participants.csv` contains one row per saved questionnaire field with its questionnaire version, question ID and wording. Sessions without questionnaire answers get one row with empty question fields. Explicit named mode adds given and family names. Multiple selections use a pipe-delimited display value.
- `events.csv` contains event names, step IDs, timestamps and revisions. Answer values live in the canonical answer and revision tables.
- All datasets use UTC ISO timestamps and a stable pseudonym such as `P001` when pseudonymized. The CSV exporter quotes all fields and neutralizes spreadsheet formula prefixes. German Excel mode emits semicolon separation and BOM.
- PDFBox produces A4 reports with an embedded font and repeat table headers. Characters unsupported by the configured PDF font are shown as a replacement square. The database and CSV retain the original text. Pseudonymization removes direct name fields from exports, while free text requires separate review if shared.

## Operational limits

The configuration preserves session order and prevents scientific questions from being skipped. Autoplay starts muted to accommodate browser policies. Platform/browser policies may require manually starting a video. Development may repeat the single supplied clip and must not be used to collect actual research data. The media preflight uses FFprobe for codec and metadata validation. Researchers still need to review visual content, audio and protocol fidelity.

A connection indicator is based on recent activity and heartbeats, independent of lifecycle. During complete connectivity loss a draft remains in the current page until successful synchronization, and closing that page can lose data that never reached the backend. Video protection authorizes delivery and has no DRM. PostgreSQL backups must be verified and handled according to the institutional retention policy.
