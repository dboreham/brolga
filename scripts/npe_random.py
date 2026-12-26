#!/usr/bin/env python3
"""Random methods that dereference nulls, run on the JVM and on brolgac builds, to compare the
`NullPointerException` messages (issue 40).

  scripts/npe_random.py SEED... --brolgac target/release/brolgac --out DIR

Each seed gives one program, compiled by javac with and without `-g` and built optimized,
unoptimized and under `--run`. This is a manual job outside both verify tiers. It needs `java` and
`javac` 25 on the path.

One difference is HotSpot's own: once a method has run, its interpreter may treat a two-byte
`iload` and the `caload` after it as one instruction, and a null `char[]` then has no message there.
"""

import argparse
import difflib
import random
import subprocess
import sys
from pathlib import Path

R = random.Random()

COMMON = """
interface NodeFn { Node apply(Node n); }
interface IntFn { int apply(Node n, int i); }
interface Sup { Node get(); }
enum Color { RED, GREEN }
record Pair(Node left, Node right) {}
class Boom extends RuntimeException {}
class Node {
    Node next, other; Node[] kids; Node[][] mesh; int[] ints; int[][] grid; long[] longs; byte[] bytes;
    boolean[] flags; char[] chars; short[] shorts; float[] floats; double[] doubles;
    String s; Integer box; Long lbox; int v; long w; double d; Color color; RuntimeException err; Object lock;
    static Node root; static Node[] pool; static int[] table; static Node empty; static int cursor;
    Node child() { return next; }
    static Node make() { return root == null ? null : root.other; }
    Node pick(int i) { return kids == null ? null : kids[(i & 0x7fffffff) % kids.length]; }
    int size() { return v; }
    void touch() { v++; }
    static Node node(java.util.Random r, int depth) {
        Node n = new Node();
        n.v = r.nextInt(8); n.w = r.nextInt(8); n.d = r.nextInt(4);
        if (depth > 0) {
            if (r.nextInt(3) > 0) n.next = node(r, depth - 1);
            if (r.nextInt(3) > 0) n.other = node(r, depth - 1);
            if (r.nextInt(3) > 0) { n.kids = new Node[4]; for (int i = 0; i < 4; i++) if (r.nextBoolean()) n.kids[i] = node(r, depth - 1); }
            if (r.nextInt(4) > 0) { n.mesh = new Node[4][]; for (int i = 0; i < 4; i++) if (r.nextBoolean()) n.mesh[i] = n.kids != null ? n.kids : new Node[4]; }
        }
        if (r.nextBoolean()) n.ints = new int[8];
        if (r.nextBoolean()) { n.grid = new int[8][]; n.grid[1] = new int[8]; n.grid[3] = new int[8]; n.grid[0] = new int[8]; }
        if (r.nextBoolean()) n.longs = new long[8];
        if (r.nextBoolean()) n.bytes = new byte[8];
        if (r.nextBoolean()) n.flags = new boolean[8];
        if (r.nextBoolean()) n.chars = new char[8];
        if (r.nextBoolean()) n.shorts = new short[8];
        if (r.nextBoolean()) n.floats = new float[8];
        if (r.nextBoolean()) n.doubles = new double[8];
        if (r.nextBoolean()) n.s = "s" + n.v;
        if (r.nextBoolean()) n.box = n.v;
        if (r.nextBoolean()) n.lbox = n.w;
        if (r.nextBoolean()) n.color = r.nextBoolean() ? Color.RED : Color.GREEN;
        if (r.nextBoolean()) n.err = new Boom();
        if (r.nextBoolean()) n.lock = new Object();
        return n;
    }
    static void reset(int seed) {
        java.util.Random r = new java.util.Random(seed);
        root = node(r, 4);
        pool = new Node[8];
        for (int i = 0; i < 8; i++) if (r.nextInt(3) > 0) pool[i] = node(r, 3);
        table = r.nextInt(4) > 0 ? new int[8] : null;
        empty = null; cursor = 0;
    }
}
"""


class Method:
    def __init__(self, static_node):
        self.nodes = ["a", "b"]
        self.ints = ["i", "j"]
        self.count = 0
        self.instance = static_node

    def fresh(self):
        self.count += 1
        return f"x{self.count}"

    def index(self, depth=2):
        c = R.randrange(9 if depth else 2)
        if c == 0:
            return str(R.randrange(4))
        if c == 1:
            return R.choice([R.choice(self.ints), R.choice(self.ints), R.choice(self.ints) + " & 3"])
        if c == 2:
            return f"{self.node(depth - 1)}.v & 3"
        if c == 3:
            return "Node.cursor"
        if c == 4:
            return f"{self.node(depth - 1)}.size() & 3"
        if c == 5:
            return f"Node.table[{R.randrange(4)}]"
        if c == 6:
            return f"(int) {self.node(depth - 1)}.w & 3"
        if c == 7:
            return f"{self.node(depth - 1)}.ints[{self.index(depth - 1)}]"
        return R.choice(["1", "2", "127 & 3", "1000 & 3", "100000 & 3", "-1 & 3"])

    def node(self, depth=3):
        leaves = self.nodes + ["Node.root", "Node.empty"]
        if self.instance:
            leaves += ["self", "this.self"]
        if depth <= 0:
            return R.choice(leaves)
        c = R.randrange(18)
        d = depth - 1
        if c < 3:
            return R.choice(leaves)
        if c < 6:
            return f"{self.node(d)}.{R.choice(['next', 'other'])}"
        if c == 6:
            return f"{self.node(d)}.kids[{self.index(d)}]"
        if c == 7:
            return f"Node.pool[{self.index(d)}]"
        if c == 8 and R.random() < 0.3:
            return f"Node.pool[{R.choice(self.ints)} & 7]" if R.random() < 0.5 else f"{self.node(d)}.kids[{R.choice(['i', 'j'])} > 9 ? 0 : 1]"
        if c == 8:
            return f"{self.node(d)}.mesh[{self.index(d)}][{self.index(d)}]"
        if c == 9:
            return f"{self.node(d)}.child()"
        if c == 10:
            return "Node.make()"
        if c == 11:
            return f"{self.node(d)}.pick({self.index(d)})"
        if c == 12:
            return f"((Node) (Object) {self.node(d)})"
        if c == 13:
            return f"({self.cond()} ? {self.node(d)} : {self.node(d)})"
        if c == 14:
            return "((Node) null)" if R.random() < 0.3 else f"helper({self.node(d)})"
        if c == 15:
            return f"new Pair({self.node(d)}, {self.node(d)}).{R.choice(['left', 'right'])}()"
        if c == 16:
            return f"(switch ({self.index(d)}) {{ case 0 -> {self.node(d)}; case 1 -> {self.node(d)}; default -> {self.node(d)}; }})"
        return f"({R.choice(self.nodes)} = {self.node(d)})"

    def base(self, depth=3):
        """A node expression a member can be selected from."""
        n = self.node(depth)
        while n == "((Node) null)":
            n = self.node(depth)
        return n

    def cond(self):
        return R.choice([f"{R.choice(self.ints)} > {R.randrange(4)}", f"{R.choice(self.nodes)} != null",
                         f"{R.choice(self.nodes)} == null", "Node.cursor < 2"])

    def use(self):
        """A statement that dereferences something."""
        n = self.base
        i = self.index
        arrays = [("ints", "int"), ("longs", "long"), ("bytes", "byte"), ("flags", "boolean"), ("chars", "char"),
                  ("shorts", "short"), ("floats", "float"), ("doubles", "double"), ("kids", "Node")]
        c = R.randrange(34)
        t = self.fresh()
        if c == 0:
            return f"{n()}.touch();"
        if c == 1:
            return f"sink += {n()}.v;"
        if c == 2:
            return f"{n()}.v = {i()};"
        if c == 3:
            return f"{n()}.v += {i()};"
        if c == 4:
            field, _ = R.choice(arrays)
            return f"sink += {n()}.{field}[{i()}] == {'null' if field == 'kids' else 'false' if field == 'flags' else '0'} ? 1 : 0;"
        if c == 5:
            field, ty = R.choice(arrays)
            value = {"Node": self.node(1), "boolean": "true"}.get(ty, f"({ty}) 1")
            return f"{n()}.{field}[{i()}] = {value};"
        if c == 6:
            field, _ = R.choice(arrays)
            return f"sink += {n()}.{field}.length;"
        if c == 7:
            return f"synchronized ({n()}.{R.choice(['lock', 'next', 's'])}) {{ sink++; }}"
        if c == 8:
            return f"if ({self.cond()}) throw {n()}.err;"
        if c == 9:
            return f"sink += {n()}.s.length();"
        if c == 10:
            return f"int {t} = {n()}.box; sink += {t};"
        if c == 11:
            return f"long {t} = {n()}.lbox; sink += {t};"
        if c == 12:
            return f"sink += {n()}.color.ordinal();"
        if c == 13:
            return f"switch ({n()}.color) {{ case RED -> sink++; default -> sink--; }}"
        if c == 14:
            return f"switch ({n()}.s) {{ case \"s1\" -> sink++; default -> sink--; }}"
        if c == 15:
            return f"sink += {n()}.grid[{i()}][{i()}];"
        if c == 16:
            return f"{n()}.grid[{i()}][{i()}] += 2;"
        if c == 17:
            return f"for (int {t} : {n()}.ints) sink += {t};"
        if c == 18:
            x = self.fresh()
            return f"{{ NodeFn {t} = {x} -> {x}.{R.choice(['next', 'other'])}; sink += {t}.apply({self.node()}).v; }}"
        if c == 19:
            x, k = self.fresh(), self.fresh()
            return f"{{ IntFn {t} = ({x}, {k}) -> {x}.ints[{k} & 3] + a0.v; sink += {t}.apply({self.node()}, {i()}); }}"
        if c == 20:
            return f"{{ Sup {t} = {n()}::child; sink += {t}.get().v; }}"
        if c == 21:
            x = self.fresh()
            return f"{{ NodeFn {t} = Node::child; sink += {t}.apply({self.node()}).v; }}"
        if c == 22:
            return f"deref({self.node()});"
        if c == 23:
            return f"store({self.node()}, {self.node()});"
        if c == 24:
            return f"sink += twice({self.node()}, {i()});"
        if c == 25:
            return f"{n()}.w += {i()};"
        if c == 26:
            return f"{n()}.box++;"
        if c == 27:
            return f"sink += Node.table[{i()}]; Node.table[{i()}]++;"
        if c == 28:
            return f"sink += java.util.Objects.requireNonNull({self.node()}).v;"
        if c == 29:
            return f"sink += {n()}.s.charAt(0) + {n()}.box.intValue();"
        if c == 30:
            return f"new Holder({n()}).run({self.node()});"
        if c == 31:
            return f"sink += \"\".equals({n()}.s) ? 1 : {n()}.s.hashCode();"
        if c == 32:
            return f"sink += {n()}.getClass().hashCode() * 0;"
        return f"sink += {n()}.next.other.next.other.next.other.v;"

    def stmt(self, depth=2):
        c = R.randrange(16 if depth else 6)
        d = depth - 1
        if c < 4:
            return self.use()
        if c == 4:
            return f"{R.choice(self.nodes)} = {self.node()};"
        if c == 5:
            return R.choice(["Node.cursor = (Node.cursor + 1) & 3;", "Node.cursor = (Node.cursor + 1) & 3;",
                             "i++;", "j += 2;", "i = j & 3;", "j -= 1000;", "pad++;", "i ^= (int) pad;",
                             "sink += b.kids[i++ & 3].v;", "sink += a.kids[++j & 3].v;",
                             "Node.pool[(i = 1)].v++;", "sink += Node.pool[i & 3].v;"])
        if c in (6, 7):
            # A new local, in scope from here on.
            name = self.fresh()
            expr = self.node()
            self.nodes.append(name)
            return f"Node {name} = {expr};"
        if c == 8:
            return f"if ({self.cond()}) {self.block(d)}"
        if c == 9:
            return f"if ({self.cond()}) {self.block(d)} else {self.block(d)}"
        if c == 10:
            k = self.fresh()
            return f"for (int {k} = 0; {k} < 2; {k}++) {self.block(d)}"
        if c == 11:
            return f"try {self.block(d)} catch (NullPointerException e) {{ report(e); {self.stmt(0)} }}"
        if c == 12:
            return f"switch ({self.index()}) {{ case 0 -> {self.block(d)} case 2 -> {self.block(d)} default -> {self.block(d)} }}"
        if c == 13:
            return self.block(d)
        if c == 14:
            name = self.fresh()
            kind, value = R.choice([("long", "7L"), ("double", "2.0"), ("int", "3")])
            return f"{{ {kind} {name} = {value}; sink += (int) {name}; }}"
        return f"try {self.block(d)} finally {{ {self.stmt(0)} }}"

    def block(self, depth):
        saved = list(self.nodes)
        body = " ".join(self.stmt(depth) for _ in range(R.randrange(1, 4)))
        self.nodes = saved
        return "{ " + body + " }"


HELPERS = """
    static int sink;
    static Node a0, b0;
    static Node helper(Node n) { return n == null ? null : n.other; }
    static void deref(Node n) { sink += n.next.v; }
    static void store(Node n, Node m) { n.kids[1] = m.kids[2]; }
    static int twice(Node n, int k) { return n.ints[k & 3] + n.grid[1][k & 3]; }
    static void report(Throwable t) {
        System.out.println(t instanceof NullPointerException ? "NPE " + t.getMessage() : t.getClass().getName());
    }
"""


def method(k):
    instance = R.random() < 0.3
    m = Method(instance)
    body = []
    for _ in range(R.randrange(1, 6)):
        body.append("        " + m.stmt())
    mods = "" if instance else "static "
    return f"    {mods}void m{k}(Node a, Node b, int i, long pad, int j) {{\n" + "\n".join(body) + "\n    }\n", instance


HOLDER = """
class Holder {
    Node held; static int sink;
    Holder(Node n) { held = n; }
    class Inner { int deep(Node n) { return held.next.v + n.other.v; } }
    void run(Node n) { sink += new Inner().deep(n); }
}
"""


def program(classes, methods_each):
    """One program's source: `classes` classes of `methods_each` methods, run three times each."""
    files = [COMMON, HOLDER]
    mains = []
    for c in range(classes):
        methods, calls = [], []
        for k in range(methods_each):
            text, instance = method(k)
            methods.append(text)
            target = "new C%d().m%d" % (c, k) if instance else "m%d" % k
            args = ", ".join(R.choice(["null", "Node.root", "Node.pool[1]", "Node.pool[2]", "Node.root.next"])
                             for _ in range(2))
            calls.append(f"""        for (int round = 0; round < 3; round++) {{
                Node.reset({R.randrange(10000)} + round); a0 = Node.pool[3]; b0 = Node.pool[4];
                System.out.print("C{c}.m{k} ");
                try {{ {target}({args}, {R.randrange(8)}, 1L, {R.randrange(8)}); System.out.println("done"); }} catch (Throwable t) {{ report(t); }}
            }}
    """)
        # One method per call keeps each caller under the JVM's size limit.
        runners = "".join(f"    static void run{k}() {{\n{call}    }}\n" for k, call in enumerate(calls))
        main = "    static void all() {\n" + "".join(f"        run{k}();\n" for k in range(methods_each)) + "    }\n"
        files.append(f"class C{c} {{\n    Node self = Node.pool == null ? null : Node.pool[5];\n" + HELPERS + "".join(methods) + runners + main + "}\n")
        mains.append(f"        C{c}.all();\n")
    files.append("public class P {\n    public static void main(String[] args) {\n" + "".join(mains) + "    }\n}\n")
    return "".join(files)


def differences(seed, brolgac, out):
    """Compiles and runs one seed's program every way, and returns how many runs differ."""
    R.seed(seed)
    folder = out / str(seed)
    folder.mkdir(parents=True)
    source = folder / "P.java"
    source.write_text(program(6, 70))
    differing = 0
    for names, flags in (("numbered", []), ("named", ["-g"])):
        classes = folder / names
        subprocess.run(["javac", *flags, "-d", classes, source], check=True)
        jvm = run(["java", "-cp", classes, "P"])
        compile_ = [brolgac, "-cp", classes, "--main", "P"]
        for build, options in (("optimized", []), ("unoptimized", ["--opt-java=off"]), ("jit", ["--run"])):
            if build == "jit":
                native = run(compile_ + options)
            else:
                binary = folder / f"{names}.{build}"
                subprocess.run(compile_ + options + ["-o", binary], check=True, timeout=600)
                native = run([binary])
            (folder / f"{names}.{build}.out").write_text(native)
            lines = list(difflib.unified_diff(jvm.splitlines(), native.splitlines(), "jvm", build, n=1, lineterm=""))
            print(f"seed {seed} {names} {build}: {'same' if not lines else 'DIFFERS'}")
            if lines:
                differing += 1
                print("\n".join(lines[:20]))
    return differing


def run(command):
    return subprocess.run(command, capture_output=True, text=True, timeout=600).stdout


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("seeds", type=int, nargs="+")
    parser.add_argument("--brolgac", required=True, type=Path)
    parser.add_argument("--out", required=True, type=Path, help="a folder that does not exist yet")
    args = parser.parse_args()
    args.out.mkdir(parents=True)
    differing = sum(differences(seed, args.brolgac.resolve(), args.out.resolve()) for seed in args.seeds)
    print(f"{differing} runs differ")
    return 1 if differing else 0


if __name__ == "__main__":
    sys.exit(main())
