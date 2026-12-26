#!/usr/bin/env python3
"""Runs the text of ZoneTable.Reader's rule methods on the JVM against the bytes the JVM's own
serialization writes for ZoneOffsetTransitionRule, including the forms no zone in the table uses.

Run: python3 tests/probes/LibZoneRuleRoundTrip.py OUTPUT_DIR
"""

import subprocess
import sys
from pathlib import Path

root = Path(__file__).resolve().parent.parent.parent
source = (root / "jstdlib/brolga/internal/ZoneTable.java").read_text()
start = source.index("        ZoneOffsetTransitionRule rule() {")
methods = source[start:source.rindex("    }\n}")]

program = """
import java.io.*;
import java.time.*;
import java.time.zone.*;

public class RoundTrip {
    final byte[] bytes; int at;
    RoundTrip(byte[] b, int a) { bytes = b; at = a; }
    int i32() {
        int v = 0;
        for (int i = 0; i < 4; i++) v = v << 8 | bytes[at++] & 0xFF;
        return v;
    }
""" + methods + """
    public static void main(String[] args) throws Exception {
        int[] offsets = {0, 3600, -3600, 1, 19800, 30 * 60, 64800, -64800, 37};
        LocalTime[] times = {LocalTime.MIDNIGHT, LocalTime.of(2, 0), LocalTime.of(23, 0), LocalTime.of(0, 1), LocalTime.of(23, 59, 59)};
        int count = 0, bad = 0;
        for (Month month : Month.values())
        for (int dom : new int[] {-28, -1, 1, 8, 31})
        for (DayOfWeek dow : new DayOfWeek[] {null, DayOfWeek.MONDAY, DayOfWeek.SUNDAY})
        for (int t = 0; t <= times.length; t++)
        for (ZoneOffsetTransitionRule.TimeDefinition def : ZoneOffsetTransitionRule.TimeDefinition.values())
        for (int std : offsets)
        for (int step : new int[] {0, 1800, 3600, -3600, 7200, 5}) {
            boolean end = t == times.length;
            int before = Math.clamp(std + step, -64800, 64800);
            int after = Math.clamp(std + (step == 0 ? 3600 : 0), -64800, 64800);
            var rule = ZoneOffsetTransitionRule.of(month, dom, dow, end ? LocalTime.MIDNIGHT : times[t], end, def,
                    ZoneOffset.ofTotalSeconds(std), ZoneOffset.ofTotalSeconds(before), ZoneOffset.ofTotalSeconds(after));
            var sink = new ByteArrayOutputStream();
            try (var out = new ObjectOutputStream(sink)) { out.writeObject(rule); }
            byte[] s = sink.toByteArray();
            // The serial data is the last block: 0x77, its length, the type byte 3, the fields, 0x78.
            int p = s.length - 3;
            while (!((s[p] == 0x77) && p + 2 + (s[p + 1] & 0xFF) == s.length - 1 && s[p + 2] == 3)) p--;
            var in = new RoundTrip(s, p + 3);
            count++;
            if (!in.rule().equals(rule) || in.at != s.length - 1) bad++;
        }
        System.out.println(count + " rules, " + bad + " read differently");
    }
}
"""
out = Path(sys.argv[1])
out.mkdir(parents=True, exist_ok=True)
(out / "RoundTrip.java").write_text(program)
subprocess.run(["javac", "-proc:none", "-d", str(out), str(out / "RoundTrip.java")], check=True)
subprocess.run(["java", "-cp", str(out), "RoundTrip"], check=True)
