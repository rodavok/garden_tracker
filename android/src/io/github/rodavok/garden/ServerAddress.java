package io.github.rodavok.garden;

import java.net.URI;

/** Pure-Java helpers so the address rules can be unit tested on a desktop JVM. */
public final class ServerAddress {
    private ServerAddress() {}

    /** "192.168.1.5:8000" -> "http://192.168.1.5:8000/". Returns null if unusable. */
    public static String normalize(String input) {
        if (input == null) return null;
        String s = input.trim();
        if (s.isEmpty()) return null;
        if (!s.matches("(?i)^https?://.*")) s = "http://" + s;
        try {
            URI u = new URI(s);
            if (u.getHost() == null) return null;
        } catch (Exception e) {
            return null;
        }
        if (!s.endsWith("/")) s += "/";
        return s;
    }

    /** True when url is on the same scheme, host and port as the server. */
    public static boolean isOurs(String server, String url) {
        try {
            URI a = new URI(server), b = new URI(url);
            if (a.getHost() == null || b.getHost() == null) return false;
            return a.getScheme().equalsIgnoreCase(b.getScheme())
                && a.getHost().equalsIgnoreCase(b.getHost())
                && port(a) == port(b);
        } catch (Exception e) {
            return false;
        }
    }

    private static int port(URI u) {
        if (u.getPort() != -1) return u.getPort();
        return "https".equalsIgnoreCase(u.getScheme()) ? 443 : 80;
    }
}
