# University of Hamburg Research Study Platform

Local research software for the sign interpretation study **Wahrnehmung und Interpretation von Gebärden**. The participant and researcher applications are independent German-language Angular apps. A Java 21 Spring Boot service owns workflow progression, media authorization, PostgreSQL persistence, live updates and exports.

## Run locally

1. Start Docker Desktop with Linux containers. Put your MP4 files directly in `videos/` using the [video checklist](docs/video-list.md).
2. From the repository folder, run:

   ```powershell
   docker compose up -d
   ```

3. Open the [participant app](http://127.0.0.1:18080) or the [control panel](http://127.0.0.1:18081). Sign in to the control panel with `Oktopus!`.

Docker Compose builds the apps and creates the PostgreSQL volume on first startup. Use [the environment template](.env.example) for optional settings such as a participant access code. For a live study, review the [German researcher guide](docs/researcher-guide.de.md).

Use `docker compose down` to stop the apps and keep the database volume.

## Guides

- [Researcher guide in German](docs/researcher-guide.de.md)
- [PowerPoint slide mapping and source discrepancies](docs/slide-mapping.md)
- [Architecture, API, configuration and export schemas](docs/developer.md)
- [Implementation plan](docs/implementation.md)
- [Verification and test commands](docs/verification.md)
- [Video directory](videos/README.md)
