import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;

/** Which hosts of a {@code file} URL mean this machine: every one-character host and the names. */
public class UrlFileHosts {
    static String path;

    static String read(URL url) {
        try (var in = url.openConnection().getInputStream()) {
            return new String(in.readAllBytes()).equals("here") ? "local" : "other content";
        } catch (IOException | RuntimeException e) {
            return e.getClass().getSimpleName();
        }
    }

    static String parsed(String host) {
        try {
            var url = new URL("file://" + host + path);
            return read(url) + (url.getHost().equals(host) ? "" : " as host [" + url.getHost() + "]");
        } catch (MalformedURLException e) {
            return "no URL";
        }
    }

    static String built(String host) {
        try {
            return read(new URL("file", host, -1, path));
        } catch (MalformedURLException e) {
            return "no URL";
        }
    }

    public static void main(String[] args) throws IOException {
        var file = Files.createTempFile("hosts", ".txt");
        Files.writeString(file, "here");
        path = file.toAbsolutePath().toString();
        var parsed = new TreeMap<String, StringBuilder>();
        var built = new TreeMap<String, StringBuilder>();
        for (char c = ' '; c <= '~'; c++) {
            parsed.computeIfAbsent(parsed(String.valueOf(c)).replace("[" + c + "]", "[itself]"), k -> new StringBuilder()).append(c);
            built.computeIfAbsent(built(String.valueOf(c)), k -> new StringBuilder()).append(c);
        }
        parsed.forEach((what, hosts) -> System.out.println("written " + what + ": " + hosts));
        built.forEach((what, hosts) -> System.out.println("built " + what + ": " + hosts));
        var cases = new TreeMap<String, Integer>();
        for (int bits = 0; bits < 1 << 9; bits++) {
            var name = "localhost".toCharArray();
            for (int i = 0; i < name.length; i++) {
                if ((bits >> i & 1) != 0) {
                    name[i] = Character.toUpperCase(name[i]);
                }
            }
            cases.merge(parsed(new String(name)).replaceAll(" as host.*", ""), 1, Integer::sum);
        }
        System.out.println("localhost in every case: " + cases);
        var own = InetAddress.getLocalHost();
        System.out.println("this machine's name: " + parsed(own.getHostName()));
        System.out.println("its canonical name: " + parsed(own.getCanonicalHostName()).replaceAll(" as host.*", ""));
        System.out.println("its address: " + parsed(own.getHostAddress()));
        for (var host : new String[] {"", "127.0.0.1", "[::1]", "127.1", "localhost.", "localhost:80", "u@localhost", "~", "0.0.0.0"}) {
            System.out.println("[" + host + "] written " + parsed(host) + ", built " + built(host));
        }
        Files.delete(file);
    }
}
