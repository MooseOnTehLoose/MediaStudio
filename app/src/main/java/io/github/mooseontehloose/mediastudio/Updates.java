package io.github.mooseontehloose.mediastudio;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Looks on GitHub for a newer release of this app (a port of LabelMaker's Updates.kt).
 *
 * It asks GitHub's public releases API for the repository's releases; nothing about the phone, its user or the
 * Media Studio server is sent. Pre-releases are offered too: the app is in alpha, and its releases are pre-releases.
 */
public final class Updates {
    public static final String REPO = "MooseOnTehLoose/MediaStudio";

    public static final class Release {
        public final String version, pageUrl, apkUrl, notes;

        Release(String version, String pageUrl, String apkUrl, String notes) {
            this.version = version;
            this.pageUrl = pageUrl;
            this.apkUrl = apkUrl;
            this.notes = notes;
        }
    }

    private Updates() {
    }

    /** Compares versions as semantic versioning does: 0.1.0-alpha < 0.1.0-alpha.2 < 0.1.0-alpha.10 < 0.1.0. */
    public static int compare(String a, String b) {
        Version va = Version.parse(a), vb = Version.parse(b);
        if (va == null) return vb == null ? 0 : -1;
        if (vb == null) return 1;
        return va.compareTo(vb);
    }

    /**
     * The newest release in {@code json} (GitHub's list of releases) that is newer than {@code current}, or null.
     * Drafts are never offered; pre-releases only if {@code includePre}.
     */
    public static Release newest(String json, String current, boolean includePre) throws JSONException {
        JSONArray releases = new JSONArray(json);
        Release best = null;
        for (int i = 0; i < releases.length(); i++) {
            JSONObject r = releases.getJSONObject(i);
            if (r.optBoolean("draft")) continue;
            String version = r.optString("tag_name");
            if (version.startsWith("v")) version = version.substring(1);
            Version v = Version.parse(version);
            if (v == null) continue;
            if ((r.optBoolean("prerelease") || !v.pre.isEmpty()) && !includePre) continue;
            if (compare(version, current) <= 0) continue;
            if (best != null && compare(version, best.version) <= 0) continue;
            String apk = null;
            JSONArray assets = r.optJSONArray("assets");
            for (int k = 0; assets != null && k < assets.length(); k++) {
                JSONObject as = assets.getJSONObject(k);
                String url = as.optString("browser_download_url");
                if (as.optString("name").endsWith(".apk") && url.startsWith("https://")) {
                    apk = url;
                    break;
                }
            }
            best = new Release(version, r.optString("html_url"), apk, r.optString("body"));
        }
        return best;
    }

    /** The release notes as plain text, without checksums, shortened for a dialog. */
    public static String summary(String notes, int max) {
        StringBuilder b = new StringBuilder();
        for (String line : notes.split("\n", -1)) {
            if (line.startsWith("SHA-256") || line.startsWith("Signing certificate")) continue;
            b.append(line).append('\n');
        }
        String text = b.toString().replace("\r", "").replace("**", "").replace("`", "")
                .replaceAll("(?m)^[-*] ", "• ").replaceAll("\n{3,}", "\n\n").trim();
        if (text.length() <= max) return text;
        String cut = text.substring(0, max);
        int sp = cut.lastIndexOf(' ');
        return (sp > 0 ? cut.substring(0, sp) : cut) + "…";
    }

    /** GitHub's list of releases. Call off the main thread. */
    public static String fetch(String userAgent) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL("https://api.github.com/repos/" + REPO + "/releases?per_page=20").openConnection();
        try {
            c.setConnectTimeout(10_000);
            c.setReadTimeout(10_000);
            c.setRequestProperty("Accept", "application/vnd.github+json");
            c.setRequestProperty("User-Agent", userAgent);
            if (c.getResponseCode() != 200) throw new IOException("GitHub answered " + c.getResponseCode());
            return new String(Api.readAll(c.getInputStream()), StandardCharsets.UTF_8);
        } finally {
            c.disconnect();
        }
    }

    private static final class Version implements Comparable<Version> {
        private static final Pattern PATTERN = Pattern.compile("^v?(\\d+)(?:\\.(\\d+))?(?:\\.(\\d+))?(?:-([0-9A-Za-z.-]+))?(?:\\+[0-9A-Za-z.-]+)?$");
        final long[] core = new long[3];
        final List<String> pre = new ArrayList<>();

        static Version parse(String s) {
            if (s == null) return null;
            Matcher m = PATTERN.matcher(s.trim());
            if (!m.matches()) return null;
            Version v = new Version();
            try {
                for (int i = 0; i < 3; i++) v.core[i] = m.group(i + 1) == null ? 0 : Long.parseLong(m.group(i + 1));
            } catch (NumberFormatException e) {
                return null;
            }
            if (m.group(4) != null) for (String p : m.group(4).split("\\.")) v.pre.add(p);
            return v;
        }

        @Override
        public int compareTo(Version o) {
            for (int i = 0; i < 3; i++) {
                int c = Long.compare(core[i], o.core[i]);
                if (c != 0) return c;
            }
            // A pre-release comes before the release itself.
            if (pre.isEmpty() || o.pre.isEmpty()) return Boolean.compare(pre.isEmpty(), o.pre.isEmpty());
            for (int i = 0; i < Math.min(pre.size(), o.pre.size()); i++) {
                String a = pre.get(i), b = o.pre.get(i);
                Long na = num(a), nb = num(b);
                int c;
                if (na != null && nb != null) c = Long.compare(na, nb);
                else if (na != null) c = -1;            // numbers come before words
                else if (nb != null) c = 1;
                else c = a.compareTo(b);
                if (c != 0) return c;
            }
            return Integer.compare(pre.size(), o.pre.size());
        }

        private static Long num(String s) {
            if (!s.matches("\\d+")) return null;
            try {
                return Long.parseLong(s);
            } catch (NumberFormatException e) {
                return null;
            }
        }
    }
}
