# AGENTS.md

Android app (pure Java, no Kotlin) that exposes a local SOCKS5 proxy whose upstream is a remote `dumbpipe` (iroh) peer; optional VPN mode pipes traffic through tun2socks into that proxy. Single Gradle module `:app`; package/namespace/applicationId `su.weavedwires.iroh.vpn`; default branch `master`.

## Commands

```sh
./gradlew :app:testDebugUnitTest                 # JVM unit tests, no device/emulator
./gradlew :app:testDebugUnitTest --tests "su.weavedwires.iroh.vpn.model.IrohSocksLinkTest"
./gradlew assembleDebug
./gradlew assembleRelease                        # requires keystore.properties (local only)
```

- Java toolchain 17 for compilation; Gradle daemon runs on JVM 21 (pinned in `gradle/gradle-daemon-jvm.properties`). Gradle 9.8, AGP 9.5.3, minSdk 23.
- `compileSdk` uses the new AGP 9.4 DSL (`compileSdk { version = release(37) }`) — do not rewrite it as `compileSdk = 37`.
- Core library desugaring is enabled (`compileOptions.isCoreLibraryDesugaringEnabled` + `desugar_jdk_libs` in `libs.versions.toml`): something like `java.util.function.Supplier` (API 24) runs on API 23. Do not drop it. minSdk 23 is the floor imposed by the AndroidX versions in use.
- Release signing reads the gitignored `keystore.properties` (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`) plus `release.jks`; both are local-only. There is no CI in this repo.
- Unit tests are the only configured verification. No lint/format config.

## Native binaries are gitignored (build them before running)

`app/src/main/jniLibs/<abi>/*.so` are **not tracked** (`.gitignore`). `assemble*` succeeds without them, but the app fails at runtime with `native binary not found`.

- `libdumbpipe.so` — the Rust `dumbpipe` CLI, run as a subprocess.
- `libhev-socks5-tunnel.so` — tun2socks JNI library.
- Rebuild (both need an Android NDK; auto-detected from `$ANDROID_NDK_ROOT`/`$NDK_HOME`/`~/Android/Sdk/ndk`):
  - `./scripts/build_dumbpipe.sh` — cross-compiles Rust for 4 ABIs and installs them into `jniLibs`. Sibling repo from `$DUMBPIPE_DIR` or the gitignored `./dumbpipe` symlink (→ `../dumbpipe-over-chatmail`); needs `rustup` targets, API defaults to 24 (fine at minSdk 23: the only newer libc symbol is a weak `getrandom`).
  - `./scripts/sync_sockstun.sh` — ndk-build, pinned to `APP_PLATFORM=android-23`. Sibling source from `$SOCKSTUN_DIR` or `../sockstun`. Do not raise the platform: ndk-build forces `-D_FORTIFY_SOURCE=2`, and from API 24 the fortified `write()` needs `__write_chk@LIBC_N`, which is missing on API 23 (the library then fails to load).
  - `./scripts/sync_dumbpipe.sh` — downloads the four Android assets from the `weavedwires/dumbpipe-over-chatmail` GitHub release and verifies them against its `checksums.txt`. No Rust/NDK/sibling checkout needed. The tag defaults to the `DUMBPIPE_VERSION` pinned in the script; keep it equal to the one in `.github/workflows/android.yml` (`DUMBPIPE_VERSION=latest` follows the newest release).
- Fresh clones have no symlinks: point `DUMBPIPE_DIR` / `SOCKSTUN_DIR` at the sibling checkouts.
- Keep the `lib` prefix: only `lib*.so` gets extracted from non-debuggable APKs, and `packaging.jniLibs.useLegacyPackaging = true` keeps them extracted to `nativeLibraryDir` so the executable can run.
- JNI class name is baked in at build time (`PKGNAME=su/weavedwires/iroh/vpn/tun`, `CLSNAME=TunNativeTool`, see `sync_sockstun.sh`) and must match `tun/TunNativeTool`. `TunNativeToolBindingTest` guards this; do not remove its `TProxy*` native methods.

## dumbpipe runtime contract

`ProxyNativeTool` invokes `libdumbpipe.so connect-net --addr <host>:<port> [--no-direct] [--dns-server a,b] <ticket>` for the proxy service (see `proxy/ProxyNativeTool.java`): one address covers both TCP and UDP, TCP rides pooled streams and UDP rides QUIC datagrams. The MTU comes from the settings (`SettingsRepository.getMtu()`, default `Constant.DEFAULT_MTU` = 1500, i.e. Android's own default and the usual Ethernet value) and is applied both to the tun device and to the hev config: a QUIC datagram cannot exceed the path MTU minus QUIC/UDP/IP overhead (~1400 bytes measured, 1500 already dies), and an oversized datagram is dropped silently, never fragmented. `--no-direct` (settings checkbox `direct_connections_switch` when unchecked) makes the relay the only transport, which is what keeps the tunnel alive under carrier whitelisting. Throwaway ping probes use `connect-tcp --addr …` instead (`startTcp`) — no UDP listener and no datagram link, which keeps rapid concurrent probes cheap. The binary is resolved as `Constant.IROH_BINARY_NAME + ".so"` = `libdumbpipe.so` from `applicationInfo.nativeLibraryDir` (`IrohProxyApp.java:32`). Keep flags in sync with the `dumbpipe` CLI (sibling repo, pinned as `DUMBPIPE_VERSION` in `.github/workflows/android.yml`).

## Data model / deep links

- `Subscription` is the aggregate root: `LocalSubscription` (`id = 0`, name from `R.string.servers_wrapper`, built at runtime from the `CONNECTIONS` pref set, never persisted, never refreshed) and `RemoteSubscription` (persisted as a JSON array under the `SUBSCRIPTIONS` pref key, holds `java.net.URL`, `sourceName` from `#profile-title`, optional `customName`, `updatedAt`). Subscriptions render as `SubscribeCard` items inside one `RecyclerView`; rows are plain inflated views, not a nested list.
- Manual connections stay in `CONNECTIONS` via `ConnectionRepository` — the old format is untouched, so there is no migration. `SubscriptionRepository` composes both stores; `SELECTED` is still a single connection id (local and remote ids share one counter, fed by `IdGenerator.notifyUsed` on load).
- URI scheme `irohsocks://user:password@ticket#name`. `model/IrohSocksLink.java` is the parser/spec and is unit-tested; percent-encode components. `IrohSocksLink.matches` decides the input kind.
- Import: `irohsocks://` goes to the local subscription; `http(s)://` is fetched by `net/SubscriptionFetcher` on `HttpURLConnection` (redirects are followed manually, `setInstanceFollowRedirects(false)`, at most `Constant.FETCH_MAX_REDIRECTS`). A redirect to `irohsocks://` yields a single-connection remote subscription named `Подписка #<id>`; a `text/*` body is parsed line by line by `model/SubscriptionParser` (`#profile-title`, `irohsocks://` lines, everything else ignored). Remote subscriptions refresh in `MainActivity.onCreate` and by the per-card button.
- Ping measures through a shared per-ticket `libdumbpipe.so connect-tcp --mux 1` tunnel (`ping/PingTunnel`): the first tap starts it (up to 3 attempts, a 2 s cooldown after a failed start), parallel taps reuse it, and it stops 5 s after the last measurement finishes. `ping/Socks5Probe` times only the request: tunnel setup is unbounded and `PING_TIMEOUT_MS` starts at the SOCKS CONNECT. The ping package uses plain `Executor`s — no `CompletableFuture`, which is API 24 and not covered by desugaring; `SettingsRepository.isPingParallel()` switches between 4 parallel probes and a single-thread queue and is exposed as the `ping_parallel_switch` setting.
- Connections persist encrypted via `ConnectionRepository` / `SubscriptionRepository` (`SecurePrefs` → `EncryptedSharedPreferences`, with a plain-prefs fallback); app settings use plain `SharedPreferences` (`SettingsRepository`). Default mode is `VPN`; `PROXY` skips VpnService/tun2socks.
- Entry points: `activity/MainActivity` (launcher + link handler), `ProxyService` (VpnService foreground service), `IrohProxyApp` (owns `NativeTool` singletons and `newProxyRunner()` for throwaway tunnels).

## Conventions

- UI text is Russian; all user-facing strings live in `res/values/strings.xml` — no hardcoded text, including toasts/snackbars.
