# 0223: Week dates follow the documentation where the JVM does not

- Status: adopted. Narrows 0077.
- Date: 2026-12-25
- Issue: 785

## Decision

Where the documentation states how a date is resolved from week fields, the library follows it, also where the JVM gives a plain value instead.

- A lenient date from an aligned week and `DAY_OF_WEEK` is the next or same matching day of the week, in every chronology. A value outside 1 to 7 first counts on by whole weeks: 8 is the Monday a week later and 0 the Sunday a week earlier.
- Smart mode takes week 53 of a week-based-year that has 52 into the following week-based-year.
- `JapaneseChronology.resolveDate` combines the aligned weeks with a day in the strict and the smart style too. Its documentation lists these combinations for all three styles. The JVM throws `UnsupportedTemporalTypeException`, because a `JapaneseDate` has no aligned fields.

For the first, `resolveDate` says "the day-of-week is adjusted as the next or same matching day-of-week". It does not say what a value outside 1 to 7 does. `ResolverStyle.LENIENT` gives the example that month 15 is 3 months after month 12, and each field is its own to interpret. Rolling over by weeks is that reading for a day of the week. Refusing the value was the other choice, and lenient mode does not validate any other field of these combinations.

This narrows 0077, which keeps the JVM as the oracle where it gives a repeatable value: here the JVM's value contradicts the request itself, a Sunday for a Monday.

## Evidence

- Probes on OpenJDK 25: for Year 2024, month 2, week 2 and Monday the JVM gives 2024-02-04, a Sunday, and for some values below -5 it throws `DateTimeException`. `2021-53-1` with `YYYY-ww-e` is refused.
- For the Japanese chronology with Year 2024, aligned week of year 2 and Wednesday, the JVM refuses the strict and the smart style and gives Reiwa 6-01-09, a Tuesday, in the lenient one. Here all three give Reiwa 6-01-10.
- Run probes `tests/status/LenientWeekDayOfWeek.java` and `tests/status/WeekBasedYearWeek53.java`; test `week_dates_follow_the_documentation_where_openjdk_does_not`.

## What is given up

- A program that relies on the JVM's lenient day, or on the refusal of week 53, behaves differently here.
- OpenJDK closed a report whose title names the same case for week 53 of 2022 as "Not an Issue" ([JDK-8311670](https://bugs.openjdk.org/browse/JDK-8311670)), so its answer will probably stay as it is.

## What would reopen it

- A surveyed library or reported program that depends on either answer of the JVM.
- A change to the documentation that states the JVM's behaviour.
