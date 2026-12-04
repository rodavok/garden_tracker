package io.github.rodavok.garden;

public class ServerAddressTest {
    static void eq(Object want, Object got) {
        if (want == null ? got != null : !want.equals(got))
            throw new AssertionError("want " + want + " got " + got);
    }

    public static void main(String[] a) {
        eq("http://192.168.1.5:8000/", ServerAddress.normalize(" 192.168.1.5:8000 "));
        eq("http://garden.local/", ServerAddress.normalize("garden.local"));
        eq("https://x.example/a/", ServerAddress.normalize("https://x.example/a"));
        eq(null, ServerAddress.normalize(""));
        eq(null, ServerAddress.normalize(null));
        eq(null, ServerAddress.normalize("http://"));
        eq(true, ServerAddress.isOurs("http://h/", "http://h/api/x"));
        eq(true, ServerAddress.isOurs("http://h/", "http://h:80/x"));
        eq(false, ServerAddress.isOurs("http://h/", "http://h:8000/x"));
        eq(false, ServerAddress.isOurs("http://h/", "https://h/x"));
        eq(false, ServerAddress.isOurs("http://h/", "http://other/x"));
        eq(false, ServerAddress.isOurs("http://h/", "mailto:a@b"));
        System.out.println("ServerAddressTest OK");
    }
}
