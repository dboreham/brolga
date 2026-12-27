#!/usr/bin/env python3
"""Generates the English and root locale data the library formats with, from CLDR.

  scripts/text_tables.py            write jstdlib/brolga/internal/LocaleData.java and the marked
                                    regions of the classes that hold the arrays
  scripts/text_tables.py --check    confirm the committed files match what the release gives

The data is read from the cached CLDR archive (scripts/upstream.py). No JVM runs and no network is
used; --check reports SKIP when the archive is not cached.

A number or a single string is a constant of LocaleData, which javac copies into the class that reads
it. An array is written into that class itself, between "BEGIN generated" and "END generated" lines:
a method that returned it would stay in the binary beside the copy the optimizer inlines. Strings the Java API documentation or an
RFC spells out, such as Date.toString's day names, stay in the classes that print them. The tests
compare the data with the JVM (tests/fixtures/TextDateFormats.java, UtilCalendars.java and the
java.time text fixtures).
"""

import re
import sys
import textwrap
import xml.etree.ElementTree as ET
from pathlib import Path

sys.dont_write_bytecode = True
sys.path.insert(0, str(Path(__file__).resolve().parent))
import ldml  # noqa: E402
import tables  # noqa: E402
import upstream  # noqa: E402

OUTPUT = tables.ROOT / "jstdlib" / "brolga" / "internal" / "LocaleData.java"
SYMBOLS = tables.ROOT / "classlib" / "src" / "java" / "text" / "DateFormatSymbols.java"
DATE_FORMAT = tables.ROOT / "classlib" / "src" / "java" / "text" / "DateFormat.java"
TEXT_PROVIDER = tables.ROOT / "classlib" / "src" / "java" / "time" / "format" / "SimpleDateTimeTextProvider.java"
STYLE_PROVIDER = tables.ROOT / "classlib" / "src" / "java" / "time" / "format" / "SimpleDateTimeFormatStyleProvider.java"
TEMPLATES = tables.ROOT / "jstdlib" / "java" / "time" / "format" / "LocalizedTemplates.java"
CALENDAR_NAMES = tables.ROOT / "jstdlib" / "java" / "util" / "CalendarNames.java"
SIMPLE_DATE_FORMAT = tables.ROOT / "jstdlib" / "java" / "text" / "SimpleDateFormat.java"
DAY_PERIOD = tables.ROOT / "jstdlib" / "java" / "time" / "format" / "DayPeriod.java"
DAY_PERIOD_RULES = "common/supplemental/dayPeriods.xml"
SUPPLEMENTAL = "common/supplemental/supplementalData.xml"
SOURCES = ["main/root.xml", "main/en.xml", "main/en_001.xml", "main/en_GB.xml",
           "supplemental/supplementalData.xml", "supplemental/dayPeriods.xml"]

DAYS_FROM_SUNDAY = ("sun", "mon", "tue", "wed", "thu", "fri", "sat")
DAYS_FROM_MONDAY = ("mon", "tue", "wed", "thu", "fri", "sat", "sun")
STYLES = ("full", "long", "medium", "short")


def departed(key):
    return next(row["jvm"] for row in tables.departures()["value"] if row["key"] == key)


def calendar(kind="gregorian"):
    return f"dates/calendars/calendar[@type='{kind}']"


def names(locale, field, width, keys, context="format"):
    path = f"{calendar()}/{field}s/{field}Context[@type='{context}']/{field}Width[@type='{width}']/{field}"
    return [ldml.get(locale, f"{path}[@type='{key}']") for key in keys]


def months(locale, width):
    return names(locale, "month", width, range(1, 13))


def check_root_names():
    """The library shows the abbreviated English month and day names for the root locale. CLDR's
    root has them as day names, and has only the placeholders M01 to M12 for months."""
    for width in ("wide", "abbreviated"):
        found = months("root", width)
        assert all(re.fullmatch(r"M\d\d", name) for name in found), found
    assert names("root", "day", "wide", DAYS_FROM_SUNDAY) == names("en", "day", "abbreviated", DAYS_FROM_SUNDAY)


def day_periods(locale, width):
    path = f"{calendar()}/dayPeriods/dayPeriodContext[@type='format']/dayPeriodWidth[@type='{width}']"
    return [ldml.get(locale, f"{path}/dayPeriod[@type='{key}']") for key in ("am", "pm")]


FLEXIBLE_PERIODS = ("midnight", "noon", "morning1", "afternoon1", "evening1", "night1")


def minutes(text):
    hour, minute = text.split(":")
    return int(hour) * 60 + int(minute)


def day_period_rules(locale):
    """Each period's start and end minute of the day, from the rule set that formatting uses. A
    single-minute period (midnight, noon) has the same start and end."""
    root = ET.fromstring(upstream.cldr_file(DAY_PERIOD_RULES))
    for rule_set in root.iter("dayPeriodRuleSet"):
        if rule_set.get("type"):
            continue
        for rules in rule_set.findall("dayPeriodRules"):
            if locale in rules.get("locales").split():
                return {rule.get("type"): (minutes(rule.get("from") or rule.get("at")),
                                           minutes(rule.get("before") or rule.get("at")))
                        for rule in rules.findall("dayPeriodRule")}
    raise AssertionError(f"CLDR has no day period rules for {locale}")


def day_period_names(locale, keys):
    """The format-context names by width: abbreviated, narrow, wide."""
    path = f"{calendar()}/dayPeriods/dayPeriodContext[@type='format']/dayPeriodWidth[@type='{{}}']/dayPeriod[@type='{{}}']"
    return [[ldml.get(locale, path.format(width, key)) for key in keys] for width in ("abbreviated", "narrow", "wide")]


def day_periods_region():
    """English formats with the flexible periods and parses them and AM and PM; the root locale has
    AM and PM only. British English differs from English only in the case of am and pm."""
    english = day_period_rules("en")
    root = day_period_rules("root")
    assert set(english) == set(FLEXIBLE_PERIODS), english
    assert set(root) == {"am", "pm"}, root
    keys = (*FLEXIBLE_PERIODS, "am", "pm")
    english_names = day_period_names("en", keys)
    british_names = day_period_names("en_GB", keys)
    for width in range(3):
        assert british_names[width][:6] == english_names[width][:6]
    # en_001 names AM and PM in the abbreviated and wide widths only, and the JVM gives the narrow
    # width the same text.
    assert british_names[0][6:] == ["am", "pm"] == british_names[2][6:]
    british_names[1][6:] = british_names[0][6:]
    out = comment("    ", "Periods in the order midnight, noon, morning, afternoon, evening, night, AM, PM. A period",
                  "covers the minutes from its start up to its end; midnight and noon cover one minute.")
    for name, rules, order in (("ENGLISH", {**english, **{k: root[k] for k in ("am", "pm")}}, keys),
                               ("ROOT", root, ("am", "pm"))):
        out.append(f"    private static final int[] {name}_STARTS = {{{', '.join(str(rules[k][0]) for k in order)}}};")
        out.append(f"    private static final int[] {name}_ENDS = {{{', '.join(str(rules[k][1]) for k in order)}}};")
    out += comment("    ", "Names by width: abbreviated, narrow, wide, each in the order of the periods.")
    for name, rows in (("ENGLISH", english_names), ("BRITISH", british_names),
                       ("ROOT", day_period_names("root", ("am", "pm")))):
        out.append(f"    private static final String[][] {name}_NAMES = {{")
        for row in rows:
            out += wrapped("", row, "        ", ",")
        out.append("    };")
    return out


def eras(locale, width, keys=(0, 1), kind="gregorian"):
    return [ldml.get(locale, f"{calendar(kind)}/eras/{width}/era[@type='{key}']") for key in keys]


def style_patterns(locale, field, kind="gregorian"):
    path = f"{calendar(kind)}/{field}Formats/{field}FormatLength[@type='{{}}']/{field}Format/pattern"
    return [ldml.get(locale, path.format(style)) for style in STYLES]


def symbol(name):
    """A number symbol, which the root and English locales share."""
    values = {ldml.get(locale, f"numbers/symbols[@numberSystem='latn']/{name}") for locale in ("root", "en")}
    assert len(values) == 1, (name, values)
    return values.pop()


def number_pattern(locale, kind):
    return ldml.get(locale, f"numbers/{kind}Formats[@numberSystem='latn']/{kind}FormatLength/{kind}Format/pattern")


def currency(locale, code, field):
    return ldml.lookup(locale, f"numbers/currencies/currency[@type='{code}']/{field}")


def currency_numbers(code):
    """A currency's fraction digits and its ISO 4217 numeric code."""
    data = ET.fromstring(upstream.cldr_file(SUPPLEMENTAL))
    digits = {info.get("iso4217"): int(info.get("digits")) for info in data.find("currencyData/fractions")}
    numeric = next(int(e.get("numeric")) for e in data.iter("currencyCodes") if e.get("type") == code)
    return digits.get(code, digits["DEFAULT"]), numeric


def region_codes():
    """Territories with number data in the pinned CLDR supplemental table."""
    data = ET.fromstring(upstream.cldr_file(SUPPLEMENTAL))
    territories = data.find("territoryInfo")
    assert territories is not None
    return sorted({entry.get("type") for entry in territories.findall("territory")
                   if re.fullmatch(r"[A-Z]{2}", entry.get("type", ""))})


def currency_codes():
    data = ET.fromstring(upstream.cldr_file(SUPPLEMENTAL))
    return sorted({entry.get("type") for entry in data.iter("currencyCodes")
                   if re.fullmatch(r"[A-Z]{3}", entry.get("type", ""))})


REGION_PROBE = tables.ROOT / "tests/status/locale-region-probe.tsv"
CURRENCY_PROBE = tables.ROOT / "tests/status/currency-codes-jvm.txt"
REGION_FIXTURE = tables.ROOT / "tests/fixtures/CurrencyRegionNumbers.java"


def region_probe():
    rows = [line.split("|") for line in REGION_PROBE.read_text().splitlines() if not line.startswith("#")]
    assert [row[0] for row in rows] == region_codes()
    assert all(len(row) == 8 + len(PROBED_SYMBOLS) for row in rows)
    return rows


# The columns after the eighth, in the order LocaleRegionProbe.java writes them.
PROBED_SYMBOLS = ("zero", "group", "decimal", "permill", "percent", "digit", "pattern-separator", "nan",
                  "infinity", "minus", "monetary-decimal", "exponent", "monetary-group")
# The symbols the English rows have, escaped as the probe writes them.
ENGLISH_SYMBOLS = ("0", ",", ".", "\\u2030", "%", "#", ";", "NaN", "\\u221E", "-", ".", "E", ",")


def other_region(row):
    return row[1:5] != ["1,234.5", ",", ".", "25%"]


def small_exponent_regions(rows):
    """Regions the library formats with whose exponent symbol is `e`. No other symbol of one differs."""
    found = []
    for row in rows:
        if other_region(row):
            continue
        differing = {name: value for name, value, english
                     in zip(PROBED_SYMBOLS, row[8:], ENGLISH_SYMBOLS) if value != english}
        assert differing in ({}, {"exponent": "e"}), (row[0], differing)
        if differing:
            found.append(row[0])
    return found


def jvm_currency_codes():
    codes = CURRENCY_PROBE.read_text().splitlines()[1].split()
    assert codes == sorted(set(codes))
    cldr = set(currency_codes())
    assert cldr - set(codes) == {"CNH", "UYW"}
    return codes


def packed_codes(codes):
    return " " + " ".join(codes) + " "


def array(values):
    return "{" + ", ".join(tables.quoted(v) for v in values) + "}"


def wrapped(start, values, indent, end=";"):
    """An array initializer after `start`, broken before it passes 110 columns."""
    lines = [indent + start + "{"]
    for at, value in enumerate(values):
        item = tables.quoted(value) + ("," if at + 1 < len(values) else "}" + end)
        if len(lines[-1]) + len(item) + 1 > 110:
            lines.append(indent + "    " + item)
        else:
            lines[-1] += item if lines[-1].endswith("{") else " " + item
    return lines


def field(name, values):
    return wrapped(f"private static final String[] {name} = ", values, "    ")


def comment(indent, *lines):
    return [f"{indent}// {line}".rstrip() for line in lines]


def assignment(name, values, indent):
    """`name = new String[] {...};` on one line, or with the elements together on the next line, or
    else filled from the first line, the first of these that stays within 110 columns."""
    start = f"{name} = new String[] "
    line = f"{indent}{start}{array(values)};"
    if len(line) <= 110:
        return [line]
    rest = f"{indent}    {array(values)[1:]};"
    if len(rest) <= 110:
        return [f"{indent}{start}{{", rest]
    return wrapped(start, values, indent)


def symbols_region():
    """The names in the constructor of DateFormatSymbols, in the shapes its documentation gives: a
    13th month and an empty day before Sunday. The constructor itself says whether the locale is
    the root one, which has only the short month and day names."""
    ampms = day_periods("en", "abbreviated")
    assert day_periods("root", "abbreviated") == ["AM", "PM"], "CLDR's root day periods changed"
    short_months = [*months("en", "abbreviated"), ""]
    short_weekdays = ["", *names("en", "day", "abbreviated", DAYS_FROM_SUNDAY)]
    indent = "        "
    inner = indent + "    "
    return [*assignment("ampms", ampms, indent),
            *assignment("shortMonths", short_months, indent),
            *assignment("shortWeekdays", short_weekdays, indent),
            f"{indent}if (root) {{",
            f"{inner}// The root locale has no longer names than the short ones.",
            *assignment("eras", eras("root", "eraAbbr"), inner),
            f"{inner}months = shortMonths;",
            f"{inner}weekdays = shortWeekdays;",
            f"{indent}}} else {{",
            *assignment("eras", eras("en", "eraAbbr"), inner),
            *assignment("months", [*months("en", "wide"), ""], inner),
            *assignment("weekdays", ["", *names("en", "day", "wide", DAYS_FROM_SUNDAY)], inner),
            f"{indent}}}"]


def style_patterns_region():
    out = comment("    ", "brolgac: the root and English style patterns, in place of TeaVM's CLDR tables. Rows are",
                  "the date and the time patterns, each FULL, LONG, MEDIUM, SHORT.")
    out += ["    private static final int DATE = 0;", "    private static final int TIME = 1;"]
    for name, locale in (("ROOT_PATTERNS", "root"), ("ENGLISH_PATTERNS", "en")):
        out.append(f"    private static final String[][] {name} = {{")
        out += [f"        {array(style_patterns(locale, kind))}," for kind in ("date", "time")]
        out.append("    };")
    return out


def date_time_separator(locale):
    """What the locale puts between a date and a time, which is the same for every style and for
    both sets of date patterns. It goes into a pattern unquoted, so it holds no pattern letters."""
    joiners = {p for kind in ("gregorian", "generic") for p in style_patterns(locale, "dateTime", kind)}
    assert len(joiners) == 1, (locale, joiners)
    found = re.fullmatch(r"\{1\}([ ,]+)\{0\}", joiners.pop())
    assert found, locale
    return found.group(1)


def style_provider_region():
    """java.time's FormatStyle patterns."""
    locales = ("root", "en", "en_GB")
    out = comment("    ", "Rows are the root locale, English and British English. Columns are FULL, LONG, MEDIUM,",
                  "SHORT. The generic dates are those of every calendar that names its era.")
    for name, field, kind in (("ISO_DATES", "date", "gregorian"), ("GENERIC_DATES", "date", "generic"),
                              ("TIMES", "time", "gregorian")):
        out.append(f"    private static final String[][] {name} = {{")
        for locale in locales:
            out += wrapped("", style_patterns(locale, field, kind), "        ", ",")
        out.append("    };")
    for locale in locales:
        assert style_patterns(locale, "time", "generic") == style_patterns(locale, "time"), locale
    separators = [date_time_separator(locale) for locale in locales]
    out.append(f"    private static final String[] DATE_TIME_SEPARATORS = {array(separators)};")
    return out


# The template tables: the locale chain each row reads, and the region whose hour cycle it uses.
TEMPLATE_ROWS = (("root", "001"), ("en", "US"), ("en_GB", "GB"), ("en_001", "GB"))


def available_formats(locale, calendar_major=False):
    """Skeleton to pattern, as the JDK resolves them for the ISO calendar: each file from root to
    the most specific gives its generic calendar's formats, then its Gregorian ones over them. For
    the calendars the JDK names itself, every file's generic formats come first and then every
    file's Gregorian ones. Alternative forms are left out, so the narrow no-break space stays in
    the English time patterns."""
    found = {}
    steps = [(name, kind) for name in reversed(ldml.CHAINS[locale]) for kind in ("generic", "gregorian")]
    if calendar_major:
        steps.sort(key=lambda step: step[1] != "generic")
    for name, kind in steps:
        path = f"dates/calendars/calendar[@type='{kind}']/dateTimeFormats/availableFormats"
        for calendar in ldml.tree(name).iterfind(path):
            for item in calendar.findall("dateFormatItem"):
                if not item.get("alt"):
                    found[item.get("id")] = item.text
    return found


def hour_letters(region):
    """The hour letter a template's `j` and `C` stand for, alone and beside a day period. The
    day period needs a 12-hour pattern, which a region that allows `hB` offers."""
    data = ET.fromstring(upstream.cldr_file(SUPPLEMENTAL))
    row = next(h for h in data.iter("hours") if region in h.get("regions").split())
    preferred = row.get("preferred")
    return preferred, "h" if "hB" in row.get("allowed").split() else preferred


def template_region():
    """The available formats of the root locale, English and British English, for
    DateTimeFormatter.ofLocalizedPattern."""
    out = comment("    ", "Each row is skeleton, pattern pairs for the root locale, English and British English, and",
                  "then the English the British locale reads when a template pairs a day period with `j` or `C`.",
                  "A calendar's formats lie over the generic calendar's, and a locale's over its parent's. The",
                  "hour letters are the ones `j` and `C` stand for, alone and beside a day period.")
    out.append("    private static final String[][] FORMATS = {")
    for locale, _ in TEMPLATE_ROWS:
        formats = available_formats(locale)
        out += wrapped("", [text for pair in formats.items() for text in pair], "        ", ",")
    out.append("    };")
    out += comment("    ", "The patterns that differ for the JDK's own calendars (Gregorian, Japanese, Buddhist, Minguo,",
                   "and the Hijrah calendars Umm al-Qura and civil), by row.")
    out.append("    private static final String[][] OWN_CALENDAR_FORMATS = {")
    for locale, _ in TEMPLATE_ROWS:
        iso = available_formats(locale)
        own = available_formats(locale, calendar_major=True)
        assert own.keys() == iso.keys(), locale
        differing = [text for key, pattern in own.items() if pattern != iso[key] for text in (key, pattern)]
        out += wrapped("", differing, "        ", ",") if differing else ["        {},"]
    out.append("    };")
    letters = [hour_letters(region) for _, region in TEMPLATE_ROWS]
    out.append(f"    private static final String HOUR = {tables.quoted(''.join(a for a, _ in letters))};")
    out.append(f"    private static final String HOUR_WITH_DAY_PERIOD = {tables.quoted(''.join(b for _, b in letters))};")
    return out


def text_provider_region():
    japanese = range(232, 237)
    japanese_eras = eras("root", "eraAbbr", japanese, "japanese")
    japanese_narrow = eras("root", "eraNarrow", japanese, "japanese")
    # What a chronology of this calendar type that is not built in calls era 0.
    common_era = eras("root", "eraAbbr", (1,))
    hijrah = eras("root", "eraAbbr", (0,), "islamic")
    out = comment("    ", "There are three sets of text: the root locale, British English, and English with or without",
                  "the US. Any other locale throws, because the library has no text for it. A style left out of",
                  "a table has no text, so the formatter prints the number, as the JDK does.")
    for name, values in (
            ("MONTHS", months("en", "wide")),
            ("MONTHS_SHORT", months("en", "abbreviated")),
            ("MONTHS_SHORT_GB", months("en_GB", "abbreviated")),
            ("MONTHS_NARROW", months("en", "narrow")),
            ("DAYS", names("en", "day", "wide", DAYS_FROM_MONDAY)),
            ("DAYS_SHORT", names("en", "day", "abbreviated", DAYS_FROM_MONDAY)),
            ("DAYS_NARROW", names("en", "day", "narrow", DAYS_FROM_MONDAY)),
            ("AMPM", day_periods("en", "abbreviated")),
            ("AMPM_NARROW", day_periods("en", "narrow")),
            ("AMPM_GB", day_periods("en_GB", "abbreviated")),
            ("ERAS_ROOT", eras("root", "eraAbbr")),
            ("ERAS", eras("en", "eraNames")),
            ("ERAS_SHORT", eras("en", "eraAbbr")),
            ("ERAS_NARROW", eras("en", "eraNarrow")),
            ("QUARTERS", names("en", "quarter", "wide", range(1, 5))),
            ("QUARTERS_SHORT", names("en", "quarter", "abbreviated", range(1, 5)))):
        out += field(name, values)
    out.append("")
    out += comment("    ", "Era names of the non-ISO chronologies. Every style has text, the standalone ones included.",
                   "Japanese and Thai Buddhist names are the same in all four locales; Minguo's root",
                   "names differ from its English ones. Lenient parsing never matches a narrow name in these",
                   "chronologies.")
    for name, values in (
            ("JAPANESE_ERAS", japanese_eras),
            ("JAPANESE_ERAS_NARROW", japanese_narrow),
            ("THAI_BUDDHIST_ERAS", [departed("buddhist-era-before"), *eras("en", "eraAbbr", (0,), "buddhist")]),
            ("MINGUO_ERAS_ROOT", eras("root", "eraAbbr", kind="roc")),
            ("MINGUO_ERAS", eras("en", "eraAbbr", kind="roc"))):
        out += field(name, values)
    out.append("")
    out += comment("    ", "Era names of chronologies that are not built in, from the calendar type they report, as",
                   "user-defined chronologies print them on OpenJDK 25 in the root and US locales. Eras count",
                   "from 0, so the Japanese names start at 1, unlike the built-in Japanese chronology's. A type",
                   "with no names here has none in any locale probed (root, US, Japan, Germany), so the number",
                   "prints.")
    for name, values in (
            ("TYPE_JAPANESE_ERAS", common_era + japanese_eras),
            ("TYPE_JAPANESE_ERAS_NARROW", common_era + japanese_narrow),
            ("TYPE_ISLAMIC_ERAS", ["", *hijrah])):
        out += field(name, values)
    return out


def calendar_names_region():
    """Calendar's styles in the order SHORT, LONG, NARROW."""
    fields = (
        ("ERA", [eras("en", "eraAbbr"), eras("en", "eraNames"), eras("en", "eraNarrow")]),
        ("MONTH", [months("en", w) for w in ("abbreviated", "wide", "narrow")]),
        ("DAY_OF_WEEK", [names("en", "day", w, DAYS_FROM_SUNDAY) for w in ("abbreviated", "wide", "narrow")]),
        ("AM_PM", [day_periods("en", w) for w in ("abbreviated", "abbreviated", "narrow")]),
    )
    out = []
    for name, rows in fields:
        out.append(f"    private static final String[][] {name} = {{")
        for row in rows:
            out += wrapped("", row, "        ", ",")
        out.append("    };")
    return out


def long_eras_region():
    return ["    /** English long era names, which parsing accepts beside the symbols' short ones. */",
            f"    private static final String[] LONG_ERAS = {array(eras('en', 'eraNames'))};"]


REGIONS = ((SYMBOLS, "symbols", symbols_region),
           (DATE_FORMAT, "style-patterns", style_patterns_region),
           (TEXT_PROVIDER, "text-tables", text_provider_region),
           (STYLE_PROVIDER, "localized-patterns", style_provider_region),
           (TEMPLATES, "localized-templates", template_region),
           (CALENDAR_NAMES, "calendar-names", calendar_names_region),
           (SIMPLE_DATE_FORMAT, "long-eras", long_eras_region),
           (DAY_PERIOD, "day-periods", day_periods_region))


def with_region(path, name, lines):
    """The file with one marked region rewritten."""
    text = path.read_text()
    for marker in ("BEGIN", "END"):
        found = len(re.findall(rf"^[ \t]*// {marker} generated: {name}\n", text, re.M))
        assert found == 1, f"{path} has {found} {marker} markers for region {name}"
    begin = re.search(rf"^([ \t]*)// BEGIN generated: {name}\n", text, re.M)
    indent = begin.group(1)
    end = text.index(f"{indent}// END generated: {name}\n", begin.end())
    header = comment(indent, "Written by scripts/text_tables.py; do not edit.",
                     *(wrapped_line for line in upstream.header([(upstream.CLDR, SOURCES)])
                       for wrapped_line in textwrap.wrap(line, 96, break_long_words=False)))
    return text[:begin.end()] + "\n".join(header + lines) + "\n" + text[end:]


def constant(name, value):
    if isinstance(value, int):
        return f"    public static final int {name} = {value};\n"
    return f"    public static final String {name} = {tables.quoted(value)};\n"


def character(name, value):
    assert len(value) == 1, (name, value)
    escaped = value if " " <= value <= "~" and value not in "'\\" else f"\\u{ord(value):04x}"
    return f"    public static final char {name} = '{escaped}';\n"


def constants():
    out = ["    // Number symbols and patterns, the same for the root and English locales but where named.\n"]
    for name, value in (("DECIMAL_SEPARATOR", symbol("decimal")), ("GROUPING_SEPARATOR", symbol("group")),
                        ("PERCENT", symbol("percentSign")), ("PER_MILL", symbol("perMille")),
                        ("MINUS_SIGN", symbol("minusSign")), ("PATTERN_SEPARATOR", symbol("list"))):
        out.append(character(name, value))
    out.append(constant("EXPONENT_SEPARATOR", symbol("exponential")))
    out.append(constant("INFINITY", symbol("infinity")))
    out.append(constant("NOT_A_NUMBER", symbol("nan")))
    for kind in ("decimal", "percent"):
        values = {number_pattern(locale, kind) for locale in ("root", "en")}
        assert len(values) == 1, values
        out.append(constant(f"{kind.upper()}_PATTERN", values.pop()))
    out.append(constant("CURRENCY_PATTERN", number_pattern("en", "currency")))
    out.append(constant("ROOT_CURRENCY_PATTERN", number_pattern("root", "currency")))
    rows = region_probe()
    out.append("\n    // OpenJDK 25 probe over the CLDR 47 territory list.\n")
    out.append(constant("CURRENCY_CODES", packed_codes(jvm_currency_codes())))
    out.append(constant("NUMBER_OTHER_REGIONS", packed_codes(
        row[0].lower() for row in rows if other_region(row))))
    out.append(constant("SMALL_EXPONENT_REGIONS", packed_codes(
        code.lower() for code in small_exponent_regions(rows))))
    out.append(constant("USD_ROOT_SYMBOL_REGIONS", packed_codes(
        row[0].lower() for row in rows if row[5] == "US$")))
    out.append(constant("USD_CODE_SYMBOL_REGIONS", packed_codes(
        row[0].lower() for row in rows if row[5] == "USD")))
    out.append(constant("USD_CURRENCY_REGIONS", packed_codes(
        row[0].lower() for row in rows if row[6] == "USD")))
    out.append(constant("SELECTED_DOLLAR_REGIONS", packed_codes(
        row[0].lower() for row in rows if row[6] not in ("USD", "XXX") and row[7] == "$")))
    out.append(constant("SELECTED_DOLLAR_CURRENCIES", packed_codes(
        row[0].lower() + row[6] for row in rows if row[6] not in ("USD", "XXX") and row[7] == "$")))
    out.append("\n    // Currencies. A symbol is the English one, or the root locale's for other languages.\n")
    for code in ("USD", "XXX"):
        digits, numeric = currency_numbers(code)
        if code == "XXX":
            digits = departed("XXX-fraction-digits")
        out.append(constant(f"{code}_FRACTION_DIGITS", digits))
        out.append(constant(f"{code}_NUMERIC_CODE", numeric))
        # CLDR's root names no currency; the JVM shows the English name there.
        out.append(constant(f"{code}_NAME", currency("en", code, "displayName")))
        out.append(constant(f"{code}_SYMBOL", currency("en", code, "symbol")))
        if code == "XXX":
            # Currency gives this one symbol for every locale.
            assert currency("root", code, "symbol") == currency("en", code, "symbol")
        else:
            out.append(constant(f"{code}_ROOT_SYMBOL", currency("root", code, "symbol")))
    display = "localeDisplayNames"
    out.append("\n    // Locale display names.\n")
    out.append(constant("ENGLISH_LANGUAGE_NAME", ldml.get("en", f"{display}/languages/language[@type='en']")))
    out.append(constant("UNITED_STATES_NAME", ldml.get("en", f"{display}/territories/territory[@type='US']")))
    assert ldml.get("en", f"{display}/localeDisplayPattern/localePattern") == "{0} ({1})"
    return "".join(out)


def region_fixture():
    rows = region_probe()
    regions = " ".join(row[0] for row in rows)
    other = packed_codes(row[0] for row in rows if other_region(row))
    dollar = packed_codes(row[0] for row in rows
                          if row[6] not in ("USD", "XXX") and row[7] == "$")
    dollar_codes = " ".join(row[0] + ":" + row[6] for row in rows
                            if row[6] not in ("USD", "XXX") and row[7] == "$")
    return '''// Generated by scripts/text_tables.py from CLDR 47 regions and the OpenJDK 25 probe.
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.text.NumberFormat;
import java.util.Locale;
import java.util.Scanner;

public class CurrencyRegionNumbers {
    interface Call { Object run(); }

    private static void show(String kind, String label, Locale locale, Call call) {
        try {
            System.out.println("[" + kind + "] " + label + " | " + call.run());
        } catch (UnsupportedOperationException e) {
            String message = e.getMessage();
            System.out.println("[" + kind + "] " + label + " | "
                    + (message != null && message.contains(locale.toString())
                            && message.contains("Unicode key rg")
                            ? "THROWS UnsupportedOperationException" : "WRONG EXCEPTION MESSAGE"));
        } catch (RuntimeException e) {
            System.out.println("[" + kind + "] " + label + " | " + e.getClass().getSimpleName());
        }
    }

    public static void main(String[] args) {
        String regions = "@@REGIONS@@";
        String other = "@@OTHER@@";
        String dollar = "@@DOLLAR@@";
        String dollarCodes = "@@DOLLAR_CODES@@";
        for (String region : regions.split(" ")) {
            Locale locale = Locale.forLanguageTag("en-US-u-rg-" + region.toLowerCase(Locale.ROOT) + "zzzz");
            String kind = other.contains(" " + region + " ") ? "M" : "N";
            show(kind, region + " number", locale,
                    () -> NumberFormat.getNumberInstance(locale).format(1234.5));
            show(kind, region + " decimal", locale,
                    () -> new DecimalFormatSymbols(locale).getDecimalSeparator());
            show(kind, region + " scanner", locale,
                    () -> new Scanner("1,234.5").useLocale(locale).nextDouble());
            show(kind, region + " exponent", locale,
                    () -> new DecimalFormat("0.0E0", new DecimalFormatSymbols(locale)).format(12345));
            if (dollar.contains(" " + region + " ")) {
                show("N", region + " selected symbol", locale,
                        () -> new DecimalFormatSymbols(locale).getCurrencySymbol());
                show("N", region + " selected price", locale,
                        () -> new DecimalFormat("\\u00a40", new DecimalFormatSymbols(locale)).format(2));
            }
        }
        for (String entry : dollarCodes.split(" ")) {
            String[] parts = entry.split(":");
            Locale locale = Locale.forLanguageTag("en-US-u-cu-" + parts[1].toLowerCase(Locale.ROOT)
                    + "-rg-" + parts[0].toLowerCase(Locale.ROOT) + "zzzz");
            show("N", entry + " matching symbol", locale,
                    () -> new DecimalFormatSymbols(locale).getCurrencySymbol());
            show("N", entry + " matching price", locale,
                    () -> new DecimalFormat("\\u00a40", new DecimalFormatSymbols(locale)).format(2));
        }
    }
}
'''.replace("@@REGIONS@@", regions).replace("@@OTHER@@", other).replace("@@DOLLAR@@", dollar).replace("@@DOLLAR_CODES@@", dollar_codes)


def generate():
    check_root_names()
    comment_block = upstream.javadoc([
        "The numbers and single strings of the root and English locales that the library formats with.", "",
        "Generated by scripts/text_tables.py; do not edit.",
        *upstream.header([(upstream.CLDR, SOURCES)])])
    text = (f"package brolga.internal;\n\n{comment_block}public final class LocaleData {{\n{constants()}\n"
            f"    private LocaleData() {{\n    }}\n}}\n")
    return {OUTPUT: text.encode(), REGION_FIXTURE: region_fixture().encode(),
            **{path: with_region(path, name, region()).encode() for path, name, region in REGIONS}}


WHAT = ("scripts/text_tables.py", f"locale data (CLDR {upstream.CLDR.version})")


def check():
    return tables.check(generate, WHAT)


if __name__ == "__main__":
    if sys.argv[1:] == ["--regions"]:
        print(" ".join(region_codes()))
        sys.exit(0)
    if sys.argv[1:] == ["--currency-codes"]:
        print(" ".join(currency_codes()))
        sys.exit(0)
    sys.exit(tables.main(__doc__, generate, WHAT))
