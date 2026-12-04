# Verification

## Prerequisites and commands

Use Java 21, Maven, Node 22.12 or newer within the 22.x line, and Docker Desktop with Linux containers. In the following commands, keep the test database volume separate from the study database.

1. Start an isolated end-to-end stack on different ports. Compose creates a separate volume for this project.

   ```powershell
   $env:PARTICIPANT_PORT = '18082'
   $env:CONTROL_PORT = '18083'
   docker compose -p hamburg-study-test up -d --build
   ```

2. Run the backend suites from the repository root. Testcontainers creates an independent PostgreSQL database for integration tests.

   ```powershell
   mvn -f backend/pom.xml -Dtest=ProtocolTest test
   mvn -f backend/pom.xml test
   ```

3. Build and test the frontend workspace. Install a supported Playwright browser or use an available Edge with `E2E_BROWSER_CHANNEL=msedge`.

   ```powershell
   cd frontend
   npm ci
   npm run build -- study-app
   npm run build -- control-panel
   npm test -- study-app
   npm test -- control-panel
   npx playwright install chromium
   $env:E2E_STUDY_URL = 'http://127.0.0.1:18082'
   $env:E2E_ADMIN_URL = 'http://127.0.0.1:18083'
   npm run e2e
   ```

4. Check interruption recovery against the isolated stack. Create a test session, advance, restart the backend and participant services, then reload the same browser profile. Confirm the current step and answers. Run the backup script and restore that dump into a new database name. Compare session, answer and event totals in both databases. Repeat with the Bash scripts if study operations will use those versions.

## Verified locally on Windows

- All four Compose services started. The participant and researcher proxies published separate loopback ports. PostgreSQL and the backend had no host ports.
- Passed 16 Java unit and PostgreSQL integration tests, both Angular suites, and all nine Playwright scenarios on Edge. Checked the participant and researcher headers at 320px and 1280px.
- Restarted the backend and participant proxy and recovered the existing session at the questionnaire with a saved draft. The PowerShell backup and restore run reproduced the session, answer, and event totals in a fresh database.
- Checked participant IDs in PDF output and in individual and combined CSV output using synthetic data. Checked all PowerShell and Bash scripts for syntax. The PowerShell backup and restore scripts were exercised against PostgreSQL.

## Coverage

- JUnit covers Unicode responses, question types and spreadsheet-safe CSV. Testcontainers covers schema migration, concurrent starts and claims, activation, both expiry windows, retries, older snapshots, report generation, condition snapshots, draft ordering, media authorization and byte ranges, authenticated SSE, single-step correction, and console commands in both modes.
- Angular tests render a recovered form, check disabled duplicate submission, preserve the current response during a failed request, and test the researcher’s search, filters and sorting.
- Playwright checks group selection, code generation and copying in the control panel, the six-digit entry and activation screens, and the expired-access page. It checks each group's introduction, submits the final questionnaire, traverses all 87 experimental trials in both groups, verifies group assignments in reports, tests mobile restoration and a dropped response after a database commit, checks the public proxy boundary and required confirmation for study mode, and retries video without incrementing the revision. It monitors live updates with the polling fallback and checks rehearsal commands, answer correction, and single-play video.
- The 87-trial PDF test verifies the participant ID, long German responses and repeated headers.

A live ngrok endpoint needs an authenticated agent and the approved study materials for a real appointment. Local test data and the supplied development video are for rehearsal. See the [German guide](researcher-guide.de.md).
