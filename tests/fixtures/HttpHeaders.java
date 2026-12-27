import com.sun.net.httpserver.*;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.*;
import java.util.concurrent.Callable;

/**
 * Which error wins when several apply to a header, how names are stored, which methods of
 * {@code Headers} check what they are given, and which of them call each other.
 */
public class HttpHeaders {
    static void show(String what, Callable<Object> c) {
        String outcome;
        try {
            outcome = "= " + esc(c.call());
        } catch (IllegalArgumentException e) {
            outcome = "! IllegalArgumentException: " + e.getMessage();
        } catch (Throwable e) {
            outcome = "! " + e.getClass().getName();
        }
        System.out.println(esc(what) + " " + outcome);
    }

    static String esc(Object o) {
        StringBuilder b = new StringBuilder();
        for (char c : String.valueOf(o).toCharArray()) {
            if (c < 32 || c > 126) {
                b.append("\\x").append(Integer.toHexString(c));
            } else {
                b.append(c);
            }
        }
        return b.toString();
    }

    interface On {
        Object on(String s) throws Exception;
    }

    /** One line for each character of the first 320 and some beyond. */
    static void sweep(String what, On f, String prefix, String suffix) {
        int[] beyond = {0x17f, 0x2028, 0x212a, 0xd800, 0xfeff, 0xffff};
        for (int i = 0; i < 0x140 + beyond.length; i++) {
            char c = (char) (i < 0x140 ? i : beyond[i - 0x140]);
            show(what + " " + Integer.toHexString(c), () -> f.on(prefix + c + suffix));
        }
    }

    static void sweeps() {
        On name = s -> {
            Headers h = new Headers();
            h.add(s, "v");
            return h.keySet();
        };
        On value = s -> {
            Headers h = new Headers();
            h.add("n", s);
            return h;
        };
        On lookup = s -> {
            Headers h = new Headers();
            h.add("qkz", "1");
            h.add("kz", "2");
            return h.getFirst(s);
        };
        sweep("name mid", name, "q", "z");
        sweep("name first", name, "", "Z");
        sweep("value mid", value, "q", "z");
        sweep("value end", value, "q", "");
        sweep("lookup mid", lookup, "q", "z");
        sweep("lookup first", lookup, "", "z");
        for (String text : new String[] {"\rx", "\r\r", "\r\r\n x", "\r\n\n", "\r\n\r", "\r\n\r\n", "\r\n ",
                "\r\n \r", "\r\n \n", "a\r\n \u0100", "\u0100\r", "\r\u0100", "\n\r", "\r\n\u0100", "\u0100\n",
                "a\r\u0100", "a\r\n b", "\r\n x", "ab\ncd\r", "ab\u0100\r\n", " A ", "ABC-DEF GHI", "A\u0130"}) {
            show("add value " + text, () -> value.on(text));
            show("add name " + text, () -> name.on(text));
            show("containsKey " + text, () -> new Headers().containsKey(text));
            show("get " + text, () -> new Headers().get(text));
        }
    }

    static class Told extends Headers {
        @Override public List<String> put(String k, List<String> v) { System.out.println("   put " + esc(k) + " " + esc(v)); return super.put(k, v); }
        @Override public List<String> get(Object k) { System.out.println("   get " + esc(k)); return super.get(k); }
        @Override public boolean containsKey(Object k) { System.out.println("   containsKey " + esc(k)); return super.containsKey(k); }
        @Override public List<String> remove(Object k) { System.out.println("   remove " + esc(k)); return super.remove(k); }
        @Override public void add(String k, String v) { System.out.println("   add " + esc(k)); super.add(k, v); }
    }
    static Headers two() { Headers h = new Headers(); h.add("a", "1"); h.add("b", "2"); return h; }
    static Headers mk() {
        Headers h = new Headers();
        h.add("a", "1");
        return h;
    }

    static void order() throws Exception {
        String[] names = {null, "", "a", "a\r", "a\n", "a:b", "a b", "\u00e9a", "\u00c9A", "\u0130x", "\u01c6x", "x\u00c9", "-ab", "aB-cD", "1Ab"}, values = {null, "", "v", "v\r", "v\n", "v\r\n", "v\r\nx", "v\r\n x", "v\r\n\tx", "v\r\n \r\n y", "\r\n x", "v\r x", "v\n x"};
        for (String n : names) {
            show("add name " + esc(n), () -> { Headers h = new Headers(); h.add(n, "v"); return esc(h); });
            show("set name " + esc(n), () -> { Headers h = new Headers(); h.set(n, "v"); return esc(h); });
            show("put name " + esc(n), () -> { Headers h = new Headers(); h.put(n, List.of("v")); return esc(h); });
            show("containsKey " + esc(n), () -> new Headers().containsKey(n));
            show("getFirst " + esc(n), () -> new Headers().getFirst(n));
        }
        for (String v : values) {
            show("add value " + esc(v), () -> { Headers h = new Headers(); h.add("n", v); return esc(h); });
            show("put value " + esc(v), () -> { Headers h = new Headers(); h.put("n", Collections.singletonList(v)); return esc(h); });
            for (String n : new String[] {null, "", "a\r"}) {
                show("add " + esc(n) + " / " + esc(v), () -> { Headers h = new Headers(); h.add(n, v); return esc(h); });
                show("put " + esc(n) + " / " + esc(v), () -> { Headers h = new Headers(); h.put(n, Collections.singletonList(v)); return esc(h); });
            }
        }
        show("of()", () -> Headers.of());
        show("of(null array)", () -> Headers.of((String[]) null));
        for (String[] a : new String[][] {{"a"}, {null}, {"a", null, "b"}, {"a", null}, {null, "v"}, {"a", "v\r", null, "x"}, {"a", "v\r", "b"}, {"a\r", "v\r"}, {"", "v"}, {"a", "1", "A", "2"}}) {
            show("of" + esc(Arrays.toString(a)), () -> esc(Headers.of(a)));
        }
        show("of immutable add", () -> { Headers h = Headers.of("a", "b"); h.add("c", "d"); return h; });
        show("of immutable list", () -> { Headers h = Headers.of("a", "b"); h.get("a").add("c"); return h; });
        HttpHandler ok = e -> { };
        HttpServer s = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0), other = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        HttpContext mine = s.createContext("/a", ok), theirs = other.createContext("/a", ok);
        show("removeContext(null path)", () -> { s.removeContext((String) null); return "ok"; });
        show("removeContext(other's)", () -> { s.removeContext(theirs); return "ok"; });
        show("removeContext(own class)", () -> { s.removeContext(new HttpContext() {
            public HttpHandler getHandler() { return null; } public void setHandler(HttpHandler h) { } public String getPath() { return "/a"; } public HttpServer getServer() { return null; }
            public Map<String, Object> getAttributes() { return null; } public List<Filter> getFilters() { return null; } public Authenticator setAuthenticator(Authenticator a) { return null; } public Authenticator getAuthenticator() { return null; } }); return "ok"; });
        show("removeContext(mine)", () -> { s.removeContext(mine); return "ok"; });
        show("removeContext(mine again)", () -> { s.removeContext(mine); return "ok"; });
        show("removeContext(/none)", () -> { s.removeContext("/none"); return "ok"; });
        for (int code : new int[] {99, 100, 999, 1000}) for (int nulls = 0; nulls < 4; nulls++) { int m = nulls;
            show("HttpHandlers.of(" + code + (m % 2 == 1 ? ", null" : ", h") + (m > 1 ? ", null)" : ", b)"), () -> HttpHandlers.of(code, m % 2 == 1 ? null : new Headers(), m > 1 ? null : "b") != null); }
        s.stop(0); other.stop(0);
    }

    static void namesAndValues() {
        for (String n : new String[] {null, "\u0100", "a\n", "a"}) for (String v : new String[] {null, "\u0100", "v\n", "v\r"}) {
            show("add " + esc(n) + "/" + esc(v), () -> { Headers h = new Headers(); h.add(n, v); return h; });
            show("set " + esc(n) + "/" + esc(v), () -> { Headers h = new Headers(); h.set(n, v); return h; });
            show("put " + esc(n) + "/" + esc(v), () -> { Headers h = new Headers(); h.put(n, Arrays.asList("ok", v)); return h; });
        }
        show("put null list", () -> new Headers().put("a", null));
        show("put null name null list", () -> new Headers().put(null, null));
        show("put bad name null list", () -> new Headers().put("\n", null));
        show("put [null, cr]", () -> new Headers().put("a", Arrays.asList(null, "\r")));
        show("put [cr, null]", () -> new Headers().put("a", Arrays.asList("\r", null)));
    }

    static void everyMethodByName() {
        // every method that takes a name, on a filled and an empty map
        String[] keys = {null, "a", "A", "b", "a\r", "\u0100", "a b"};
        for (String k : keys) {
            String e = esc(k);
            show("containsKey " + e, () -> mk().containsKey(k));
            show("get " + e, () -> mk().get(k));
            show("getFirst " + e, () -> mk().getFirst(k));
            show("getOrDefault " + e, () -> mk().getOrDefault(k, List.of("d")));
            show("remove " + e, () -> { Headers h = mk(); return h.remove(k) + " " + h; });
            show("remove2 " + e, () -> { Headers h = mk(); return h.remove(k, List.of("1")) + " " + h; });
            show("replace2 " + e, () -> { Headers h = mk(); return h.replace(k, List.of("2")) + " " + h; });
            show("replace3 " + e, () -> { Headers h = mk(); return h.replace(k, List.of("1"), List.of("2")) + " " + h; });
            show("putIfAbsent " + e, () -> { Headers h = mk(); return h.putIfAbsent(k, List.of("2")) + " " + h; });
            show("compute " + e, () -> { Headers h = mk(); return h.compute(k, (a, b) -> List.of(a)) + " " + h; });
            show("computeIfAbsent " + e, () -> { Headers h = mk(); return h.computeIfAbsent(k, a -> List.of(a)) + " " + h; });
            show("computeIfPresent " + e, () -> { Headers h = mk(); return h.computeIfPresent(k, (a, b) -> List.of(a)) + " " + h; });
            show("merge " + e, () -> { Headers h = mk(); return h.merge(k, List.of("2"), (a, b) -> b) + " " + h; });
            show("putAll " + e, () -> { Headers h = mk(); h.putAll(Collections.singletonMap(k, List.of("2"))); return h; });
            show("ctor " + e, () -> new Headers(Collections.singletonMap(k, List.of("2"))));
            show("ofMap " + e, () -> Headers.of(Collections.singletonMap(k, List.of("2"))));
        }
    }

    /** {@code replace(name, old, new)}: what the name holds, the old and new value, the spelling. */
    static void replaceMatching() {
        List<String> one = List.of("1");
        List<String> other = List.of("8");
        List<String> two = List.of("2");
        Object[][] values = {
            {"equal", one}, {"equal, another list", Arrays.asList("1")}, {"other", other},
            {"longer", List.of("1", "1")}, {"empty", List.of()}, {"null", null},
        };
        Object[][] news = {
            {"good", two}, {"null", null}, {"null element", Arrays.asList((String) null)},
            {"CR", Arrays.asList("x\r")}, {"LF", Arrays.asList("x\n")},
            {"wide", Arrays.asList("\u0100")}, {"fold", Arrays.asList("x\r\n y")},
            {"second bad", Arrays.asList("x", "y\r")},
        };
        for (String name : new String[] {"a", "A", "b", "x-long-name", "X-LONG-NAME",
                "X-Long-Name"}) {
            for (Object[] old : values) {
                for (Object[] added : news) {
                    @SuppressWarnings("unchecked")
                    List<String> was = (List<String>) old[1];
                    @SuppressWarnings("unchecked")
                    List<String> now = (List<String>) added[1];
                    Headers h = mk();
                    h.add("X-long-NAME", "1");
                    show("replace " + name + " old " + old[0] + " new " + added[0],
                            () -> h.replace(name, was, now));
                    System.out.println("  " + esc(h));
                }
            }
        }
    }

    static void everyMethodByValue() {
        for (String v : new String[] {null, "x\r", "\u0100"}) {
            String e = esc(v);
            List<String> l = Arrays.asList(v);
            show("v replace2 " + e, () -> { Headers h = mk(); return h.replace("a", l) + " " + h; });
            show("v replace3 " + e, () -> { Headers h = mk(); return h.replace("a", List.of("1"), l) + " " + h; });
            show("v replace3 absent " + e, () -> { Headers h = mk(); return h.replace("b", List.of("1"), l) + " " + h; });
            show("v replace3 old " + e, () -> { Headers h = mk(); return h.replace("a", l, l) + " " + h; });
            show("v putIfAbsent " + e, () -> { Headers h = mk(); return h.putIfAbsent("b", l) + " " + h; });
            show("v putIfAbsent present " + e, () -> { Headers h = mk(); return h.putIfAbsent("a", l) + " " + h; });
            show("v compute " + e, () -> { Headers h = mk(); return h.compute("a", (a, b) -> l) + " " + h; });
            show("v merge " + e, () -> { Headers h = mk(); return h.merge("b", l, (a, b) -> b) + " " + h; });
            show("v replaceAll " + e, () -> { Headers h = mk(); h.replaceAll((a, b) -> l); return h; });
            show("v setValue " + e, () -> { Headers h = mk(); h.entrySet().iterator().next().setValue(l); return h; });
            show("v ctor " + e, () -> new Headers(Map.of("a", l)));
            show("v ofMap " + e, () -> Headers.of(Map.of("a", l)));
            show("v putAll " + e, () -> { Headers h = mk(); h.putAll(Map.of("a", l)); return h; });
        }
        show("list aliasing put", () -> { Headers h = new Headers(); List<String> l = new ArrayList<>(); h.put("a", l); l.add("\r"); return h; });
        show("put returns", () -> { Headers h = mk(); return h.put("A", List.of("9")) + " " + h.put("c", List.of()); });
        show("add to immutable list", () -> { Headers h = new Headers(); h.put("a", List.of("1")); h.add("a", "2"); return h; });
        show("add then mutate", () -> { Headers h = new Headers(); h.add("a", "1"); h.get("a").add("2"); h.add("A", "3"); return h; });
        show("set then add", () -> { Headers h = new Headers(); h.set("a", "1"); h.add("a", "2"); return h; });
        show("set keeps list", () -> { Headers h = new Headers(); h.add("a", "1"); List<String> l = h.get("a"); h.set("a", "2"); return l + " " + h; });
        show("put stores list", () -> { Headers h = new Headers(); List<String> l = new ArrayList<>(); h.put("a", l); return h.get("a") == l; });
        show("of add to list", () -> { Headers.of("a", "1").get("a").set(0, "2"); return 1; });
        show("of() add bad", () -> { Headers.of().add(null, null); return 1; });
    }

    static void edges() {
        for (String k : new String[] {"k", "K", "\u212a", "i", "I", "\u0130", "\u0131", "s", "\u017f"}) {
            show("filled " + esc(k), () -> { Headers h = new Headers(); for (String s : new String[] {"k", "i", "s"}) h.add(s, s); return h.getFirst(k); });
        }
        Object[] keys = {1, new StringBuilder("a")};
        for (Object k : keys) {
            show("containsKey obj", () -> two().containsKey(k));
            show("get obj", () -> two().get(k));
            show("remove obj", () -> two().remove(k));
            show("remove2 obj", () -> two().remove(k, List.of("1")));
            show("getOrDefault obj", () -> two().getOrDefault(k, List.of()));
            show("empty get obj", () -> new Headers().get(k));
            show("empty remove obj", () -> new Headers().remove(k));
        }
        for (String v : new String[] {null, "\r"}) {
            Headers h = two();
            show("add bad " + esc(v), () -> { h.add("c", v); return 1; });
            show(" after", () -> h);
            show("add bad old " + esc(v), () -> { h.add("a", v); return 1; });
            show("set bad old " + esc(v), () -> { h.set("a", v); return 1; });
            show("put bad old " + esc(v), () -> { h.put("a", Arrays.asList("z", v)); return 1; });
            show(" after", () -> h);
            Headers r = two();
            show("replaceAll second bad " + esc(v), () -> { r.replaceAll((k, l) -> k.equals("B") ? Arrays.asList(v) : List.of("new")); return 1; });
            show(" after", () -> r);
            Headers r1 = two();
            show("replaceAll first bad " + esc(v), () -> { r1.replaceAll((k, l) -> k.equals("A") ? Arrays.asList(v) : List.of("new")); return 1; });
            show(" after", () -> r1);
        }
        show("replaceAll null fn", () -> { two().replaceAll(null); return 1; });
        show("replaceAll null fn empty", () -> { new Headers().replaceAll(null); return 1; });
        show("replaceAll null list", () -> { Headers h = two(); h.replaceAll((k, l) -> null); return h; });
        show("replaceAll same list", () -> { Headers h = two(); List<String> a = h.get("a"); h.replaceAll((k, l) -> l); return h.get("a") == a; });
        show("replaceAll order", () -> { Headers h = two(); h.add("c", "3"); h.replaceAll((k, l) -> { System.out.println(" sees " + k + l); return l; }); return h; });
        show("replaceAll adds key", () -> { Headers h = two(); h.replaceAll((k, l) -> { h.add("zz", "1"); return l; }); return h; });
        show("replaceAll removes key", () -> { Headers h = two(); h.replaceAll((k, l) -> { h.remove("b"); return l; }); return h; });
        show("replaceAll sets other", () -> { Headers h = two(); h.replaceAll((k, l) -> { h.set("a", "s"); return List.of("r"); }); return h; });
        show("ctor bad name null list", () -> new Headers(Collections.singletonMap("\n", null)));
        show("ctor null name null list", () -> new Headers(Collections.singletonMap(null, null)));
        show("ofMap bad name null list", () -> Headers.of(Collections.singletonMap("\n", null)));
        show("ctor copies lists", () -> { List<String> l = new ArrayList<>(List.of("1")); Headers h = new Headers(Map.of("a", l)); l.add("2"); h.add("a", "3"); return h + " " + l; });
        show("add to array list", () -> { Headers h = new Headers(); h.put("a", Arrays.asList("1")); h.add("a", "2"); return h; });
        show("of same name list", () -> { Headers h = Headers.of("a", "1", "A", "2"); return h.get("a").remove("1"); });
        show("of array mutate", () -> { String[] a = {"a", "1"}; Headers h = Headers.of(a); a[1] = "2"; return h; });
        show("of get null", () -> Headers.of().get(null));
        show("of bad later pair", () -> Headers.of("a", "1", "b", "\n"));
    }

    static void calls() {
        Told t = new Told();
        System.out.println("add"); t.add("a", "1");
        System.out.println("add again"); t.add("A", "2");
        System.out.println("set"); t.set("b", "1");
        System.out.println("getFirst"); t.getFirst("b");
        System.out.println("putAll"); t.putAll(Map.of("c", List.of("1")));
        System.out.println("replaceAll"); t.replaceAll((k, v) -> v);
        System.out.println("replace"); t.replace("a", List.of("x"));
        System.out.println(t);
        System.out.println("ctor"); new Headers(t);
    }

    /** Three names that share a bucket, in the order each way of adding them leaves. */
    static void sharedBucket() {
        String[] names = {"Set-Cookie", "Cache-control", "Location"};
        List<java.util.function.BiConsumer<Headers, String>> ways = List.of(
                (h, n) -> h.add(n, "v"),
                (h, n) -> h.set(n, "v"),
                (h, n) -> h.put(n, List.of("v")),
                (h, n) -> h.putIfAbsent(n, List.of("v")),
                (h, n) -> h.computeIfAbsent(n.toLowerCase(), k -> List.of("v")),
                (h, n) -> h.compute(n.toLowerCase(), (k, v) -> List.of("v")),
                (h, n) -> h.merge(n.toLowerCase(), List.of("v"), (a, b) -> b));
        for (int way = 0; way < ways.size(); way++) {
            Headers h = new Headers();
            for (String name : names) {
                ways.get(way).accept(h, name);
            }
            int number = way;
            show("shared bucket " + number, () -> h);
        }
        show("shared bucket of", () -> Headers.of("Set-Cookie", "a", "Cache-control", "b", "Location", "c"));
    }

    public static void main(String[] args) throws Exception {
        sharedBucket();
        order();
        sweeps();
        namesAndValues();
        everyMethodByName();
        everyMethodByValue();
        replaceMatching();
        edges();
        calls();
    }
}
