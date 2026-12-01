package ccsuite.cgwebproxy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import com.fasterxml.jackson.databind.node.ObjectNode;

import static ccsuite.cgwebproxy.Tab.M;

/**
 * One ChatGPT account: its 3-letter code (the same codes as ccacc), the email, the two next-auth session-token cookie chunks (about 5 KB, 89 days) and a
 * device id. Custody: one file per account in ~/ccsuite/cgwebproxy/accounts.
 */
public class Session {
    static final String PREFIX = "__Secure-next-auth.session-token";
    final Path file;
    final Map<String, String> cookies = new LinkedHashMap<>();
    String code, email, plan, deviceId = UUID.randomUUID().toString();

    Session(Path file) { this.file = file; }

    public static Path dir() { return Path.of(System.getProperty("user.home"), "ccsuite", "cgwebproxy", "accounts"); }

    public static List<String> codes() throws IOException {
        if (!Files.isDirectory(dir())) return List.of();
        try (Stream<Path> s = Files.list(dir())) { return s.map(p -> p.getFileName().toString()).filter(n -> n.endsWith(".json")).map(n -> n.substring(0, n.length() - 5)).sorted().toList(); }
    }

    static String normalize(String code) {
        if (code == null || !code.matches("[A-Za-z0-9@]{2,3}")) throw new IllegalArgumentException("account code must be 2-3 characters, the same short code as in ccacc, e.g. ABC or XY2 (got " + code + ")");
        return code;
    }

    public static Session create(String code) { var c = normalize(code); var s = new Session(dir().resolve(c + ".json")); s.code = c; return s; }

    /** The account with this code, or the only one when code is null. */
    public static Session load(String code) throws IOException {
        var codes = codes();
        var c = code != null ? codes.stream().filter(x -> x.equalsIgnoreCase(normalize(code))).findFirst().orElse(normalize(code)) : codes.size() == 1 ? codes.get(0) : null;
        if (c == null) throw new IOException(codes.isEmpty() ? "no account saved - run: cgw login --code XXX" : "several accounts (" + String.join(" ", codes) + ") - pass --code");
        var f = dir().resolve(c + ".json");
        if (!Files.exists(f)) throw new IOException("no account " + c + " - run: cgw login --code " + c);
        var s = new Session(f);
        var j = M.readTree(Files.readString(f));
        j.path("cookies").fields().forEachRemaining(e -> s.cookies.put(e.getKey(), e.getValue().asText()));
        s.code = c;
        s.email = j.path("email").asText(null);
        s.plan = j.path("plan").asText(null);
        s.deviceId = j.path("deviceId").asText(s.deviceId);
        return s;
    }

    public synchronized void save() throws IOException {
        var j = M.createObjectNode().put("code", code).put("email", email).put("plan", plan).put("deviceId", deviceId);
        ObjectNode c = j.putObject("cookies");
        cookies.forEach(c::put);
        Files.createDirectories(file.getParent());
        Files.writeString(file, M.writerWithDefaultPrettyPrinter().writeValueAsString(j));
    }

    public synchronized String header() {
        var sb = new StringBuilder();
        cookies.forEach((k, v) -> sb.append(sb.isEmpty() ? "" : "; ").append(k).append('=').append(v));
        return sb.toString();
    }

    /** next-auth re-issues the chunks on a session call; keep the new values so the 89 days keep rolling. */
    public synchronized void absorb(String rawHeaders) throws IOException {
        var changed = false;
        for (var line : rawHeaders.split("\r?\n")) {
            if (!line.regionMatches(true, 0, "set-cookie:", 0, 11)) continue;
            var kv = line.substring(11).trim().split(";", 2)[0];
            var eq = kv.indexOf('=');
            if (eq < 0 || !kv.startsWith(PREFIX)) continue;
            var name = kv.substring(0, eq);
            if (!kv.substring(eq + 1).equals(cookies.get(name))) { cookies.put(name, kv.substring(eq + 1)); changed = true; }
        }
        if (changed && email != null) save();
    }

    public String email() { return email; }

    public String code() { return code; }

    @Override public String toString() { return code + " " + email; }
}
