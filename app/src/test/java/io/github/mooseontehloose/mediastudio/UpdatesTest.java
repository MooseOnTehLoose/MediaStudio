package io.github.mooseontehloose.mediastudio;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

public class UpdatesTest {
    private static String release(String tag, boolean draft, boolean apk) {
        return "{\"tag_name\": \"" + tag + "\", \"prerelease\": " + tag.contains("-") + ", \"draft\": " + draft + ","
                + " \"html_url\": \"https://github.com/o/r/releases/tag/" + tag + "\", \"body\": \"**New**\\n- Things\\n\\nSHA-256: `abc`\","
                + " \"assets\": [" + (apk ? "{\"name\": \"App-" + tag + ".apk\", \"browser_download_url\": \"https://github.com/o/r/releases/download/" + tag + "/App.apk\"}" : "") + "]}";
    }

    private static String release(String tag) {
        return release(tag, false, true);
    }

    private static String list(String... r) {
        return "[" + String.join(",", r) + "]";
    }

    @Test
    public void versionsCompareAsSemanticVersions() {
        List<String> order = Arrays.asList("0.1.0-alpha", "0.1.0-alpha.1", "0.1.0-alpha.2", "0.1.0-alpha.10", "0.1.0-beta", "0.1.0-beta.2", "0.1.0", "0.1.1", "0.2.0", "1.0.0");
        for (int i = 0; i < order.size(); i++) {
            for (int j = 0; j < order.size(); j++) {
                assertEquals(order.get(i) + " vs " + order.get(j), Integer.compare(i, j), Integer.signum(Updates.compare(order.get(i), order.get(j))));
            }
        }
        assertEquals(0, Updates.compare("v1.2.0", "1.2"));
    }

    @Test
    public void preReleasesAreOfferedToEveryone() throws Exception {
        String json = list(release("v0.1.0-alpha.2"), release("v0.1.0-alpha.10"), release("v0.1.0-alpha.1"));
        Updates.Release r = Updates.newest(json, "0.1.0-alpha.1", true);
        assertEquals("0.1.0-alpha.10", r.version);
        assertEquals("https://github.com/o/r/releases/download/v0.1.0-alpha.10/App.apk", r.apkUrl);
        assertEquals("0.2.0-beta.1", Updates.newest(list(release("v0.2.0-beta.1"), release("v0.1.1")), "0.1.1", true).version);
    }

    @Test
    public void withoutPreReleasesOnlyStableOnesAreOffered() throws Exception {
        String json = list(release("v1.1.0-beta"), release("v1.0.1"), release("v1.0.0"));
        assertEquals("1.0.1", Updates.newest(json, "1.0.0", false).version);
        assertNull(Updates.newest(json, "1.0.1", false));
    }

    @Test
    public void theStableReleaseBeatsItsPreReleases() throws Exception {
        assertEquals("0.1.0", Updates.newest(list(release("v0.1.0"), release("v0.1.0-alpha.4")), "0.1.0-alpha.1", true).version);
    }

    @Test
    public void draftsOlderAndOddTagsAreNotOffered() throws Exception {
        assertNull(Updates.newest(list(release("v0.2.0", true, true), release("v0.0.9")), "0.1.0", true));
        assertNull(Updates.newest(list(release("nightly")), "0.1.0", true));
        assertNull(Updates.newest(list(release("v0.1.0-alpha.1")), "0.1.0-alpha.1", true));
    }

    @Test
    public void withoutAnApkTheReleasePageIsOffered() throws Exception {
        Updates.Release r = Updates.newest(list(release("v0.2.0", false, false)), "0.1.0", true);
        assertNull(r.apkUrl);
        assertEquals("https://github.com/o/r/releases/tag/v0.2.0", r.pageUrl);
    }

    @Test
    public void notesLoseChecksumsAndMarkdown() throws Exception {
        String s = Updates.summary(Updates.newest(list(release("v0.2.0")), "0.1.0", true).notes, 900);
        assertEquals("New\n• Things", s);
        assertTrue(Updates.summary("word ".repeat(400), 900).endsWith("…"));
    }
}
