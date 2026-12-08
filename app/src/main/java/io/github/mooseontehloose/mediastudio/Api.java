package io.github.mooseontehloose.mediastudio;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Client for the Media Studio server (launchpad repo, image-ui/server.py).
 *
 * Sign-in is the same cookie session the web UI uses: POST /api/login returns a {@code sid} cookie, which is sent
 * on every later call. Errors come back as {@code {"error": "..."}}; they are thrown as {@link ApiException}.
 * The session cookie and the server address are kept in private preferences; the password never is.
 */
public final class Api {
    public static final class ApiException extends IOException {
        public final int code;

        ApiException(int code, String msg) {
            super(msg);
            this.code = code;
        }
    }

    private static final String PREFS = "session";
    private static Api instance;

    private final SharedPreferences prefs;
    private String base;
    private String sid;

    // Filled in by /api/me after sign-in.
    public String user = "";
    public String role = "user";

    private Api(Context ctx) {
        prefs = ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        base = prefs.getString("server", ctx.getString(R.string.default_server));
        sid = prefs.getString("sid", null);
        user = prefs.getString("user", "");
    }

    public static synchronized Api get(Context ctx) {
        if (instance == null) instance = new Api(ctx);
        return instance;
    }

    public boolean isAdmin() {
        return "admin".equals(role);
    }

    public boolean hasSession() {
        return sid != null && !sid.isEmpty();
    }

    public String server() {
        return base;
    }

    public String lastUser() {
        return prefs.getString("user", "");
    }

    /** Address of a path on the server, for media players that fetch on their own. */
    public String url(String path) {
        return base + path;
    }

    /** Headers a media player must send to fetch a result (the session cookie). */
    public Map<String, String> authHeaders() {
        Map<String, String> h = new HashMap<>();
        if (sid != null) h.put("Cookie", "sid=" + sid);
        return h;
    }

    // ------------------------------------------------------------------ session

    public JSONObject login(String server, String username, String password) throws IOException {
        String s = server.trim();
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        if (!s.startsWith("http://") && !s.startsWith("https://")) s = "https://" + s;
        base = s;
        sid = null;
        JSONObject body = new JSONObject();
        try {
            body.put("username", username).put("password", password);
        } catch (JSONException e) {
            throw new IOException(e);
        }
        Response r = call("POST", "/api/login", body.toString().getBytes(StandardCharsets.UTF_8), "application/json", 30_000);
        String cookie = null;
        List<String> sets = r.headers.get("Set-Cookie");
        if (sets != null) {
            for (String c : sets) {
                if (c.startsWith("sid=")) {
                    cookie = c.substring(4).split(";", 2)[0];
                }
            }
        }
        if (cookie == null || cookie.isEmpty()) {
            throw new ApiException(500, "the server did not start a session (is this a Media Studio address?)");
        }
        sid = cookie;
        JSONObject me = r.json();
        user = me.optString("name", username);
        role = me.optString("role", "user");
        prefs.edit().putString("server", base).putString("sid", sid).putString("user", user).apply();
        return me;
    }

    public void logout() {
        try {
            if (sid != null) call("POST", "/api/logout", new byte[0], "application/json", 10_000);
        } catch (IOException ignored) {
            // the session is dropped locally either way
        }
        forget();
    }

    /** Drop the local session (after a 401 or a sign-out). */
    public void forget() {
        sid = null;
        prefs.edit().remove("sid").apply();
    }

    public JSONObject me() throws IOException {
        JSONObject me = getJson("/api/me");
        user = me.optString("name", user);
        role = me.optString("role", "user");
        return me;
    }

    // ------------------------------------------------------------------ calls

    public JSONObject getJson(String path) throws IOException {
        return call("GET", path, null, null, 30_000).json();
    }

    public JSONObject postJson(String path, JSONObject body) throws IOException {
        // Uploads (pictures, voice clips) can be several MB on a phone link.
        return call("POST", path, body.toString().getBytes(StandardCharsets.UTF_8), "application/json", 300_000).json();
    }

    public JSONObject delete(String path) throws IOException {
        return call("DELETE", path, null, null, 30_000).json();
    }

    public byte[] getBytes(String path) throws IOException {
        return call("GET", path, null, null, 300_000).body;
    }

    public String getText(String path) throws IOException {
        return new String(getBytes(path), StandardCharsets.UTF_8);
    }

    // ------------------------------------------------------------------ plumbing

    private static final class Response {
        int code;
        byte[] body;
        Map<String, List<String>> headers;

        JSONObject json() throws IOException {
            try {
                return new JSONObject(new String(body, StandardCharsets.UTF_8));
            } catch (JSONException e) {
                throw new ApiException(code, "unexpected reply from the server");
            }
        }
    }

    private Response call(String method, String path, byte[] body, String ctype, int readTimeout) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(base + path).openConnection();
        try {
            c.setRequestMethod(method);
            c.setConnectTimeout(15_000);
            c.setReadTimeout(readTimeout);
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("Accept", "application/json");
            if (sid != null) c.setRequestProperty("Cookie", "sid=" + sid);
            if (body != null) {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", ctype);
                c.setFixedLengthStreamingMode(body.length);
                try (OutputStream o = c.getOutputStream()) {
                    o.write(body);
                }
            } else if ("DELETE".equals(method)) {
                c.setRequestProperty("Content-Length", "0");
            }
            Response r = new Response();
            r.code = c.getResponseCode();
            r.headers = c.getHeaderFields();
            InputStream in = r.code >= 400 ? c.getErrorStream() : c.getInputStream();
            r.body = in == null ? new byte[0] : readAll(in);
            if (r.code >= 300) {
                String msg = "HTTP " + r.code;
                try {
                    Object e = new JSONObject(new String(r.body, StandardCharsets.UTF_8)).opt("error");
                    if (e instanceof JSONObject) msg = ((JSONObject) e).optString("message", msg);
                    else if (e != null) msg = e.toString();
                } catch (JSONException ignored) {
                    if (r.code >= 300 && r.code < 400) msg = "the server redirected (" + c.getHeaderField("Location") + "): check the address";
                }
                if (r.code == 401 && !"/api/login".equals(path)) forget();
                throw new ApiException(r.code, msg);
            }
            return r;
        } finally {
            c.disconnect();
        }
    }

    static byte[] readAll(InputStream in) throws IOException {
        try (InputStream i = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = i.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    // ------------------------------------------------------------------ JSON helpers

    public static JSONObject obj(Object... kv) {
        JSONObject o = new JSONObject();
        try {
            for (int i = 0; i + 1 < kv.length; i += 2) {
                if (kv[i + 1] != null) o.put((String) kv[i], kv[i + 1]);
            }
        } catch (JSONException e) {
            throw new IllegalArgumentException(e);
        }
        return o;
    }

    public static JSONObject find(JSONArray a, String key, String value) {
        if (a == null) return null;
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && value.equals(o.optString(key))) return o;
        }
        return null;
    }
}
