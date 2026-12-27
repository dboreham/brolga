# 0232: A list format reads back the list it wrote

- Status: adopted
- Date: 2026-12-25
- Issues: #787, #841

## Decision

`ListFormat.parse` looks for lists whose elements contain no text of any pattern and which format as the given text. An empty element counts. Only a list that writes all the remaining text counts.

- One such list is the result, also where Java 25 reads another.
- Two or more end in a `ParseException`.
- With none, the text is read as Java 25 reads it, for a locale's patterns and for custom patterns whose delimiters cannot overlap. Any other text ends in a `ParseException`. A reading of more than 10,000 elements throws `IllegalArgumentException`, as on Java 25. For a program's own patterns whose separators can overlap, readings of every length are counted, so a text can end in a `ParseException` although only one of its readings stays below that limit. With nothing between two elements in a custom pattern, only the one list that writes the text is returned. A few texts that Java reads without an empty element are refused too: for a locale's patterns, some with two end delimiters between empty pieces; for custom patterns, a leading start delimiter followed by a middle and then an end delimiter, a middle delimiter after the end delimiter, and delimiters after the text that ends a list.

A custom pattern takes bare placeholders only: `{0}` and `{1}`, and `{2}` in the pattern for three. `getInstance(String[])` throws `IllegalArgumentException`, naming the pattern, for a placeholder with a type or style and for any other index.

## Context

The documentation of `ListFormat` gives no round-trip guarantee when delimiters are ambiguous, and it does not say which list such a text stands for. In US English, `1, 2, , and 4` is what `format` writes for `1`, `2`, an empty text and `4`. Java 25 reads three elements from it, the second of them `2, `.

For patterns the documentation says "Each pattern contains "{0}" and "{1}" (and "{2}" for the three element pattern) placeholders". Java 25 accepts more than that in some of the five patterns and not in others.

## Evidence

- `ListParseCategories` walks delimiters that contain, equal and overlap each other, text before and after, one to five elements, and empty elements. Its 100 lines that differ from Java 25 are in `ListParseCategories.differs`.
- `ListElements` tries every documented type and style in all five patterns, and `ListGrammar` the rest of the grammar. 171 and 102 lines differ, each listed.
- With elements that have types, a program with a custom pattern that calls `parse` was 11.9 MB. With bare placeholders it is 5.2 MB.
- `ListParseEdges` walks delimiters at the start, at the end, doubled and alone; 197 lines differ, 102 refusals and 95 lists that `format` writes as the text.
- 1.6 million random texts were read by the compiled library and by Java 25, a quarter of them with the patterns of US English and of no language, the rest with custom patterns made of six characters, so most of their delimiters overlap. Every list that differed from Java's formats as the text. With the two locales 88% of the answers were the same, 12% were another list that `format` writes as the text, and 0.1% were refusals. The texts were made to be ambiguous.
- `ListParseWhole` (360 lines differ), `ListParseSeparators` (637) and `ListParseLimit` (none) walk closing text, empty delimiters and the limit.

## Given up

- Java's answer for a text that has another reading there.
- Some texts whose elements contain a delimiter, which Java reads and `parse` refuses.
- Types and styles inside custom list patterns. A program formats such elements itself and passes the texts.
- A text whose only list has 10,000 elements can be refused, because longer readings, which the limit forbids, are counted too.
- Parsing a long text without separators with a program's own patterns takes quadratic time: about 0.7 s for 8,000 characters.

## Reopening

A program that needs Java's reading of an ambiguous text, or a later version of the documentation that defines it.
