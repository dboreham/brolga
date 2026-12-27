# 0227: `Properties` can change during a walk or a computation

- Status: adopted
- Date: 2026-12-25
- Issues: #788, #838
- Amended: 2026-12-25, for keys and values whose own methods change the table

## Decision

No walk of a `java.util.Properties`, and no `compute` method, throws `ConcurrentModificationException` because the walk's body or the function changed the table, as on the JVM. `Hashtable` still throws it. A search that `equals` keeps unsettling can throw it, see below.

- An iterator visits the mappings that were there when it was made. It passes over one that has been removed since, except the one it has already lined up, and it shows replaced values.
- A function given to `compute` or `computeIfAbsent` that changes the mapping of the same key gets `IllegalStateException: Recursive update`. One that changes other keys completes. OpenJDK refuses that too when the two keys share a place in its table, which depends on their hash codes.

A key or value whose `equals`, `hashCode` or `toString` changes the table never breaks it.

- A keyed call in a `Properties` answers only with a mapping that is still held. Otherwise it searches again and then throws `ConcurrentModificationException`: a write and `entrySet().contains` search 16 times at most, and `get`, `getOrDefault`, `containsKey` and `keySet().contains` 16 times without the lock and then 16 times with it. A value that `equals` replaces in place does not count as a change, so the call acts on the mapping, as on the JVM.
- A `Properties` write that would add a key searches again when, since its search began, a calculation of a key with the same hash code has begun or a mapping with that hash code was added: 16 times at most, and then it throws `ConcurrentModificationException`. It sees that by numbers on the mappings and calculations, so a program without such an overlap gets no other calls. A `hashCode`, `equals` or `rehash` that waits therefore leaves every key held once.
- A `Properties` that grows does not ask the new key for its hash code again, and a `Hashtable` does, both as on the JVM.
- A search for a value that found nothing walks again only when the table grew. So it can miss a value that a callback or another thread added to a part already read. Whether the program has threads doesn't change the answer.
- A key that a subclass's `rehash()`, or another thread while it waits, puts during an addition is held once, with the outer call's value, and `put` and `putIfAbsent` return `null`. The JVM's `Hashtable` holds it twice.
- A `Hashtable` answers as the JVM does when a key's `equals` removes the mapping that the search then answers with. The call returns that mapping, and a value written to it is lost.
- `clone` compares no keys in a chain of more than 8, so that it stays linear. The JVM compares every pair with one hash code.

`TimeZone` applies daylight saving in 292278994, the last year a `Date` can hold, as the zone's rules say. OpenJDK's doesn't, and isn't matched.

## Evidence

- The `Properties` documentation says that its iterators need not be fail-fast, and that they may reflect later changes. A removed mapping is such a change.
- `Hashtable` documents its exception as thrown "on a best-effort basis", so completing is allowed.
- On OpenJDK 25 `TimeZone.getOffset` and `ZoneRules.getOffset` disagree for New York and Berlin in April and July 292278994. The `TimeZone` documentation asks for the daylight saving that is in effect. Up to 292278993 both agree with ours.
- `HashtableEqualsChanges` walks every method that searches, on both classes, with each kind of change made by `equals`. OpenJDK 25 can't be the oracle there. On the same program its `Hashtable` lists a key twice or not at all and reports a size of -1.
- `HashtableRehashPuts` walks the keys that a `rehash()` puts. `PropertiesContainsChanges` and `PropertiesContainsThreads` compare the search for a value with OpenJDK 25, without and with threads.
- `PropertiesGrowthCalls` compares the calls with OpenJDK 25. `PropertiesWriteOverlap` walks writes against calculations, and compares the cases where OpenJDK 25 does not wait forever.
- `PropertiesWalk` compares the walks with OpenJDK 25. The run probes `PropertiesOtherKeys` and `TimeZoneLastYear` show the two differences.

## What is given up

- Starting to walk a `Properties` copies its list of entries, so it costs time and memory in proportion to the table.
- A `Properties` whose `equals` removes and puts back the key at every call throws from `get`, where the JVM answers.
- A program that relies on OpenJDK's refusal for two keys that share a place doesn't get it.

## What would reopen it

- A program that walks large `Properties` tables often enough for the copy to show.
