package ccsuite.cgwebproxy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;

import cdpai.curlimpersonate.Http;
import cdpai.curlimpersonate.Reply;

import static ccsuite.cgwebproxy.Tab.M;

/** chatgpt.com over libcurl-impersonate with the session cookies and a bearer token. No browser. */
public class Web {
    static final String ORIGIN = "https://chatgpt.com";
    static final List<String> FETCH = List.of("Accept: */*", "Accept-Language: en-US,en;q=0.9", "Referer: " + ORIGIN + "/", "OAI-Language: en-US",
        "Sec-Fetch-Dest: empty", "Sec-Fetch-Mode: cors", "Sec-Fetch-Site: same-origin", "Cache-Control:", "Upgrade-Insecure-Requests:", "Sec-Fetch-User:");

    final Http http;
    final Session session;
    String bearer;
    long bearerAt;

    public Web(Session session, String profile) { this.session = session; this.http = new Http(profile, 180); }

    synchronized String bearer() throws IOException {
        if (bearer == null || System.currentTimeMillis() - bearerAt > 240_000) {
            try {
                var r = retry(() -> http.get(ORIGIN + "/api/auth/session", FETCH, session.header()));
                session.absorb(r.getHeaders());
                var j = r.getStatus() == 200 ? M.readTree(r.getBody()) : null;
                bearer = j == null ? null : j.path("accessToken").asText(null);
                if (bearer == null || bearer.isEmpty()) throw new IOException("session " + session.code + " expired or rejected (HTTP " + r.getStatus() + ") - run: cgw login --code " + session.code);
                session.email = j.path("user").path("email").asText(session.email);
                session.plan = j.path("account").path("planType").asText(session.plan);
                bearerAt = System.currentTimeMillis();
            } catch (IOException e) { throw e; } catch (Exception e) { throw new IOException("session call failed: " + e.getMessage(), e); }
        }
        return bearer;
    }

    List<String> headers(String... extra) throws IOException {
        var h = new ArrayList<>(FETCH);
        h.addAll(List.of("Authorization: Bearer " + bearer(), "oai-device-id: " + session.deviceId, "oai-did: " + session.deviceId, "Content-Type: application/json"));
        h.addAll(List.of(extra));
        return h;
    }

    public Reply send(String method, String path, Object body, String... extra) throws IOException {
        try {
            var bytes = body == null ? null : (body instanceof byte[] b ? b : M.writeValueAsBytes(body));
            var r = retry(() -> http.request(method, ORIGIN + "/backend-api" + path, headers(extra), session.header(), bytes));
            if (r.getStatus() >= 400) throw new IOException(method + " " + path.split("[?]")[0] + " -> HTTP " + r.getStatus() + " " + r.getBody().substring(0, Math.min(200, r.getBody().length())).replace('\n', ' '));
            return r;
        } catch (IOException e) { throw e; } catch (Exception e) { throw new IOException(method + " " + path + ": " + e.getMessage(), e); }
    }

    public JsonNode json(String method, String path, Object body, String... extra) throws IOException { return M.readTree(send(method, path, body, extra).getBody()); }

    /** Bytes of an absolute URL (the signed estuary link), with auth; or a plain PUT target when `auth` is false. */
    public byte[] bytes(String method, String url, List<String> extra, byte[] body, boolean auth) throws IOException {
        try {
            var h = new ArrayList<String>();
            if (auth) h.addAll(headers()); else h.addAll(List.of("Accept: */*", "Cache-Control:", "Upgrade-Insecure-Requests:", "Sec-Fetch-User:"));
            h.addAll(extra);
            var x = retry(() -> http.exchange(method, url.startsWith("http") ? url : ORIGIN + url, h, auth ? session.header() : "", body));
            if (x.reply().getStatus() >= 400) throw new IOException(method + " download -> HTTP " + x.reply().getStatus());
            return x.body();
        } catch (IOException e) { throw e; } catch (Exception e) { throw new IOException(method + " bytes: " + e.getMessage(), e); }
    }

    interface Call<T> { T run() throws Exception; }

    /** One retry when the TCP connection could not be made at all (nothing was sent, so repeating even a POST is safe). */
    static <T> T retry(Call<T> c) throws Exception {
        try { return c.run(); } catch (Exception e) {
            if (!String.valueOf(e.getMessage()).contains("Could not connect")) throw e;
            Thread.sleep(1500);
            return c.run();
        }
    }

    static byte[] utf8(String s) { return s.getBytes(StandardCharsets.UTF_8); }
}
