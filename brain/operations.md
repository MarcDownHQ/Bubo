# Operations

## Build

`./build.sh` checks, tests and packages everything except Nightglass into
`dist/` with a `SHA256SUMS` file. `./nightglass/build.sh` adds the companion and
the Wasm provider and needs the main build first. APKs use the local debug key
unless the `BUBO_KEYSTORE` variables are set, see the
[README](../README.md#switching-android-apps).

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
