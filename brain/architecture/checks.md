# Verification

GitHub runs the package and integration job on every pull request, including
stacked targets, and on pushes to master. The job also supports manual runs.
Pull requests run on hosted Linux without release credentials.

The local gate checks committed changes against the PR target. It validates the
managed files, decision register, documentation links and review budget, then
runs lint, packaging, integration tests and security scans. Use a Linux machine
with a full Git checkout. Run the device exercises in the [test guide](../../test/README.md)
separately. The browser test uses a disposable profile and a simulated TV.

Discovery and the Nightglass round trip each run in a disposable network
namespace with a dummy multicast interface. Local runs create a user namespace.
On GitHub-hosted runners, sudo sets up the network and setpriv returns to the
runner's UID and GID before starting the test. A setup failure stops the job.

The PR evidence job compares the merge base and proposed commit on one runner.
It captures the real extension settings page with the same viewport and records
startup time and memory. It does not measure video latency. The weekly audit
checks full history. PR scans report newly introduced findings.

## Line coverage

The final integration step requires a report for every tracked source and at
least 98% of executable lines covered. The gate sums hits and executable lines
across files and compares integer counts before rounding. It rejects missing
sources even when the measured files meet the floor. GitHub shows the missing
paths and measured counts in the job summary.

JaCoCo covers the Android unit tests, Vitest collects V8 coverage for the
extension and gcov measures the OpenSSL and profile adapters. LLVM measures the Rust
plugin's native tests. For the Rust companion, LLVM combines unit test profiles
with profiles from the CLI running both directions through the Nightglass host.
The coverage build links a separately instrumented copy of the C library
with the gcov runtime from the same GCC installation. The bridge tests must
produce a nonempty profile for each instrumented C file. Missing data stops
collection before gcov can count all of that file's lines as missed.
The bridge tests run the Blood debug build under kcov. The release binary
runs separately during packaging. A kcov trace also covers the shell scripts,
including the Gradle wrapper. JaCoCo records the Gradle daemon evaluating
the build scripts. A line appearing in multiple generated classes counts
once and is covered if any class executed it.

Vitest runs the extension tests in Node and headless Chromium. The packaged
Chromium and Wasm integration tests check behavior separately. Their execution
does not contribute line hits to Vitest or the Wasm provider report.

The inventory starts from Git, including unfamiliar source types, executable
scripts and Gradle files. Test infrastructure includes the feasibility lab,
test harnesses and repository checks. Static assets, declarations, dependency
manifests and documentation have no executable lines.

## Sources

- [GitHub build](../../.github/workflows/ci.yml)
- [Local gate](../../mise-tasks/gate)
- [Coverage task](../../mise-tasks/coverage)
- [Collectors](../../test/coverage/collect.sh)
- [Coverage policy](../../test/coverage/report.py)
- [Test suite](../../.repo/test)
- [Isolated test network](../../test/network.sh)
- [Repository checks](../../.github/workflows/baseline.yml)
- [Comparison workload](../../.repo/scenario.py)
