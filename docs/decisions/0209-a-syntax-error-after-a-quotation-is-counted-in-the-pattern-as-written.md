# 0209: A syntax error after a quotation is counted in the pattern as written

- Status: adopted by the owner on 2026-12-24
- Date: 2026-12-24
- Issue: #37, #695

## Decision

`PatternSyntaxException.getIndex` and the caret under the message point into the pattern as the program wrote it, also when a `\Q…\E` quotation stands before the error. A message that names an unknown character property gives the name as written, too. The regex battery allows a difference in the index and in that name, for patterns with a quotation. It pins the number of such cases. This follows decision 0210.

## Evidence

`getIndex` returns "the approximate index in the pattern of the error", and `getPattern` returns the pattern as given.

| Pattern | Error | OpenJDK 25 | Here |
| --- | --- | ---: | ---: |
| `a\Q\E)` | the `)` | 0 | 4 |
| `ab\Q.\E)` | the `)` | 3 | 6 |
| `\Q\E\x{` | the end | 2 | 6 |
| `\Qhello.world\E)` | the `)` | 11 | 14 |

Without a quotation, both report the position right before a `)` that closes nothing: 1 for `ab)`. After `\Qhello.world\E`, OpenJDK's caret stands under the second `l` of the quoted text. Ours stands right before the `)`.

For `\p{\QNo.Such\E}`, OpenJDK's message names the property `No\.Such`. Ours names `No.Such`.

Of the 53,835 cases of the battery, 7,110 differ in the index alone. In 4 more, the name in an unknown-property message differs too.

The parser used to match these numbers by rewriting the pattern before it parsed it. The comparison with OpenJDK's source flagged that method, and it was written again from the documentation (decision 0177).

## What is given up

A program that computes with the index of a syntax error gets another number for such patterns, and one that compares the message of an unknown property gets another text.

The new parser also refuses a quotation inside the second escape of a surrogate pair (`\ud83d\u\Qde00\E`). OpenJDK accepts it there and refuses it inside every other escape. Under `COMMENTS`, `\ud83d\ ude00` is a high surrogate, a blank and the text `ude00`, because a backslash before a blank is an escaped blank everywhere. OpenJDK reads it as one character.

## What would reopen it

A program that depends on the number or on the name.
