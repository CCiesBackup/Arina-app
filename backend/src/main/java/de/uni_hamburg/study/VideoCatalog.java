package de.uni_hamburg.study;

import static de.uni_hamburg.study.Protocol.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

@Component
class VideoCatalog {
    private static final Pattern FILE = Pattern.compile("(?:(example|explanation)-([1-9][0-9]{0,5})|study-([\\p{L}\\p{M}\\p{N}]+(?:[- ][\\p{L}\\p{M}\\p{N}]+)*)-([1-9][0-9]{0,5}))[.]mp4");
    record Parsed(String key, String kind, int number, String meaning) {}
    record Inventory(int expected, int available, List<String> missing, List<String> errors, boolean placeholders,
                     boolean questionnaireFinalized, Map<String, Asset> assets) {
        boolean ready() { return missing.isEmpty() && errors.isEmpty() && questionnaireFinalized; }
    }
    private final Path directory;
    private final long maxBytes;
    private final ObjectMapper json;

    VideoCatalog(StudyApplication.Options options, ObjectMapper json) {
        directory = options.videoDir().toAbsolutePath().normalize();
        maxBytes = options.maxVideoMb() * 1024L * 1024L;
        this.json = json;
    }

    static boolean validKey(String key) { return key.matches("(study|example|explanation)-[1-9][0-9]{0,5}"); }

    static Parsed parse(String filename) {
        var match = FILE.matcher(filename);
        if (!match.matches()) throw new IllegalArgumentException("Invalid video filename");
        if (match.group(1) != null) {
            return new Parsed(match.group(1) + "-" + match.group(2), match.group(1), Integer.parseInt(match.group(2)), null);
        }
        return new Parsed("study-" + match.group(4), "study", Integer.parseInt(match.group(4)), match.group(3).replace('-', ' '));
    }

    Inventory scan(ContentCatalog.Content content, boolean real) {
        String fallback = content.manifest().developmentFile();
        Set<String> expected = new LinkedHashSet<>();
        content.steps().stream().map(Step::videoId).filter(Objects::nonNull).forEach(expected::add);
        var errors = new ArrayList<String>();
        var missing = new ArrayList<String>();
        var indexed = new HashMap<String, String>();
        var duplicates = new HashSet<String>();
        var files = new HashMap<String, String>();
        Map<String, Protocol.Override> overrides = content.manifest().overrides();
        overrides.forEach((key, override) -> {
            if (override == null || !safeName(override.file()) || fallback.equals(override.file())
                    || (key.startsWith("study-") && (override.meaning() == null || override.meaning().isBlank()
                    || override.meaning().length() > 300 || override.meaning().codePoints().anyMatch(Character::isISOControl)))) {
                errors.add("Ungültiger Manifesteintrag: " + key);
                return;
            }
            if (files.putIfAbsent(override.file(), key) != null) errors.add("Doppelte Manifestdatei: " + override.file());
        });
        String fallbackDigest = null;
        try (var entries = Files.list(directory)) {
            for (Path entry : entries.sorted().toList()) {
                if (Files.isDirectory(entry, LinkOption.NOFOLLOW_LINKS)) continue;
                String name = entry.getFileName().toString();
                if (name.equals("README.md") || name.equals(".gitkeep")) continue;
                if (name.equals(fallback)) {
                    fallbackDigest = fileDigest(checkedFile(name));
                    continue;
                }
                try {
                    String key = files.containsKey(name) ? files.get(name) : parse(name).key();
                    if (!expected.contains(key)) { errors.add("Unerwartetes Video: " + name); continue; }
                    if (indexed.putIfAbsent(key, name) != null) {
                        duplicates.add(key);
                        errors.add("Doppelte Video-ID: " + key);
                    }
                } catch (IllegalArgumentException error) {
                    errors.add("Ungültiger Videodateiname: " + name);
                }
            }
        } catch (IOException error) {
            errors.add("Der Videoordner oder das Entwicklungsvideo kann nicht gelesen werden.");
        }
        var assets = new LinkedHashMap<String, Asset>();
        int available = 0;
        for (String key : expected) {
            String[] parts = key.split("-");
            String filename = duplicates.contains(key) ? null : indexed.get(key);
            Protocol.Override override = overrides.get(key);
            if (override != null && !Objects.equals(filename, override.file())) filename = null;
            boolean placeholder = false;
            String digest = null;
            String meaning = null;
            long size = 0;
            if (filename != null) {
                try {
                    Path path = checkedFile(filename);
                    size = Files.size(path);
                    digest = fileDigest(path);
                    boolean reusesDevelopment = Objects.equals(digest, fallbackDigest);
                    if (real && (reusesDevelopment && !key.startsWith("explanation-")
                            || !browserCompatible(path))) {
                        throw new IOException("Video failed preflight");
                    }
                    meaning = override == null ? parse(filename).meaning() : override.meaning();
                    available++;
                } catch (IOException | IllegalArgumentException error) {
                    errors.add("Video konnte nicht validiert werden: " + key);
                    filename = null;
                    digest = null;
                    size = 0;
                }
            }
            if (filename == null) {
                missing.add(key);
                if (!real && fallbackDigest != null) {
                    filename = fallback;
                    digest = fallbackDigest;
                    placeholder = true;
                    try { size = Files.size(checkedFile(fallback)); }
                    catch (IOException error) { filename = null; digest = null; }
                }
            }
            UUID opaque = UUID.nameUUIDFromBytes((key + ":" + Objects.toString(digest, "")).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            // IDs must not be derivable from a filename or its meaning. Each session snapshot replaces these IDs.
            assets.put(key, new Asset(opaque, key, Integer.parseInt(parts[1]), parts[0], meaning, filename, size, digest, placeholder));
        }
        return new Inventory(expected.size(), available, List.copyOf(missing), List.copyOf(errors),
                assets.values().stream().anyMatch(Asset::placeholder), content.questionnaire().finalized(), assets);
    }

    Path resolve(Asset asset) {
        try {
            Path path = checkedFile(asset.file());
            if (!fileDigest(path).equals(asset.digest())) throw new IOException("File changed");
            return path;
        } catch (IOException error) {
            throw new StudyError(HttpStatus.SERVICE_UNAVAILABLE, "Das Video ist vorübergehend nicht verfügbar.");
        }
    }

    private Path checkedFile(String name) throws IOException {
        if (!safeName(name)) throw new IOException("Invalid media reference");
        Path path = directory.resolve(name);
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Missing media");
        long size = Files.size(path);
        if (size < 24 || size > maxBytes) throw new IOException("Invalid media size");
        try (var stream = Files.newInputStream(path)) {
            if (!Arrays.equals(stream.readNBytes(8), 4, 8, new byte[]{'f','t','y','p'}, 0, 4)) {
                throw new IOException("Not an MP4 container");
            }
        }
        return path;
    }

    private boolean browserCompatible(Path path) {
        try {
            Process process = new ProcessBuilder("ffprobe", "-v", "error", "-show_entries",
                    "stream=codec_type,codec_name:stream_tags:format_tags", "-of", "json", path.toString())
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start();
            var read = java.util.concurrent.CompletableFuture.supplyAsync(() -> {
                try (var stdout = process.getInputStream()) { return stdout.readNBytes(65_536); }
                catch (IOException error) { return new byte[0]; }
            });
            if (!process.waitFor(5, TimeUnit.SECONDS)) { process.destroyForcibly(); return false; }
            if (process.exitValue() != 0) return false;
            JsonNode result = json.readTree(read.get(1, TimeUnit.SECONDS));
            if (!safeTags(result.path("format").path("tags"), Set.of("major_brand", "minor_version", "compatible_brands", "encoder"))) return false;
            int videoCount = 0;
            int audioCount = 0;
            for (JsonNode stream : result.path("streams")) {
                if (!safeTags(stream.path("tags"), Set.of("language", "handler_name", "vendor_id", "encoder"))) return false;
                switch (stream.path("codec_type").asText()) {
                    case "video" -> { if (!stream.path("codec_name").asText().equals("h264")) return false; videoCount++; }
                    case "audio" -> { if (!stream.path("codec_name").asText().equals("aac")) return false; audioCount++; }
                    default -> { return false; }
                }
            }
            return videoCount == 1 && audioCount <= 1;
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            return false;
        } catch (IOException | java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException error) {
            return false;
        }
    }

    private static boolean safeTags(JsonNode tags, Set<String> allowed) {
        var entries = tags.properties().iterator();
        while (entries.hasNext()) {
            var field = entries.next();
            String value = field.getValue().asText();
            if (!allowed.contains(field.getKey())) return false;
            boolean valid = switch (field.getKey()) {
                case "encoder" -> value.matches("Lav[cf][0-9. ]*(libx264|aac)?");
                case "handler_name" -> Set.of("VideoHandler", "SoundHandler").contains(value);
                case "vendor_id" -> value.equals("[0][0][0][0]");
                case "language" -> value.matches("[a-z]{3}");
                case "major_brand", "minor_version", "compatible_brands" -> value.matches("[a-zA-Z0-9 .]{1,40}");
                default -> false;
            };
            if (!valid) return false;
        }
        return true;
    }

    private static boolean safeName(String name) {
        return name != null && name.length() <= 220 && !name.startsWith(".")
                && name.matches("[\\p{L}\\p{M}\\p{N} _.-]+[.]mp4") && !name.contains("..");
    }

    static String fileDigest(Path path) throws IOException {
        MessageDigest digest = digest();
        try (var stream = new DigestInputStream(Files.newInputStream(path), digest)) {
            stream.transferTo(java.io.OutputStream.nullOutputStream());
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    static String hash(String value) {
        return HexFormat.of().formatHex(digest().digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }

    private static MessageDigest digest() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException error) { throw new IllegalStateException(error); }
    }
}
