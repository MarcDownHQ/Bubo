# Operations

## Build

`./build.sh` checks, tests and packages everything except Nightglass into
`dist/` with a `SHA256SUMS` file. `./nightglass/build.sh` adds the companion and
the Wasm provider and needs the main build first. APKs use the local debug key
unless there is a [release key](#release-key).

## Install

The [README](../README.md#set-up-bubo) covers the TV, phone, extension and
desktop helper. `bubo-bridge install` writes a native messaging manifest for
each Chromium browser profile folder it finds, holding the helper's absolute
path. Moving the helper means running it again. `uninstall` removes them.

## Verify

`mise run check` while editing, then `BASE_REF=origin/<target> mise run gate` on
committed work. [checks.md](architecture/checks.md) explains what each one covers
and the [test guide](../test/README.md) lists requirements and device exercises.

## Stored state

| Device | Location | Holds |
|---|---|---|
| Phone, TV | Android keystore, alias `identity` | The private key. It cannot be exported. |
| Phone, TV | `peers` preferences | Paired devices. The phone also keeps the last address that worked. |
| Phone | `browsers` preferences | One random key per linked browser |
| Phone | `cast_rotation` preferences | Rotation settings to restore, only during app sharing |
| Desktop | `$BUBO_HOME`, else `$XDG_CONFIG_HOME/bubo` or `~/.config/bubo` | `identity.pem`, `tvs.json`, `bridge.lock` |
| Extension | `chrome.storage.local` | The last TV and, on Android, the phone link key |
| Nightglass receiver | `$XDG_CONFIG_HOME/bubo-nightglass` or `~/.config/bubo-nightglass` | `receiver.pem`, `key`, one file per approved sender under `peers/` |

Android backup is off, so a reinstall makes a new identity and every pairing
has to be repeated. Changing an application ID has the same effect.

## Ports

| Port | Listener | Reachable from |
|---|---|---|
| TCP 46980 | TV app, Nightglass receiver | Local network addresses |
| TCP 46981 | Phone app's browser bridge, when turned on | The phone itself |
| TCP 46982 | Nightglass player endpoint | The computer itself |
| UDP 5353 | mDNS | Local network |

If 46980 is taken, the TV app picks a free port, advertises it and shows it with
the address. The Nightglass receiver stops with an error instead.

## Release

Releases need explicit authorization. Follow the
[release skill](../.claude/skills/release/SKILL.md) and
[DEC-20261228-749ed7](decisions/DEC-20261228-749ed7-release-bump-files.md) for the
version files that move together. PR builds never hold signing material.

Pushing a `v*.*.*` tag starts [release.yml](../.github/workflows/release.yml):

1. `mise run release-check <tag>` refuses a tag that is off master, disagrees
   with a version file, reuses an Android version code or has no
   [changelog](../CHANGELOG.md) section.
2. The full CI job runs on the tagged commit.
3. `build.sh` runs on Ubuntu 24.04 with the release key. The job checks both
   certificates.
4. The GitHub release gets the two APKs, the extension, the desktop helper and
   `SHA256SUMS`. A tag with a suffix, such as `v2.0.0-beta.1`, is a pre-release.

A pre-release tag keeps the plain version in the version files and still needs
a higher Android version code. Nightglass is not part of the release.

The released helper needs OpenSSL 3 and glibc 2.36 or later. A helper built on a
distribution with OpenSSL 4 needs OpenSSL 4.

### Release key

One key signs both APKs. Android only updates an app to a build signed with the
same key, so losing it means everyone has to uninstall and pair again.

It lives on the maintainer's machine in `~/.config/bubo-release/`, which holds
`bubo-release.keystore`, `keystore.password` and `keystore.properties`. The
build reads the properties file, or the `BUBO_KEYSTORE`,
`BUBO_KEYSTORE_PASSWORD`, `BUBO_KEY_ALIAS` and optional `BUBO_KEY_PASSWORD`
variables, which take priority. With `BUBO_REQUIRE_RELEASE_KEY=1` the build
stops if it finds neither. Keep the folder apart from `~/.config/bubo`, which
can be deleted to reset the desktop helper.

The `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD` and
`ANDROID_KEY_ALIAS` repository secrets hold a copy for the release workflow.
GitHub cannot show them again, so they are not a backup.

The certificate's SHA-256 fingerprint, as `apksigner verify --print-certs` shows it:

```text
68e9d5224f379ec61668fc333ad87329f385941102164e4e38b7a917b2c52fb3
```
