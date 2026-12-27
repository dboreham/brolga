# Costs

What this project has cost in rented hardware and model inference. The aim is to know the numbers, not to push them down.

- Updated by the orchestrating agent after each rented machine is deleted, after any pay-per-token run, and when the owner supplies an invoice figure.
- Times are UTC. Money is US dollars.
- Every figure names its source. "Computed" means uptime from the provider's API times the listed hourly rate, so it leaves out disk, bandwidth and tax. An invoice figure replaces a computed one when the owner supplies it.

## Totals to date

Last updated 2026-12-26 18:32 UTC. No rented machine is running, and none has run since 2026-12-25.

| Category | Amount | Confidence |
| --- | ---: | --- |
| Rented machines | about $54.23 | DigitalOcean $11.97 computed; AWS $42.26 as Cost Explorer reports it on 2026-12-26, with the tax posted so far; no invoice seen yet |
| Pay-per-token inference | $18.48 | Provider's charge |
| Subscriptions | $200 a month plus tax since 2026-12-12 ($120 before), not attributed | Shared with other work; see below |
| Owner's own machines | not tracked | Electricity and wear |
| **Out of pocket, known** | **about $72.71** | Without the subscriptions |

Tokens used under the subscriptions, in millions. The sections below split them by model. These are minimums, because the logs of about 300 sessions from 2026-12-22 to 12-26 are lost (see "What the token counts miss").

| Subscription | Requests | Input, uncached | Cache writes | Cache reads | Output |
| --- | ---: | ---: | ---: | ---: | ---: |
| Claude | 79,510 | 0.47 | 283.79 | 18,382.54 | 76.32 |
| ChatGPT, through Codex | 46,618 | 61.14 | none reported | 5,920.46 | 12.02 |
| Gemini AI Pro, through Antigravity | 6,370 | 56.53 | none reported | 868.03 | 9.27 |
| **Total** | **132,498** | **118.14** | **283.79** | **25,171.03** | **97.60** |

At public API prices this use would have cost about $8,532, and the lost sessions very roughly $1,000 more. See "API-equivalent value" below.

## Rented machines

| Date | Provider | Machines | Hours | Rate per hour | Cost | Source |
| --- | --- | --- | ---: | ---: | ---: | --- |
| 2026-12-05 | DigitalOcean | 1 (32 vCPU, 64 GB; also built the base image) | 0.27 | $1.166 | $0.32 | Computed |
| 2026-12-06 | DigitalOcean, AWS | 14, of them 2 on AWS (Graviton, 32 vCPU, spot) | not summed | $1.166 and $0.454 | about $7.25 | Computed, running total kept during the day. AWS billed $0.48 for the two Graviton machines (1.06 h at $0.454), so the DigitalOcean share is about $6.77 |
| 2026-12-06 | DigitalOcean | 1 | 2.37 | $1.166 | $2.76 | Computed |
| 2026-12-06 to 07 | DigitalOcean | 1 | 1.82 | $1.166 | $2.12 | Computed |
| 2026-12-07 | AWS | 1 (32 cores, x86, spot), reclaimed by AWS | 0.59 | $0.533 | $0.31 | Computed |
| 2026-12-07 | AWS | 1 (same type), to build the x86 base image | 0.30 | $0.533 | $0.16 | Computed |
| 2026-12-07 | AWS | 1 (same type), reclaimed by AWS | 0.47 | $0.533 | $0.25 | Computed |
| 2026-12-07 | AWS | 3 short-lived, to reproduce two upstream library bugs inside the upstream toolchain | 0.14 | $0.52 to $0.53 | $0.08 | Computed |
| 2026-12-07 | AWS | 1 (64 cores), the host-size measurement of decision 0044 | 0.19 | $1.035 | $0.19 | Computed |
| 2026-12-07 | AWS | 1 (32 cores), two verification runs | 0.49 | $0.533 | $0.26 | Computed |
| 2026-12-07 | AWS | 2 (32 cores): timing runs for a benchmark diagnosis, and a status-page build | 0.42 | $0.533 | $0.22 | Computed |
| 2026-12-07 | AWS | 5 (32 cores): verification runs, a Java 27 and 28 probe, a run without the private checkout; one reclaimed by AWS | 1.06 | $0.52 to $0.53 | $0.56 | Computed |
| 2026-12-07 | AWS | 7 (32 cores, spot): the first counted fuzz run and five verification runs; six reclaimed by AWS | about 1.9 | $0.54 to $0.66 | about $1.15 | Computed; two launch times estimated |
| 2026-12-07 | AWS | 2 (32 cores, on-demand): the rest of the fuzz run and one verification run, after three spot machines in a row were reclaimed inside half an hour | 1.55 | not looked up; about $1.70 assumed | about $2.65 | Estimate. AWS billed $6.41 for this row and the on-demand row below it (3.72 h at $1.724) |
| 2026-12-07 | AWS | 4 (32 cores, spot): six verification runs; one reclaimed by AWS | 0.55 | $0.54 to $0.66 | about $0.33 | Computed |
| 2026-12-07 | AWS | 1 (32 cores, on-demand): one verification run and the two-hour generator-12 fuzz run | 2.17 | not looked up; about $1.70 assumed | about $3.70 | Estimate. AWS billed $6.41 for this row and the on-demand row above it (3.72 h at $1.724) |
| 2026-12-12 | AWS | 1 (Graviton, 32 vCPU, spot), first aarch64 build and verify of the cooperative task switch | 0.33 | $0.570 | $0.19 | Computed from launch and terminate times and the spot price that hour. AWS billed $1.61 for this row and the c8i row below it (2.68 h) |
| 2026-12-12 | AWS | 1 (c8a.8xlarge, 32 vCPU, spot, us-west-2b), overflow while one build host ran the 24-hour fuzz; reclaimed by AWS | 0.35 | $0.694 | $0.24 | Computed from launch and terminate times and the spot price that hour. AWS billed nothing: reclaimed in the first hour |
| 2026-12-12 | AWS | 1 (c8a.8xlarge, spot, us-west-2c); reclaimed after 7 minutes, before any job ran | 0.11 | $0.629 | $0.07 | Computed. AWS billed nothing: reclaimed in the first hour |
| 2026-12-12 | AWS | 1 (c7i.8xlarge, spot, us-west-2d); reclaimed after 56 minutes | 0.93 | $0.498 | $0.46 | Computed. AWS billed nothing: reclaimed in the first hour |
| 2026-12-12 | AWS | 1 (c8i.8xlarge, spot, us-west-2d); four merge verifies (11 branches) and three change-tier runs; terminated when idle | 2.36 | $0.605 | $1.43 | Computed. AWS billed $1.61 for this row and the Graviton row above (2.68 h) |
| 2026-12-13 | AWS | 1 (Graviton c8g.8xlarge, 32 vCPU, spot, us-west-2c): full verify and the stage 3 and 4 tests of cooperative threads on aarch64 | 0.44 | $0.548 | $0.24 | Computed from launch and terminate times and the spot price that hour. AWS billed $0.24 (0.437 h at $0.548) |
| 2026-12-14 | AWS | 1 (Graviton c8g.8xlarge, 32 vCPU, spot, us-west-2c): the 0.0.5 release checks on aarch64, which were a full verify of the candidate and the compile budget record for that CPU | 0.30 | $0.532 | $0.16 | Computed from launch and terminate times (22:40:35 to 22:58:42 UTC) and the spot price that hour. An x86 spot launch the same hour was refused for lack of capacity and cost nothing |
| 2026-12-14 | AWS | 1 (c8a.16xlarge, 64 vCPU, spot, us-west-2d): the compile budget record for the EPYC 9R45; the 8xlarge size was refused for capacity twice that day | 0.09 | $0.947 | $0.08 | Computed from launch and terminate times (02:26:43 to 02:31:52 UTC on 12-15) and the spot price that hour |
| 2026-12-15 | AWS | 1 (Graviton c8g.8xlarge, 32 vCPU, spot, us-west-2c): the full verify of `main` on aarch64 after the fix for the two tests that failed there at the 0.0.5 candidate (#323) | 0.39 | $0.527 | $0.20 | Computed from launch and terminate times (14:03:24 to 14:26:44 UTC) and the spot price that hour |
| 2026-12-16 to 17 | AWS | 2 (spot, 32 vCPU): c8i.8xlarge in us-west-2b for merge checks, and c7i.8xlarge in us-west-2a for implementers' checks; the usual c8a.8xlarge was refused for capacity | 2.71 and 1.76 | $0.640 and $0.533 | $2.67 | Computed from launch and terminate times (02:29:16 to 05:11:47 and 03:30:19 to 05:15:58 UTC on 12-17) and the spot price at launch |
| 2026-12-17 | AWS | 1 (spot, 32 vCPU): c8g.8xlarge (Graviton) in us-west-2c for the 0.0.6 aarch64 verify | 0.26 | $0.532 | $0.14 | Computed from launch and terminate times (13:13:56 to 13:29:33 UTC) and the spot price at launch |
| 2026-12-17 | AWS | 1 (spot, 32 vCPU): c8g.8xlarge (Graviton) in us-west-2c to recheck the aarch64 `check` part after #388 | 0.17 | $0.532 | $0.09 | Computed from launch and terminate times (13:57:44 to 14:08:01 UTC) and the spot price at launch |
| 2026-12-23 | AWS | 5 (c7i.8xlarge, 32 vCPU, spot, us-west-2): full suites of the waiting library and C-interop branches | 8.74 | about $0.59 | $5.09 | Computed from launch and terminate times and the spot price of each hour |
| 2026-12-23 | AWS | 8 (c8i.8xlarge, 32 vCPU, spot, us-west-2b, c and d): full suites of the waiting branches and of the joined stage; three reclaimed by AWS, five terminated when idle, the last on 12-24 at 10:03 UTC | 29.53 | $0.623 to $0.658 | $18.77 | Computed from launch and terminate times and the spot price of each hour. One end time is known only to the quarter hour |
| 2026-12-25 | AWS | 1 (c7i.8xlarge, 32 vCPU, spot, us-west-2d): OpenJDK's tests against the 0.2.0 archive | 0.15 | $0.523 | $0.08 | Computed from launch and terminate times (18:55:26 to 19:04:10 UTC) and the spot price at launch |

- **Checked against AWS Cost Explorer on 2026-12-12** (read access granted that day; each query costs $0.01). For 2026-12-06 and 12-07 AWS billed $8.83 for instances: $6.41 on-demand and $2.43 spot, where the rows said about $6.35 and $3.5 to $4. The table below replaces this check. It also corrects two figures here: the spot share of 12-07 alone is $1.94, and one base-image snapshot is billed, not two.

### What AWS billed

Read from Cost Explorer on 2026-12-26 (unblended cost by service and by usage type, daily, 2026-12-05 to 12-25). AWS still marks these figures as estimated. The first column is the estimate in the rows above; the others are AWS's figures. Instances are billed per second. "Other" is disk volumes, the base-image snapshot, public IPv4 addresses and data transfer within the region.

| Day (UTC) | Estimate in rows | AWS, instances | AWS, other | AWS, tax |
| --- | ---: | ---: | ---: | ---: |
| 2026-12-06 | AWS share not split | $0.48 | $0.01 | $0.05 |
| 2026-12-07 | $9.86 | $8.35 | $0.16 | $0.21 |
| 2026-12-08 to 11 | none | $0 | $0.11 | none |
| 2026-12-12 | $2.39 | $1.61 | $0.08 | $1.21 |
| 2026-12-13 | $0.24 | $0.24 | $0.04 | none |
| 2026-12-14 | $0.16 | $0.16 | $0.03 | none |
| 2026-12-15 | $0.28 | $0.28 | $0.04 | none |
| 2026-12-16 | none | $0 | $0.03 | none |
| 2026-12-17 | $2.90 | $2.90 | $0.10 | $1.59 |
| 2026-12-18 to 22 | none | $0 | $0.13 | none |
| 2026-12-23 to 24 | $23.86 | $23.48 | $0.58 | $0.22 |
| 2026-12-25 | $0.08 | $0.08 | $0.03 | none |
| **Total** | | **$37.58** | **$1.33** | **$3.28** |

- AWS total for this project: $42.26, which is $42.19 from the table and $0.07 for this ledger's own Cost Explorer requests. AWS posts tax days later and at uneven rates. It raised the tax for 12-12 and 12-17 after the last reading, so more tax for 12-23 and 12-24 is likely.
- Instance hours match the rows for every machine that was not reclaimed: 3.72 h on-demand on 12-07 (rows 3.72), 2.68 h on 12-12 (rows 2.69), 0.44 h on 12-13 (rows 0.44). Rates match too. On 12-23 and 12-24 AWS billed 37.59 h where the rows count 38.27. One reclaimed machine ran for only 13 minutes, which AWS does not charge, and one end time is known only to the quarter hour. The on-demand rate was $1.724, not the assumed $1.70.
- The estimates run high only where AWS billed nothing. AWS does not charge for the partial first hour of a spot instance that it reclaims, and every reclaim with a recorded time here came inside the first hour (7 to 56 minutes). On 12-12 the three reclaimed machines (rows $0.24, $0.07, $0.46) do not appear in the bill at all, and the rest of the rows ($1.62) match the bill ($1.61). On 12-07 AWS billed 3.03 spot hours and $1.94 where the rows count about 6.1 hours and $3.51. The rows are kept as computed, and the totals use AWS's figures.
- Spot price history for us-west-2 agrees with the hourly rates in the rows. Where the zone is known (c8g on 12-12 and 12-13, c8i, both c8a rows, c7i) the price history matches the row rate within 1%, and the 12-06 Graviton rate of $0.454 is the price in zone 2d that day. Nothing differs by more than 10%.
- The 12-07 spot rows give no per-row check: AWS bills them as one line per instance type, and the rows mix zones.
- The AWS account also carries charges that are not this project's. They are not counted.
- Cost Explorer requests for this ledger cost $0.01 each: three on 2026-12-12 as AWS lists them (counted as $0.02 beyond the daily one) and three on 2026-12-14 ($0.03), one on 2026-12-21 and one on 2026-12-26 ($0.01 each), $0.07 in all, added to the AWS total in "Totals to date".
- The second row was not split by provider when it was recorded. The AWS share is under $1.
- Two running totals reported to the owner on 2026-12-06 were wrong: "$11.25" and "about $14" should have read about $10.00 and about $12.00. The rows above are the corrected figures.
- DigitalOcean was dropped on 2026-12-07 and its base image deleted. All rented machines are AWS spot instances from then on. A full verification run took about 280 s on the DigitalOcean size and 119 s warm on the AWS one, at under half the hourly rate.
- Spot reclaims: 10, all on 2026-12-07. Six came between 05:52 and 09:00 UTC, each 7 to 30 minutes after launch; the fuzz run lost 17 minutes of work to the first, and nothing to the later ones once its progress was copied off every three minutes. When spot machines stop lasting, a long job moves to an on-demand machine. The first three were mid-run, each costing one rerun. The second came about 20 minutes after AWS's early warning.
- In the first, AWS reclaimed an instance for capacity 35 minutes after launch, during a verification run. The replacement was usable 68 s after the launch call and the run was repeated, so a reclaim costs one rerun of two to four minutes.
- An x86 base image is kept on AWS since 2026-12-07: image `build-box-x86-2026-12-07`, one 80 GB snapshot. AWS bills it $0.0264 a day, about $0.80 a month, and $0.50 through 12-25. It is the only snapshot, image, volume or address left in us-west-2 or us-east-2. Graviton machines start from stock Ubuntu and have no image.
- Not counted: storage for the DigitalOcean base image from 2026-12-05 to 2026-12-07, expected to be cents. AWS disk, addresses and transfer are in the AWS figures above.
- The DigitalOcean token cannot read billing. The AWS identity can read Cost Explorer (since 2026-12-12) and nothing else about billing: it cannot read invoices. Invoice figures come from the owner.

## Pay-per-token inference

| Date | What | Provider | Cost | Source |
| --- | --- | --- | ---: | --- |
| 2026-12-05 | One code review by Gemini 4 Carbon (load elimination) | OpenRouter | $18.48 | Credits charged |

- The client's own estimate read $0.56 for that run, so client estimates are not used here.
- The owner decided not to use per-token review again without a subscription.

## Subscriptions

These pay for more than this project, so no share is charged to it.

| Subscription | Used here for | Monthly price |
| --- | --- | --- |
| Claude | The orchestrator, implementer sessions, and research and review subagents | $100 plus tax |
| ChatGPT | Implementer sessions (since 2026-12-13) and reviews, through Codex | $100 plus tax (Pro 100) since 2026-12-12; $20 plus tax before |
| Gemini AI Pro | Implementer sessions and a few reviews, through Antigravity. Its separate allowance for Claude models is used for reviews | $0 during a six-month trial of the $20 plan, with a lower quota than the paid plan |

- Together $200 a month plus tax since 2026-12-12, and $120 before, shared with the owner's other work.
- Prices from the owner, 2026-12-06; the ChatGPT plan change from the owner, 2026-12-12, at the plan's name for its price.
- One full Claude usage reset was spent on this project on 2026-12-05, restoring the Fable, five-hour and weekly limits at once. So the week's use ran past what one subscription period normally allows. The owner's estimate of its value is about $25, as one week of a $100 monthly plan. It is not counted in the totals, since nothing was paid for it.
- Later resets, also free: one for Claude on 2026-12-24, one for Gemini on 2026-12-24, and two for ChatGPT on 2026-12-25.

### API-equivalent value, for interest

What the same use would have cost at the providers' public API prices, which were read again on 2026-12-26 and had not changed. Nobody paid this. It covers the same requests as the token counts below, and each request is priced on its own, because some prices depend on its size. Prices are dollars per million tokens.

| Model | Input, uncached | Cache reads | Output | API-equivalent |
| --- | ---: | ---: | ---: | ---: |
| Claude Opus 5.5 | $4 | $0.20 | $20 | $2,270 |
| Claude Opus 5.6 | $4 | $0.20 | $20 | $1,725 |
| Claude Fable 5.2 | $8 | $0.20 | $40 | $1,191 |
| Claude Sonnet 5.5 | $2 | $0.10 | $10 | $858 |
| Claude Sonnet 5.6 | $2 | $0.10 | $10 | $392 |
| Claude Haiku 5.5 | $0.10 | $0.01 | $0.50 | under $1 |
| **Claude** | | | | **$6,437** |
| GPT-6 Sol | $2 | $0.20 | $10 | $1,026 |
| GPT-6.3 Astra | $8 | $0.40 | $40 | $444 |
| Daybreak Blue (GPT-5.6 Sol) | $5 | $0.50 | $30 | $112 |
| GPT-6.1 Sol | $2 | $0.10 | $10 | $69 |
| GPT-6.2 Sol | $2 | $0.10 | $10 | $41 |
| GPT-6.2 Astra | $8 | $0.40 | $40 | $12 |
| **ChatGPT, through Codex** | | | | **$1,704** |
| Gemini 4 Neon | $3 | $0.15 | $15 | $337 |
| Gemini 4 Helium | $1.50 | $0.075 | $7.50 | $47 |
| Claude Opus 5.5 and Sonnet 5.5 | as above | as above | as above | $7 |
| **Gemini AI Pro, through Antigravity** | | | | **$392** |
| **Total** | | | | **about $8,532** |

- Prices are from the pricing pages of [Anthropic](https://platform.claude.com/docs/en/about-claude/pricing), [OpenAI](https://developers.openai.com/api/docs/pricing) and [Google](https://ai.google.dev/gemini-api/docs/pricing).
- Claude's cache writes cost 1.25 times the input price when kept for five minutes and 2 times when kept for an hour. They come to $1,950 of Claude's figure.
- Codex and Antigravity report no cache writes, so what they wrote to a cache is priced as plain input.
- OpenAI doubles the input and cache prices and charges 1.5 times for output when a request has more than 272,000 input tokens. Claude Haiku 5.5 costs five times as much above 100,000. The table shows the lower prices, and the sums use the right one for each request.
- `gpt-daybreak-blue-latest` is a retired name that OpenAI's documentation resolves to GPT-5.6 Sol, so it has that model's price. GPT-6 Sol and GPT-6.1 Sol with Daybreak switched on are counted at their normal prices, because OpenAI lists no separate price for them.
- Codex's own approval check (1,792 requests) is left out, because no public price for it was found.

### What the token counts miss

- Since 2026-12-22 most implementer and review sessions run in sandboxes on the build machines. Each sandbox keeps its own logs.
- Until 2026-12-26 the folders of finished sandboxes were deleted, logs included. About 300 sessions are lost, roughly 170 of Claude and 130 of Codex. The number comes from the commands that started them.
- At the average of the sandbox sessions that are left, the lost ones would have cost very roughly $1,000 at API prices. No total here includes them.
- Session folders and logs are no longer deleted. Since 2026-12-26 a copy of every sandbox log goes to the owner's laptop every 30 minutes.

### Token counts under the Claude subscription

These figures are summed from the session transcripts, one count per request: those on the owner's laptop, which `scripts/token_counts.py` can sum again at any time, and the kept logs of the sandboxes. This reading covers 2026-12-02 to 2026-12-26 18:32 UTC. Figures are millions of tokens.

| Model | Role | Requests | Input, uncached | Cache writes | Cache reads | Output |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Opus 5.5 | The implementer streams until 2026-12-08, the orchestrator from 2026-12-16 to 12-21, single reviews | 26,787 | 0.35 | 72.33 | 6,131.92 | 23.91 |
| Sonnet 5.5 | Implementer streams from 2026-12-08 to 12-21; review and research subagents | 18,852 | 0.04 | 69.03 | 3,826.84 | 20.86 |
| Opus 5.6 | The orchestrator since 2026-12-21; single reviews and judging | 15,471 | 0.03 | 82.27 | 4,310.70 | 13.92 |
| Fable 5.2 | The orchestrator until 2026-12-16; single reviews since | 10,754 | 0.03 | 25.49 | 2,514.96 | 7.05 |
| Sonnet 5.6, on the laptop | Implementer sessions and subagents since 2026-12-21 | 6,148 | 0.01 | 28.59 | 1,371.78 | 8.73 |
| Sonnet 5.6, in sandboxes | Implementer sessions; 17 sessions kept | 1,374 | 0.00 | 4.49 | 224.21 | 1.65 |
| Haiku 5.5 | Mechanical lookups | 124 | 0.00 | 1.60 | 2.13 | 0.19 |
| **Total** |  | **79,510** | **0.47** | **283.79** | **18,382.54** | **76.32** |

- Cache reads are 98.1% of all tokens. Each request rereads the conversation so far from the cache, so a long session's count grows with the square of its length. Output, the text and code actually written, is 0.4%.
- The largest single session has 18,135 requests, 5,152 million cache-read tokens and 14.2 million output tokens.
- Subagent transcripts are included.
- Not counted: the lost sandbox sessions above.
- A contributor working from other machines adds a section of their own below these, so that each table stays reproducible from one set of transcripts.

### Token counts under the ChatGPT subscription (Codex)

Summed from Codex's session files on the owner's laptop, for the sessions that ran in a folder of this project, and from the kept logs of the sandboxes. The reading covers 2026-12-05 to 2026-12-26 18:32 UTC. Figures are millions of tokens.

| Model | Role | Sessions | Requests | Input, uncached | Cache reads | Output | Of it, reasoning |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: |
| GPT-6 Sol | Implementer sessions and reviews, 2026-12-15 to 12-23 | 89 | 33,737 | 23.63 | 4,515.52 | 7.60 | 3.08 |
| GPT-6.3 Astra, on the laptop | Reviews, 2026-12-11 to 12-23 | 99 | 5,737 | 13.91 | 577.86 | 1.54 | 0.18 |
| GPT-6.1 Sol | Implementer sessions and reviews, since 2026-12-24 | 16 | 1,778 | 4.02 | 293.92 | 1.53 | 1.06 |
| GPT-6.2 Sol | 2026-12-05 to 12-11 | 16 | 1,007 | 4.14 | 177.12 | 0.50 | 0.22 |
| Daybreak Blue | Reviews and some implementation, 2026-12-13 to 12-15 | 19 | 1,428 | 2.73 | 172.75 | 0.41 | 0.16 |
| Codex's own approval check | Decides whether a session may run a command | 142 | 1,792 | 9.92 | 136.13 | 0.16 | 0.06 |
| GPT-6.3 Astra, in sandboxes | Reviews and judging, since 2026-12-22 | 76 | 1,031 | 2.22 | 32.33 | 0.22 | 0.01 |
| GPT-6.2 Astra | 2026-12-05 | 2 | 108 | 0.56 | 14.83 | 0.05 | 0.02 |
| **Total** |  | **456** | **46,618** | **61.14** | **5,920.46** | **12.02** | **4.79** |

- Cache reads are 98.8% of all tokens.
- A session that used two models counts once in the total and once in each model's row.
- A session that continues an earlier one starts with the earlier total. That part is subtracted, so nothing counts twice.

### Token counts under Gemini AI Pro (Antigravity)

Summed on 2026-12-26 from Antigravity's conversation databases on the owner's laptop, for the sessions that ran in a folder of this project and four reviews with no folder recorded. The sessions were last used between 2026-12-07 and 2026-12-26. They all run on the laptop, so none are lost. Figures are millions of tokens.

| Model | Role | Sessions | Requests | Input, uncached | Cache reads | Output |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Gemini 4 Neon | Implementer sessions, measurements, reviews, and judging since 2026-12-23 | 231 | 5,021 | 37.01 | 690.34 | 8.19 |
| Gemini 4 Helium | Small implementer tasks, since 2026-12-18 | 20 | 1,214 | 18.69 | 164.04 | 0.93 |
| Claude Sonnet 5.5 | One review | 1 | 54 | 0.32 | 7.01 | 0.07 |
| Claude Opus 5.5 | Reviews | 3 | 81 | 0.51 | 6.64 | 0.08 |
| **Total** | | **254** | **6,370** | **56.53** | **868.03** | **9.27** |

- Cache reads are 93.0% of all tokens.
- The format of the databases is not documented. The fields were identified from their values: in every record the output equals the sum of its two parts, and the cached input grows as a conversation goes on.

## Owner's own machines

A build server and a GPU machine run this project's builds, tests and local model reviews. Their electricity and wear are not tracked.

## Open items for the owner

- The DigitalOcean final invoice and the AWS invoice totals when the billing period closes.
- The AWS figures are Cost Explorer's, not an invoice, and AWS marks them as estimated until the month closes.
- Any OpenRouter spend besides the one review.
