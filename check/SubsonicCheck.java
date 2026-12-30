// FILE: check/SubsonicCheck.java
// Device-free JVM checks for Subsonic helpers (run via check.sh; no JUnit dependency).
package com.adil.pod;

public class SubsonicCheck {
    private static int passed = 0;

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError("FAIL: " + what);
        passed++;
    }

    private static void eq(String actual, String expected, String what) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError("FAIL: " + what + "\n  expected: " + expected + "\n  actual:   " + actual);
        }
        passed++;
    }

    public static void main(String[] args) {
        // Known MD5 vectors (RFC 1321 test suite) and the Subsonic salt token.
        eq(Subsonic.md5(""), "d41d8cd98f00b204e9800998ecf8427e", "md5 empty string");
        eq(Subsonic.md5("abc"), "900150983cd24fb0d6963f7d28e17f72", "md5 abc");
        eq(Subsonic.md5("passwordp0d"), "3f5a289aedd77ed974a86db1d43d66e0", "md5 password + salt");

        Subsonic s = new Subsonic("http://example.test:4533/", "adil", "password");
        String base = "http://example.test:4533";
        String auth = "u=adil&t=3f5a289aedd77ed974a86db1d43d66e0&s=p0d&v=1.16.1&c=Pod";

        // url(): base, auth, f=json and encoded key/value pairs in order.
        eq(s.url("ping"), base + "/rest/ping?" + auth + "&f=json", "url ping");
        eq(s.url("search3", "query", "a b", "songCount", "10"),
                base + "/rest/search3?" + auth + "&f=json&query=a+b&songCount=10",
                "url search3 encoding");

        // streamUrl(): base shape, id encoding, optional maxBitRate cap.
        eq(s.streamUrl("id 1"), base + "/rest/stream?id=id+1&" + auth, "streamUrl default");
        eq(s.streamUrl("id1", 0), base + "/rest/stream?id=id1&" + auth, "streamUrl cap 0");
        eq(s.streamUrl("id1", 128), base + "/rest/stream?id=id1&" + auth + "&maxBitRate=128", "streamUrl cap 128");

        // coverUrl(): size parameter.
        eq(s.coverUrl("c1", 512), base + "/rest/getCoverArt?id=c1&size=512&" + auth, "coverUrl");

        // fmtPos(): m:ss under an hour, h:mm:ss from an hour up.
        eq(Subsonic.fmtPos(0), "0:00", "fmtPos 0");
        eq(Subsonic.fmtPos(65000), "1:05", "fmtPos 65s");
        eq(Subsonic.fmtPos(31831514), "8:50:31", "fmtPos bookmark");

        // Row defaults used by bookmark/radio persistence.
        Subsonic.Row r = new Subsonic.Row("id", "Title", "sub", null);
        check(r.bookmarkMs == -1, "Row.bookmarkMs default -1");
        check(r.externalUrl == null, "Row.externalUrl default null");

        System.out.println("SubsonicCheck: " + passed + " checks passed");
    }
}
