# Stack

| Component | Language | Main dependencies | Pinned in |
|---|---|---|---|
| Phone and TV apps | Java 17 for protocol and media, Kotlin with Compose for screens | Media3 ExoPlayer and Conscrypt (TV), Java-WebSocket (phone) | [phone](../android/phone/build.gradle), [TV](../android/tv/build.gradle), [plugins](../android/build.gradle) |
| Browser extension | TypeScript, Svelte | WXT, UnoCSS, Vitest | [package.json](../extension/package.json) and its lockfile |
| Desktop bridge | Blood, with a small C adapter | OpenSSL from the system | [package.blood](../desktop/package.blood), [mise.toml](../mise.toml) |
| Nightglass companion | Rust | openssl, mdns-sd, an installed FFmpeg for sending | [Cargo.toml](../nightglass/companion/Cargo.toml) |
| Nightglass provider | Rust to `wasm32-wasip2` | The Nightglass plugin contract | [Cargo.toml](../nightglass/plugin/Cargo.toml) |
| Coverage policy and integration tests | Node, with short shell scripts | Playwright, saxes | [package.json](../test/package.json) |

[mise.toml](../mise.toml) pins Java, Node, pnpm and Blood.
[rust-toolchain.toml](../rust-toolchain.toml) pins Rust with its Wasm target and
LLVM tools. The security scan pins its own scanners in [.repo/scan](../.repo/scan).

The TV app runs on Android 8 (API 26) or later and the phone app on Android 10
(API 29) or later. App sharing needs Android 14. Android gained TLS 1.3 in version
10, so the TV app bundles Conscrypt and uses it on older TVs. `:core` and `:design`
also target API 26 because the TV app uses them.
The extension needs Chromium 130. The bridge and the companion are Linux only.

The shared repository checks in `.repo/` are Python and use only its standard
library. Their files are managed by a template, see
[checks.md](architecture/checks.md).
