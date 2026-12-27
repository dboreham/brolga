# Releasing

How a version of `brolgac` is cut. Each step names who does it; "owner" steps publish something outside the repository and are never done by an agent.

## The build machine

- A new machine runs `just online-checks` once, with the network on, before its first `just verify`. It builds Miri's standard library and fills the caches that `verify` reads.
- Read the `*` lines of `just verify`: a release verify has none.
- The machine has the `locales` package (for `localedef`), which the locale tests and probes need.

## Before the tag

**What holds a release** (decision 0106). A release is held while an open issue describes a wrong answer or a crash on a program whose class files `javac` compiled together, a memory-safety defect or a security defect in the code being released. Apply the release-specific exceptions in decision 0106 only if all their conditions hold. Any known defect that ships must appear in the notes with advice on what to avoid. The base is cut after the reviews in flight have reported.

**A security defect found after a release** (decision 0121, from the first public release). The fix goes out as a new release with a security advisory, and each affected release gets a banner at the top of its GitHub page and of its notes file: do not use, the fixed version, a link to the advisory. `SECURITY.md` is the user's copy of the rule.

| Step | Command | Must show |
| --- | --- | --- |
| Milestone is empty | the tracker's milestone page | no open issue except the release issue |
| Release audit for compiler, runtime or library changes | the four parts under "The release audit" | all four reports complete before cutting the release base, with the initial fault counts and the results of retests |
| Version | `brolgac --version`, `[workspace.package]` in `Cargo.toml` | the version being released |
| Light tier | `just online-checks --fresh` | pass (advisories, licences, every pinned input downloaded again) |
| Heavy tier | `just verify` on the release commit, without `--base` or `--changed` | every part PASS, no `PASS*` |
| Memory tests on GitHub | a run of the Stress suite on the release commit, which the owner starts by hand on `main` | every job passes |
| Library recall comparison | `python3 scripts/guards/recalled_code.py legacy-scan --out reports/recalled-release.md` on the release commit, on a build host with network access | exits 0 for the whole library; a reviewer resolves every unjudged place before the tag. The comparison misses short pieces, so the reviewer still asks of each new method which document or probe settled its steps. The JDK archive remains private to the run. |
| Status page | `just status`, then commit any change to `docs/jdk-differences.md` before the release commit. Run it again on the release commit and copy `target/status/index.html` to `status.html`, which the release attaches | `docs/jdk-differences.md` has the generated tables, and `status.html` is the page with the release counts |
| Install guide | read `INSTALL.md`, which ships as the archive's `README.md`, against every issue closed since the last release | no gap listed that has since closed; a sentence that names a known difference is wrong once its issue is closed |
| Versions in the install commands | `grep -n '[0-9]\.[0-9]\.[0-9]' INSTALL.md README.md` | every version in a command that installs `brolgac`, and in the name of an archive, is the one being released |
| Notes | `docs/releases/<version>.md`, and `python3 scripts/release_probes.py P` on the unpacked archive (`P`) | every number from a run on the release commit; every claim about behaviour backed by a test, or by a probe run on the archive, and the report names which; every probe PASS and none SKIPPED; read the notes against every issue closed since the last release, as for the install guide |
| Library areas left out, from 0.1 | `python3 scripts/status.py --left-out`, pasted into the notes | the same tables as `docs/jdk-differences.md`, which `--check-evidence` compares with `tests/status/features.toml`. An example of what works, in the notes or in `README.md`, is a program that ran in the corpus, and not a library that is complete in the release's scope |
| Public wording, for a public release | `grep -n -i 'private\|pre-release' README.md INSTALL.md` | no line that calls the release or the repository private, or that asks for an account with access |
| Benchmarks against the last release | `BenchLibrary` and `BenchInterfaceCall`, every case, on the release commit and on the last release's tag in one session, pinned to one core (`hyperfine -N -w 3 -r 30`, and `perf stat` instructions), outputs compared | the row is in the notes beside the last release's; a case more than 5% slower with more instructions has an issue or a decision (decision 0134) |
| Option names | `git diff v<last> -- crates/brolgac/src/cli.rs`, and `brolgac --help` of both versions | the owner has confirmed the name and the value spellings of every option added since the last release; a name a reviewer chose is provisional until then |
| Public surface | `python3 scripts/guards/public_surface.py compiler --release` | no entry of `tests/public-surface.toml` is pending: the owner has agreed to each one, or it is gone |
| Known defects | every open issue that describes wrong behaviour of the code being released, from the tracker and from any review still running | each one is fixed, or named in `docs/known-issues.md`, which the notes link, with what a user should avoid; the owner sees the list, with a hold or ship call for each, before the tag |
| Dependencies are current | `python3 scripts/outdated.py` (network), and the newest Rust release against `rust-toolchain.toml`; before the last full run | every direct dependency at its latest stable release, or an issue that says why not. An upgrade of Cranelift or Rust is a change of its own, with run times and compile time measured before and after |
| Bugs in other projects | every open row of `docs/upstream-bugs.md` and of the owner's private list, against the tracker | each row has the current status and today's date; a fix that is out in a release has an issue for the upgrade |
| Records after the release commit | `python3 scripts/status.py --check-evidence` | holds, also for a commit that changes only records |

## The release audit

Every release that changes the compiler, the runtime or the library gets this audit (decision 0148). Start once the milestone's product changes have merged. Record the previous release tag and the commit under review. Each part goes to a reviewer who neither wrote nor reviewed the changes it covers. Record an empty scope when there were no relevant changes.

| Part | Reads | Report |
| --- | --- | --- |
| Signals, shutdown and threads | every change in the area since the previous release tag, together | how the changes interact and where output could be lost, repeated or split |
| Collector, allocation and compiler | all runtime, compiler and frontend changes since that tag, including code generation | how the changes preserve each relevant invariant in `PROGRESS.md` and any violations found |
| Strength of the tests | about 20 planted faults in changed code | which test caught each fault and why, or which faults escaped |
| Library | a sample of new and changed methods, least-tested first | methods chosen, reasons for the choice and comparisons with the JVM for ordinary, boundary and invalid arguments |

Plant one fault at a time in a throwaway copy of the reviewed commit. Spread faults across changed areas according to risk. Use the suites from the full `just verify` run. Count a catch only when a test passes on the clean copy and fails for the intended reason with the fault. Explain and exclude faults that cannot change behaviour. Resolve inconclusive runs before counting them.

Record the number caught and the total before adding tests. If more than a fifth escape (more than 4 of 20), plant another 20 in the areas that missed them and revisit the original reviews. Report the two groups separately. For every miss in either group, merge a test that passes on the clean code and fails with that fault. Keep all planted faults out of the merge.

Keep a program that exposes a real defect as a fixture or probe. File each defect and apply decision 0106. Tests and fixes follow the usual review and verification rules in `AGENTS.md`. Decision 0108 applies only to qualifying merges of records. The release commit still gets full verification.

Before cutting the release base, wait for all reviews in flight and all four reports. Merge the required tests and fixes first. Compare the proposed base with the reviewed commit and have each affected reviewer update their report for any intervening changes, including audit fixes. If product code changes after that, reopen the affected parts and repeat these checks before cutting a new base.

## The probes

`scripts/release_probes.py` runs the programs behind the notes' claims on the JVM and against an unpacked archive. The sources are in `tests/release-probes/` and `tests/fixtures/`, and the script's table says what each must show.

- A claim in the notes that no test backs gets a probe in the table before the release.
- The table "A different answer, with no error" has a last column, "Why", with one short reason for each row: "JDK bug" (with a link to the bug in the JDK's tracker when one exists, and the JDK release that fixes it when one does), "Our bug", or "Deliberate:" followed by the reason in a few words and its decision record. A JDK bug is a case where the JVM's answer contradicts its own documentation or the standard it cites. Look the bug up; do not write a bug number from memory.
- A probe that fails because a gap closed is a claim the notes must drop. Change its row in the same commit.
- The privileged probes run a set-group-ID copy, which anyone in a second group can make. `--sudo` runs them with a set-user-ID copy instead. Which passes a release needs depends on the system:
  - **Linux: the one without `--sudo`.** The runtime reads one kernel flag, `AT_SECURE`, and both copies set it.
  - **macOS: both.** The runtime reads `issetugid()` and also compares the real and effective ids. macOS leaves the flag at 0 when the caller is already in the file's group, so the copies made without root test only the comparison. The `--sudo` pass has the copies that set the flag, one of them for a group the caller isn't in, and a program that a set-user-ID wrapper starts with its raised id.
- On macOS a few probes can't run. The script prints them as `NOT ON MACOS` with the reason, which the notes can quote, and that doesn't hold a release. The Mac's first language must be US English, and `java` must not be the one in `/usr/bin`, which drops the variable that two probes need.
- To show that a fix also applies to the previous release, run the script against that release's archive.

**What `--sudo` does as root.** The script calls `sudo -k` once, so `sudo` always asks for the password and keeps no ticket. `sudo` runs the checkout's copy of the script as root, which then does this and nothing else on Linux:

1. reads the built probe program, which must be a regular file of the caller's own;
2. copies it into a new folder under `/var/tmp` that only root can enter;
3. makes the copy set-user-ID `nobody`;
4. runs it five times as the caller, never as root;
5. removes the folder, also when the run is interrupted or the connection drops.

On macOS it reads two files in step 1, the program and a small wrapper that starts another program. In steps 2 to 4 it makes three copies and runs each five times: the program set-user-ID `nobody`, the wrapper set-user-ID `nobody`, and the program set-group-ID for the group of `nobody`. macOS can't start a program through a descriptor, so an access list lets the caller and `nobody` reach the files in the folder, and no other user.

A `SIGKILL` or a power cut leaves the folder behind. On Linux only root can reach it. On macOS the caller and `nobody` still can, so remove it with `sudo rm -r /var/tmp/release-probe-setuid-*`. Run the script from a checkout you trust, with the system's `python3`, and never add a `NOPASSWD` rule for it.

## The archive

A release has one archive for each system: Linux on x86-64, and macOS on Apple silicon. Steps 1 to 3 and 5 are done for both, each on a machine of its own system.

1. Build it twice, from two clean checkouts of the release commit in different folders: `python3 scripts/dist.py --out <dir>`. On a Mac both builds need the same Command Line Tools, because the compiler names the version of their SDK. The release commit is the one that holds the notes, because the version string names it. Build once on a draft commit to rehearse, and again on the final one. For macOS the workflow "Mac archive", started by hand on the release commit, does steps 1 and 2 on GitHub's macOS 15 and runs every example from the archive. The run's page offers the archive for 14 days, and its log has the sha256.
2. The two archives must be byte-identical. If they are not, stop; the release is not reproducible and that is a defect.
3. `python3 scripts/dist_check.py` passes. It checks a test archive that it builds itself, so also compare every example from the real archive with the JVM.
4. Write `sha256sum brolgac-<version>-*.tar.gz`, in a folder that holds the two final archives and nothing else, to `SHA256SUMS`. The checksum is not in the committed notes, because the archive names the commit that holds them.
5. Install it by the archive's `README.md` alone, in fresh Ubuntu 26.04 and 24.04 containers with no network, and run every example. On a Mac do the same in a shell without the build's tools (`env -i HOME="$HOME" PATH=<JDK 25>/bin:/usr/bin:/bin zsh -f`), and download the archive with a browser, since only that shows what a user meets with a quarantined file.
6. Run OpenJDK's tests against the unpacked archive (`P`), on a machine that holds no credentials (decision 0014). After the `fetch` and `select` steps of `scripts/jtreg_run.py`:
   `python3 scripts/jtreg_run.py run --src <src> --selection <sel> --out <out> --brolgac P/bin/brolgac --runtime P/lib/brolgac/libbrolga_rt.a --stdlib P/lib/brolgac/stdlib`
   Compare the outcomes with the last run recorded in decision 0014, and explain every test that passed then and does not now.

## The tag and the release (owner)

**Who signs a release tag.** Tags of private pre-releases are signed by the bot identity, which is what a plain `git tag -s` in the development checkout does. `bot-signer.txt` in this folder is the owner's statement naming that key, and `bot-signer.txt.sig` is the owner's signature over it. To check that a tag's key is one the owner vouches for, take the owner's public ssh keys from a place you trust (GitHub serves them at `https://github.com/<owner>.keys`) and run:

```
sed 's/^/owner /' owner.keys > allowed
ssh-keygen -Y verify -f allowed -I owner -n brolga-release-signer -s bot-signer.txt.sig < bot-signer.txt
git verify-tag v<version>    # the fingerprint it prints is the one in bot-signer.txt
```

**Public releases, from 0.1, are signed by the owner** (decided 2026-12-13). The owner runs the tag command with the owner's own identity and signing key, one that GitHub lists among the owner's signing keys so the tag shows as verified: `git -c user.name=… -c user.email=… -c user.signingkey=… tag -s …`. A user checks such a tag against the owner's keys directly, and `bot-signer.txt` is not involved. A private pre-release keeps the bot's signature.

1. Check which GitHub account the browser is signed in to. On the development machine `gh`'s active account is the bot, so that a command that forgets its token cannot act as the owner; the release command below names the owner's account. The `github` remote is ssh, so pushes use the owner's ssh key and not `gh`.
2. `git tag -s v<version> <commit> -m "brolgac <version>"`, then `git push origin v<version>`.
   The ruleset "tags: owner only" refuses this push from everyone, the owner included, so that no program on the owner's machine can push a tag with the owner's key. The owner sets the ruleset to **Disabled** in the repository's settings, pushes the tag, and sets it back to **Active**.
3. `GH_TOKEN=$(gh auth token --user <owner>) gh release create v<version> -R <owner>/<repository> --verify-tag --title "brolgac <version> \"<name>\"" --notes-file <(tail -n +5 docs/releases/<version>.md | sed "s,](#,](https://github.com/<owner>/<repository>/blob/v<version>/docs/releases/<version>.md#,g") brolgac-<version>-*.tar.gz SHA256SUMS status.html`
   The notes file opens with its heading, a blank line, its date and a blank line, which it needs in the repository. The release page shows the title and the time itself, so `tail -n +5` leaves those four lines out. A release page gives headings no anchors, so the `sed` points each link to a section (`](#…)`) at the notes file under the tag, where the anchors exist.
4. Compare the sha256 that the release page shows beside each archive with its line in `SHA256SUMS`. GitHub computes that digest from the file it stores, so no download is needed.
5. Install the release with mise, in a fresh Ubuntu 26.04 container and a fresh 24.04 one, each with a JDK 25, `gcc` and `libc6-dev`, and on a Mac with the Command Line Tools. `INSTALL.md` has the command and its limits. The step publishes nothing, so a reviewer or an agent may run it after the owner has made the release.
   - Install mise from `https://mise.run`, then run `mise use github:brolgac/brolga@<version>`. A pinned version works for a pre-release and for a release under 24 hours old. Where the repository is private, pass the token in `GITHUB_TOKEN` at run time only (`docker run -e GITHUB_TOKEN`, with no value on the command line), and never write it to a file or an image.
   - `brolgac --version` must print the release and `standard library index matches this compiler`.
   - `javac --release 25 -d classes Hello.java`, `brolgac -cp classes --main Hello -o hello` and `./hello` must print `Hello, world!`, run through `mise exec --`.
   - For a release that is not a pre-release and is older than 24 hours, also run `mise use github:brolgac/brolga` with no version, which must resolve to this release. For a pre-release it fails with `no versions found`, which is mise's documented default, so skip this run.
   - Add `java = "temurin-25"` to the `mise.toml`, run `mise install`, and repeat the build with no JDK on the system.
   - The archive's name and folder layout are what mise's autodetection reads: one top-level folder holding `bin/`, with the repository name at the start of the file name. A change to either needs this step run again before the release.

A release is never edited to replace its archive. A mistake gets a new version.

## What goes in a milestone

A release has a theme, written as the first sentence of its milestone's description, and it is written before the first issue is added. An issue joins the milestone only when the theme needs it.

- An issue found while the release is being built goes to the milestone whose theme it serves. When none does, it goes to "After 0.1" or its later equivalent, and not to the release in progress because that one is next.
- A `help wanted` issue for contributors needs no release milestone. It ships in whichever release is open when it merges.
- A speed regression against the last release joins the milestone only when the theme is about speed, or when the owner says it must not ship. Otherwise the release notes list it.
- Before the release is cut, each open issue in the milestone is either finished or moved out with one line saying why it does not serve the theme.

The reviewer checks the milestone against its theme when adding an issue, and again at each release.

## Names

Each release has a name from cranes and their dancing or flight, one that anyone would recognise. The private 0.0.x releases used dances. 0.1.0, the first public release, is "First Dance". 0.2.0 is "Taking Wing". The name is in the heading of the notes and in the release title.

## GitHub protection on the public release day (owner)

Before accepting an outside pull request, make the repository public and set these controls in order:

1. Create a [tag ruleset](https://docs.github.com/en/repositories/configuring-branches-and-merges-in-your-repository/managing-rulesets/available-rules-for-rulesets) matching `*`. Restrict tag creation, updates and deletion, with only @nanodeath allowed to bypass those restrictions. This covers release tags and other tag names. Trial whether this setting stops another account with write access from creating, moving or deleting a tag, and whether its bypass skips other rules too; the documentation does not settle the exact bypass behavior.
2. [Enable release immutability](https://docs.github.com/en/code-security/how-tos/secure-your-supply-chain/establish-provenance-and-integrity/prevent-release-changes) before publishing any release. It applies only to future releases. Attach all assets to a draft before publishing it. Trial whether a writer can replace an asset after publication or publish a new release from a tag outside protected `main`. The documentation does not establish which copy of `site.yml` GitHub uses when the release tag and default branch differ; trial that too before relying on the Pages workflow.
3. Create two [rulesets for `main`](https://docs.github.com/en/repositories/configuring-branches-and-merges-in-your-repository/managing-rulesets/available-rules-for-rulesets). The first blocks force pushes and deletion and requires signed commits, and its bypass list is empty. The second restricts updates and requires a pull request with **1 required approval**. Only organization admins and the merge bot's team may bypass it, because the bot pushes its merges directly. The team has to be visible, because GitHub leaves secret teams out of bypass lists. In the second ruleset, dismiss stale pull request approvals when new commits are pushed, require approval of the most recent reviewable push, and require code owner review. Code owner review was off after the import of 2026-12-21, so check it after importing a file. Include @nanodeath's ownership of `.github/`, the check scripts, `tests/status/recalled-verdicts.toml`, `AGENTS.md`, `CONTRIBUTING.md` and `CODEOWNERS`. Permit the merge commit method so each issue's commit remains visible. Trial whether code owner approval survives a later change to an owned file, and whether GitHub's merge commit is verified and can have the subject `Merge branch '<name>' into main`; the documentation does not settle those cases for this repository.
4. Set the organization and repository [default `GITHUB_TOKEN` permissions](https://docs.github.com/en/repositories/managing-your-repositorys-settings-and-features/enabling-features-for-your-repository/managing-github-actions-settings-for-a-repository) to **read-only**. Keep the default fork token read-only too. Confirm the effective settings in the public repository; organization settings can limit what the repository can select.
5. Leave [Allow GitHub Actions to create and approve pull requests](https://docs.github.com/en/repositories/managing-your-repositorys-settings-and-features/enabling-features-for-your-repository/managing-github-actions-settings-for-a-repository) **off** at the organization and repository levels. Confirm the effective setting in the public repository.
6. Store [no repository or organization Actions secrets](https://docs.github.com/en/actions/reference/security/secure-use) for this repository. Confirm the secrets lists are empty before runs are approved.
7. [Require the OpenJDK comparison check](https://docs.github.com/en/repositories/configuring-branches-and-merges-in-your-repository/managing-rulesets/available-rules-for-rulesets) from **GitHub Actions** as its source, after that workflow has landed and passed. A status set by the merge bot is not this check. Require the small pull request check only after its first public run passes. The comparison runs the pull request's own copy of `compare-openjdk.yml`, because its [`pull_request` workflow uses the proposed merge](https://docs.github.com/en/actions/reference/workflows-and-actions/events-that-trigger-workflows). @nanodeath reviews every `.github/` change before approving its run; never merge a pull request changing `.github/` on the strength of its own green check. Trial whether another Actions job with the same name can satisfy the required check; GitHub's documentation does not settle two jobs with one name.
8. Set the repository's [Actions policy](https://docs.github.com/en/repositories/managing-your-repositorys-settings-and-features/enabling-features-for-your-repository/managing-github-actions-settings-for-a-repository) to **Require approval for all external contributors** before their pull request runs. @nanodeath reads and approves each run; GitHub also permits an account with write access to approve, so keep that access narrow. Do not pass secrets to pull request runs. Approve a run only after reading the contribution. Trial whether a new push requires another run approval and whether concurrency groups can cancel another fork's run; the documentation does not settle these behaviors.
9. Run the trials above on the public repository before accepting outside pull requests. Include a pull request with an edited `.github/` workflow, a same-name check, a later push to an owned file, a release from an off-`main` tag, and attempts to change a published release. Also trial honest library pull requests with an edited TeaVM class, a `jstdlib` file absent from OpenJDK, and a change outside a method body before making comparison required. The GitHub comparison reads verdicts from the protected base: if it flags library code, put the needed verdicts in `tests/status/recalled-verdicts.toml` on `main` first through a separate owner-reviewed change, then have the contributor push a new commit so the comparison uses the new base. A rerun keeps the old event's base SHA, as [GitHub documents](https://docs.github.com/en/actions/how-tos/manage-workflow-runs/re-run-workflows-and-jobs).

## After

- The web page is not published yet (#395). Once it is: build the web page in a checkout of the release commit, because its links name files under the release's tag: `just site --status status.html --repo https://github.com/<owner>/<repository>`, with the `status.html` the release attached. Add `--main-status <page>` with the page of the last nightly verify of `main`. It stops on a link that leads nowhere and on text it cannot render. Read `target/site/index.html` in a browser. The owner publishes the folder.
- Close the release issue and the milestone.
- Bump the version in `[workspace.package]` on a branch, as the first change of the next milestone.
- Write down what the release step taught, as issues in the next milestone.
