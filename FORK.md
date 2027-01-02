# Eye Inside StrongholdTrainer fork

Upstream: `https://github.com/mjtb49/StrongholdTrainer.git`  
Base commit: `53902d8835531fdfc214dd212997c063e4ddd007`

## Build stack

- JDK 17
- Gradle 8.14
- Fabric Loom 1.10.5
- Fabric Loader 0.20.1
- Yarn `1.16.1+build.21`
- Minecraft 1.16.1
- Shadow 8.1.1
- Java release 17

## Build

```powershell
.\scripts\dev.ps1 -Task build
```

## Run client

```powershell
.\scripts\dev.ps1 -Task runClient
```

The launcher defaults to `C:\Program Files\Microsoft\jdk-17.0.7.7-hotspot`; override with `-JavaHome`.

## Install the Eye Inside Next development bridge

From the Eye Inside Next parent directory, build the backend for Loom's game directory.

```powershell
python tools/build.py --all --minecraft-dir StrongholdTrainer/run
```

This checkout uses protocol 2. The mod starts the local bridge, sends the current observation history and polls for estimates. The Eye Belief settings page discovers filter cores and their fields from the bridge. Use Reload after adding or rebuilding a core. A new JAR is only needed for mod changes.

A release build uses the target-specific Gradle property `-PtargetPlatform=windows-x64`, `linux-x64`, `macos-arm64` or `macos-x64`. The parent packaging step embeds the offline installer payload in the remapped JAR. Apple Silicon skips the Native pipeline, its model assets and TensorFlow-dependent statistics.

The parent project documents the current interface in `docs/cores.md` and `docs/runtime.md`. Run `python tools/test_java.py` from that project to exercise the Java session, configuration migration and native sampling together.

## Floor map

Under **Controls → Stronghold Map**, N toggles the minimap, holding K doubles its coverage at fixed scale, and M opens the non-pausing map. Both maps require Hints. The minimap rotates with the player by default and shows 48 × 48 blocks at 35% of screen height. Both sight modes use circles and links where there is no public footprint. Frontiers & branches shows cyan observation leaves and amber side probabilities from the digest's optional `side_branch_prob`. Switch to Local exits for white door totals, including backtracking. Probabilities use one decimal place in percent. Native preserves raw model weights. The floor map package shares one projection for both views. It applies the active environment's visibility snapshot before fitting or hit testing. A separate per-run trace records physical movement. Map preferences are stored in the `floorMap` object in `strongholdOptions.json`.

The companion bridge provides `map_view` and `map_frontiers` on begin and step. Only `map_frontiers` identifies observation leaves eligible for probability labels. Unentered rooms can have observed children. The client checks entry events against entered parents independently of map labels. Rebuild the development backend when changing these messages. The parent project's `tools/test_java.py` exercises the visibility projection and a live backend session.

## Earlier fork changes

The R1 to R3 entries describe earlier versions. Their installer, sampler fields and protocol have been superseded.

- Modernized Gradle/Loom/Shadow and switched to Fabric Loader 0.20.1.
- Added the Gradle 8.14 wrapper.
- Removed the obsolete `databreaker` runtime dependency.
- Updated the access widener to v2.
- Bundled TensorFlow through the `shadow` configuration and remapped the shadow jar.
- Added `scripts/dev.ps1` for JDK 17 builds.
- Added the R1 Eye Inside backend lifecycle. `ML Pipeline` selects Native or Eye Inside; the backend starts on the first Eye Inside activation and stays alive until Minecraft exits.
- Backend startup failures (including `STARTUP_TIMEOUT`) and crashes after READY are reported in chat and retried with the existing backoff, up to five attempts.
- Added the R2a Short Sighted + Eye Belief path: ancestry-hash room identity, `begin`/`step`, one BeliefDigest per batch, and first-door aggregation for the short-sighted environment.
- Native room frames and room text remain shared; only Native model-dependent door hints are gated off under Eye Inside.
- Added `Ground Truth` and `Predicted` boolean options; Eye Inside uses those labels, while Native keeps `Perfect Choice` and `Model Choice`. `Environment` and `Eye Belief` model selection are live in the settings row.
- Added a `Hints Settings...` page for Player Trace, Door Labels, Ground Truth and Predicted; the main options page keeps Hints, Environment/Model Settings placeholders, and the remaining general options.
- Run timing and completion statistics remain active under Eye Inside: the stats listener fills Native model policies when the render listener is gated off, and listener failures no longer abort the server tick.
- The R2a protocol no longer uses request ids and does not send boxes, roots or configuration.
- The R2a install copies `bridge/server.py`, `bridge/eye_inside_session.py`, `ml/` and `eye_belief/` into `.eye_inside`, and writes `msys2Bin`.
- Added the R2b configuration and wormhole decomposition:
  - `Allow Wormholes` is a client-local Eye Inside pipeline option on `STOptionsScreen` (`OptionTracker.Option.ALLOW_WORMHOLES`); when enabled, `EyeInsidePathListener` decomposes jumps that skip rooms into consecutive ancestor entries in a single `step` batch without exposing `allow_wormholes` in the Python protocol.
  - `capabilities` carries `config` schemas for environments and models; `Eye Belief` exposes its particle filter sampler parameters (`initial_particles`, `epoch`, `bootstrap_epochs`, `resample_threshold`, `unique_ancestors_threshold`, `seed`), shared across environments under `model:eye_belief` in `OptionTracker.Option.EYE_INSIDE_CONFIG`.
  - Added `EyeInsideConfigSchema`, `EyeInsideSettings` and `EyeInsideConfigScreen`; `begin` accepts optional `config` and `configure` updates active session parameters without resetting the environment or recomputing `BeliefDigest`.
- Added R3 run reset, mid-run pipeline/reconnect sync and PortalRoom completion gating:
  - `STOptionsScreen` adds `Reset Run to Stronghold Entrance` (`MinecraftServerAccessor.resetCurrentStronghold()`), which detaches listeners, clears rendered cuboids/tracers, teleports the player back to the current stronghold's starter staircase, and restarts path/timer/Eye Inside tracking on the next tick.
  - `EyeInsidePathListener` tracks `EyeInsideRuntime.getSessionGeneration()` instead of locking eligibility at path attach: switching to Eye Inside mid-run, changing the Eye Inside environment, or reconnecting after a backend restart automatically resets local sync state and replays `StrongholdPath.history` via `begin` + a single batched `step`.
  - Reaching `PortalRoom` or `PATH_COMPLETE` marks the Eye Inside run completed, clears door rendering, and stops sending subsequent room entries to Python.
  - Guarded `MixinClientPlayNetworkHandler.onGameJoin` against `null` `StrongholdGenerator.Start`.
