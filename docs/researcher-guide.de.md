# Leitfaden für die Studienleitung

## Einrichtung auf dem Studienrechner

Starten Sie Docker Desktop mit Linux-Containern. Legen Sie die MP4-Dateien nach der [Videoliste](video-list.md) direkt in `videos` ab. Öffnen Sie PowerShell im Projektordner und starten Sie die Anwendungen. [Docker Desktop unter Windows installieren](https://docs.docker.com/desktop/setup/install/windows-install/)

```powershell
docker compose up -d
```

Die Teilnehmeranwendung läuft auf Port 18080. Melden Sie sich in der Studienleitung auf Port 18081 mit `Oktopus!` an. Docker legt die Datenbank beim ersten Start an. Für optionale Einstellungen wie andere Ports können Sie eine lokale `.env` anhand von `.env.example` anlegen. [Teilnehmeranwendung](http://127.0.0.1:18080) · [Studienleitung](http://127.0.0.1:18081)

Mit `docker compose down` beenden Sie den Betrieb und behalten das Datenbank-Volume. Manuelles Löschen von Volumes, pauschale Docker-Aufräumbefehle, ein Docker-Desktop-Reset und ein Festplattenausfall können die Forschungskopie gefährden. Bewahren Sie geprüfte Sicherungen auf einem getrennten, geschützten Datenträger auf.

## Fragebogen, Dateien und Freigabe

- Der freigegebene Hintergrundfragebogen steht in `study-content/questionnaire.json`. Erhöhen Sie bei Änderungen die Versionsnummer und setzen Sie `finalized` nach erneuter Prüfung auf `true`.
- Ändern Sie den Fallablauf in `study-content/workflow.json` bei fachlichem Bedarf. Erhöhen Sie die Version. Bei einem neuen Fragebogen mit geänderter ID aktualisieren Sie auch den Verweis im Ablaufschritt.
- Legen Sie die zwei Übungsvideos und die 87 nummerierten Studienvideos in `videos` ab. Verwenden Sie `example-1.mp4`, `example-2.mp4` und beispielsweise `study-guten-Morgen-2.mp4`. Der letzte Zahlenblock ist die Gebärdennummer. Bindestriche innerhalb der Bedeutung werden als Leerzeichen gelesen. Für eine abweichende Datei oder eine wörtliche Schreibweise verwenden Sie `overrides` in einer lokalen Kopie namens `study-content/private-video-manifest.json`. Diese Datei hat Vorrang.
- Legen Sie für die Einführung von Gruppe 1 die sechs Erklärungsvideos als `explanation-7.mp4` bis `explanation-12.mp4` in `videos` ab. In der vollständigen PowerPoint-Datei entsprechen sie `ppt/media/media1.mp4` bis `ppt/media/media6.mp4`. Die Einführung von Gruppe 2 verwendet die mitgelieferten Abbildungen. Die Datei `development.mp4` dient in Probeläufen als Ersatz für fehlende Videos.
- Speichern Sie nur MP4-Dateien im Videoordner und entfernen Sie Filmmetadaten, Kapitel, Untertitelspuren, sichtbare Dateinamen und eingeblendete Bedeutungen aus den eigentlichen Studienvideos. Die Studienanwendung prüft H.264, optionales AAC-Audio und eine begrenzte Menge technischer Metadaten.
- Öffnen Sie **Einstellungen** und wählen Sie **Studienkonfiguration prüfen**. Beheben Sie fehlende und doppelte Video-IDs sowie ungültige Dateien. Wechseln Sie danach ausdrücklich in den Studienmodus.

Eine kompatible Kopie kann mit FFmpeg erzeugt werden. Arbeiten Sie außerhalb von `videos`, prüfen Sie Bild und Ton, und verschieben Sie erst die fertige Datei in den Videoordner.

```powershell
ffmpeg -i "eingabe.mov" -map 0:v:0 -map "0:a:0?" -map_metadata -1 -map_chapters -1 -c:v libx264 -pix_fmt yuv420p -c:a aac -movflags +faststart "study-guten-Morgen-2.mp4"
```

## Termin durchführen

1. Legen Sie die unterschriebene Einverständniserklärung und den getrennten Ablauf für das Auszahlungsformular nach den Vorgaben der Universität bereit.
2. Erstellen Sie eine Datenbanksicherung. Prüfen Sie in der Studienleitung den Modus und die Videos.
3. Verwenden Sie für externe Termine die sichere Cookie-Konfiguration. Setzen Sie `SECURE_STUDY_COOKIE=true` in `.env` und übernehmen Sie die Änderung mit `docker compose up -d`.
4. Installieren Sie ngrok auf dem Studienrechner und richten Sie Ihre Anmeldung in ngrok ein. Starten Sie den Tunnel ausschließlich am Port der Teilnehmeranwendung und deaktivieren Sie die lokale HTTP-Inspektion. [ngrok unter Windows installieren](https://ngrok.com/download/windows?tab=download) · [ngrok-CLI](https://ngrok.com/docs/gateway/agent/cli#ngrok-http)

   ```powershell
   ngrok http http://127.0.0.1:18080 --inspect=false
   ```

5. Öffnen Sie **Übersicht → Neue Studie starten**. Geben Sie die Teilnehmer-ID ein, wählen Sie **Gruppe 1** oder **Gruppe 2** und klicken Sie auf **Code erstellen**. Für die ID sind bis zu 64 Zeichen aus A–Z, a–z, 0–9, Bindestrich und Unterstrich erlaubt. Das erste Zeichen muss ein Buchstabe oder eine Ziffer sein. Kopieren Sie den sechsstelligen Teilnahme-Code und geben Sie ihn zusammen mit der HTTPS-Adresse an die eingeladene Person weiter. Der Code ist ab Erstellung drei Stunden gültig und kann einmal verwendet werden. Wenn Sie für dieselbe ID vor der Verwendung einen neuen Code erstellen, verfällt der vorherige.
6. Die Person gibt den Code auf Seite 2 ein und aktiviert die Sitzung mit **Weiter** auf Seite 3. Ab diesem Zeitpunkt hat sie drei Stunden Zeit. Wenn die Verbindung unterbrochen ist, kann sie die Adresse im selben Browserprofil erneut öffnen. Beobachten Sie die Sitzung unter **Übersicht**. Nach Ablauf bleiben die gespeicherten Daten in der Verwaltung verfügbar.
7. Prüfen Sie den Abschluss und die Gruppenzuordnung. Die Gruppe steht in der Sitzungsansicht, im PDF und in der Spalte `group_id` der CSV-Dateien. Exportieren Sie bei Bedarf die Berichte und sichern Sie die Datenbank erneut. Beenden Sie ngrok nach dem Termin.

Wenn beim Speichern eine Verbindungsmeldung erscheint, soll die Person die Seite geöffnet lassen und `Weiter` erneut wählen. Wenn das Video beim Laden scheitert, verwendet **Erneut versuchen** denselben Schritt. Bei großen Dateien oder schwächeren Geräten können Sie für den nächsten Termin `MEDIA_MODE=stream` in `.env` setzen und die Einstellung mit `docker compose up -d` übernehmen. Wird ein konfiguriertes Video während der Sitzung ersetzt, benötigt die Sitzung die ursprüngliche Datei mit identischem Inhalt. Die Studienleitung kann eine laufende Sitzung nach Bestätigung abbrechen.

## Probelauf und Antwortkorrektur

Das Computersymbol öffnet die Studienkonsole im Entwicklungs- und Studienmodus. Nach der Aktivierung gelangen Sie mit `jump 20` zu Schritt 20 der gewählten Versuchsbedingung. Die Fortschrittsanzeige nennt die Gesamtzahl. Mit `reset` oder `jump 1` gelangen Sie zurück zur Startseite. Eine laufende Sitzung wird dabei abgebrochen und bleibt im Sitzungsverlauf erhalten.

**Zurück** öffnet einmal den unmittelbar vorherigen Schritt. **Weiter** speichert eine eventuelle Korrektur und führt zum ursprünglichen Schritt mit dessen Eingaben zurück. Sobald Sie einen weiteren Schritt erreichen, steht die Korrekturmöglichkeit wieder zur Verfügung. Videos starten automatisch einmal. **Video neu starten** spielt die Aufnahme erneut ab.

## Exporte, Sicherung und Wiederherstellung

Die Sitzungsdetails bieten PDF und CSV mit der zugewiesenen Teilnehmer-ID und Gruppe. **Sitzungen** bietet gemeinsame CSV-Dateien für experimentelle Antworten, Fragebögen und Ereignisse. Der Export der experimentellen Antworten enthält die Teilnehmer-ID, Gruppen-ID, Gebärdennummer, Bedeutung und Antwort. Bei Sitzungen aus der Zeit vor der Gruppenzuordnung bleibt die Gruppen-ID leer. Ältere Sitzungen aus dem Namensverfahren erscheinen unter `legacy-` mit der bisherigen Sitzungsnummer. **CSV für deutsches Excel** verwendet Semikolon und UTF-8-BOM.

```powershell
.\scripts\backup.ps1
.\scripts\restore.ps1 -Dump ".\backups\DATEI.dump" -Database "hamburg_study_restored"
```

Nutzen Sie PowerShell 7 für die Skripte oder die Bash-Varianten. Die Wiederherstellung erzeugt eine neue Datenbank im PostgreSQL-Container. Ein vorhandener Datenbankname führt zum Abbruch. Prüfen Sie die wiederhergestellte Datenbank zunächst in einem getrennten Testbetrieb. Um anschließend die Anwendung auf die geprüfte Datenbank umzuschalten, setzen Sie `STUDY_DB_NAME` in `.env` auf deren Namen und führen Sie `docker compose up -d` aus. Die bisherige Datenbank bleibt vorhanden. Der Zeitstempel im Einstellungsbereich zeigt die jüngste lokale Sicherungsdatei.

**Sitzung löschen** entfernt nach Texteingabe die Sitzung, zugehörige Antworten und Ereignisse aus der aktuellen Datenbank. Das Löschen früherer Exporte und Sicherungen erfolgt gemäß dem bestätigten Aufbewahrungs- und Löschkonzept.

## Zugriff und Datenschutz

Die Teilnehmerseite allein wird per Tunnel erreichbar. Die Studienleitung mit dem festen Passwort bleibt an den lokalen Rechner gebunden. ngrok wirkt als externer Netzwerkvermittler. Die Dateien werden über sitzungsgebundene URLs ausgeliefert. Der Videoplayer unterdrückt das Browser-Kontextmenü und blendet verfügbare Download-Schaltflächen aus. Im Browser übertragene Videos können von Personen mit Zugriff weiterhin aufgezeichnet oder gespeichert werden. Die lokale Installation ersetzt keine erforderliche Freigabe für Datenschutz oder Medienrechte. Bestätigen Sie mit der Universität die erforderlichen Genehmigungen sowie die Aufbewahrung, Weitergabe und Löschung von Forschungsdaten.
