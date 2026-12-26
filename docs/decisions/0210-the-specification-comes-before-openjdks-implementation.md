# 0210: The specification comes before OpenJDK's implementation

- Status: adopted by the owner on 2026-12-24
- Date: 2026-12-24
- Issue: #37

## Decision

The library follows what the JDK API documentation, the JLS and the JVMS say. Where OpenJDK's result is only a side effect of how it is written, and the documentation allows another one, the library may give the other one. Matching every bug of OpenJDK is not a goal.

- What the documentation fixes is matched exactly.
- Where the documentation is silent and programs are known to depend on OpenJDK's result, the library matches it. The iteration order of `HashMap` is the example (decision 0005).
- Every known difference is listed on the status page with the sentence of the documentation that allows it, and a probe or test that shows it. A test that compares with the JVM allows the listed difference and nothing else.
- A result that the documentation rules out is a defect, whatever OpenJDK does.

## Context

The JVM is the oracle for expected values (principle 7), and a program that builds here behaves the same on OpenJDK apart from what the status page lists (principle 11). Neither says what to do when OpenJDK's result looks like an accident. The index of a regex syntax error after a quotation (decision 0209) raised the question.

Earlier decisions already took this side in single cases: the values samplers return (0097) and the order in which waiting threads get a lock (0124).

## Why

- A side effect of one implementation can be worse for the user than what the documentation describes.
- Reproducing it often needs the same structure as OpenJDK's code, and this library is written independently of that code (decision 0177).

## What is given up

A program that depends on such a result behaves differently here. The status page is where its author can find out.

## What would reopen it

A real program that depends on one of the listed results. That reopens the single case, not the rule.
