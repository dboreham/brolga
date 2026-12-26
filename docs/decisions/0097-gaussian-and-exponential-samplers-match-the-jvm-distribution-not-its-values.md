# 0097: Gaussian and exponential samplers match the JVM's distribution, not its values

- Status: adopted (a listed difference from the JVM); matching the JVM's values bit for bit is declined (use this instead: a generator class with its own `nextGaussian`, or a JVM)
- Date: 2026-12-11

## Decision

`RandomGenerator.nextGaussian()` and `nextExponential()`, the interface's default methods, draw from the same distributions as the JVM and return different values for the same seed. The sampler is this project's own: McFarland's modified ziggurat, written from the paper, with tables computed by `scripts/ziggurat_tables.py` from the paper's definitions. Nothing in it is measured on the JVM or fitted to the JVM's output.

`java.util.Random` is not affected. It has its own `nextGaussian`, whose algorithm its documentation states, and that one matches the JVM bit for bit as before.

The rule this sets for later work: where the documentation fixes a sequence, match it exactly. Where it fixes only a distribution, write a sampler from published mathematics and prove the distribution. Do not reconstruct the JVM's internal steps from its output.

## Context

Issue 173 first merged a version that matched the JVM bit for bit (596a0fb). To do so it measured 512 alias-table rows and three layer lengths on the JVM with a scripted generator, and fitted the order of draws, several fused multiply-add choices and early exits by probes. A second review found four places where it still differed and showed that the benefit was small: the only callers of the default methods are generator classes without their own `nextGaussian`. The owner then decided that samplers target the distribution and not the values. The fitted version was removed before any release contained it.

## Evidence

- Speed, native build, 10^8 samples, one pinned core, five runs: the ziggurat takes 1.096 s for gaussian values against 2.608 s for the polar method, 2.4 times faster, and 0.764 s for exponential values against 1.028 s for inversion, 1.35 times faster. Each mode prints its sample mean and second moment as a checksum.
- `RandomDistributions` runs with fixed seeds on the JVM and on our build and prints 37 pass or fail lines that must be equal: moments, tail probabilities, chi-square over bins, Kolmogorov-Smirnov distances, and the slow paths (overhang and tail) forced by a scripted generator. Its nominal false-alarm probability is under 5e-5. The JVM's own sampler passes all 37.
- Mutation runs against a copy of the sampler: seven deliberate errors are caught, including a wrong wedge acceptance, a wrong tail test and a wrong sign bit.
- The table generator computes the overhang areas as integrals in 80-digit decimals and builds exact alias tables.

## What is given up

- A program that seeds a custom generator and prints gaussian or exponential values gets different numbers here than on a JVM. The status page lists it.
- The fixture's sample sizes were cut so that the unoptimized ASan build stays inside its 120 s CPU limit. At those sizes six small errors are not caught, each an error of about 1e-4 in the distribution function or less. `scripts/random_run.py`, a manual job outside both tiers, runs the same checks at 2^31 stream samples and 2^27 sorted samples on the JVM and on a release build; there all six are caught, with 14 other planted errors, and both controls pass all 37 checks (2026-12-12, issue 206). Seven errors about ten times smaller still pass at those sizes: layer lengths off by 5e-5 or 1e-5, a normal tail excess of 1.001, an exponential tail shift of 1.0001, and alias thresholds 1/8192 low. They need 2^29 to 2^38 samples and are below what this fixture resolves.
- The forced slow-path checks drive the sampler through the paper's layout of 256 layers indexed by the low byte of the first draw. The JVM passes them today. If a later JDK changes its sampler, those lines are rewritten, and the unforced lines still hold.

## Licence

The algorithm is from a published paper (C. D. McFarland, "A modified ziggurat algorithm for generating exponentially- and normally-distributed pseudorandom numbers", 2014). The code and tables are derived here from the paper's definitions. No table value and no step comes from the JVM, so the question raised by the fitted version no longer applies to the tree. It is recorded in the licence log as resolved by removal.

## `SplittableRandom` (added 2026-12-22, #353; values changed 2026-12-24, #697)

`SplittableRandom` gives the JVM's values for a seed: ints, longs, what is computed from them, both kinds of split and sequential streams. Games and simulations store seeds. The documentation still does not promise these values, so a later JDK may change them.

The values were settled by trying published functions against the JVM's output: the SplitMix scheme (Steele, Lea and Flood, OOPSLA 2014), mixers "Mix13" and "Mix04" of David Stafford's "Better Bit Mixing" (2011), and the finalizer of Appleby's MurmurHash3, with the probes `WhichMixer`, `WhichStep`, `SplittableSplits`, `SplittableStreams` and `SplittableStreamValues` in `tests/probes/`. This is an exception to the rule above against reconstructing the JVM's steps from its output. The owner accepted it on 2026-12-24, because the algorithms are published and cited. The fixture `SplittableRandomValues` compares the values, and `SplittableRandomSamplers` still checks their statistics.

The rule for the step of a split-off generator came out of `WhichStep`. Of 200,000 seeds, 195,703 steps are the finalizer's value made odd, and those have at least 25 changes between neighbouring bits. In the other 4,297 that value has at most 23 changes, and the JVM's step is the same value with every second bit flipped. The paper by Steele, Lea and Flood explains why steps with few changes are avoided.

Parallel streams are not reproduced: on the JVM their values change with the number of processors. `nextGaussian` and `nextExponential` stay as decided above.

**Cost, measured on 2026-12-22 on optimized builds against `main` before `SplittableRandom` was added:**

| Program | File size |
| --- | ---: |
| Uses `EnumSet` and `EnumMap`, no random numbers | -8 bytes |
| Only calls `RandomGenerator.of("Random")` | +28,672 bytes |
| Also calls the stream methods on the result (`RandomGeneratorDefaults`) | +73,728 bytes |

- The argument of `of` can be any string, so a program that calls it links every generator it can name (decision 0156).
- The first version used an enum for the kind of generator, and every program with an `EnumSet` grew by about 4 KiB. A program that reaches the `values()` of enums links part of every library enum. The table holds class literals instead, and a link test covers it.
- The first row was measured by the contributor. The other two were measured in review, on the version with the enum.

## What would reopen it

A program that depends on the JVM's exact values from a custom generator's default methods, with no way to give that generator its own `nextGaussian`. The answer is then a compatibility option that is derived from a specification, if the JDK publishes one for these methods.
