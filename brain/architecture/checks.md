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

## Sources

- [GitHub build](../../.github/workflows/ci.yml)
- [Local gate](../../mise-tasks/gate)
- [Test suite](../../.repo/test)
- [Isolated test network](../../test/network.sh)
- [Repository checks](../../.github/workflows/baseline.yml)
- [Comparison workload](../../.repo/scenario.py)
