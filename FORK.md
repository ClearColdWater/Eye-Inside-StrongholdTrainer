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
- Java release 8

## Build

```powershell
.\scripts\dev.ps1 -Task build
```

## Run client

```powershell
.\scripts\dev.ps1 -Task runClient
```

The launcher defaults to `C:\Program Files\Microsoft\jdk-17.0.7.7-hotspot`; override with `-JavaHome`.

## Fork changes

- Modernized Gradle/Loom/Shadow and switched to Fabric Loader 0.20.1.
- Added the Gradle 8.14 wrapper.
- Removed the obsolete `databreaker` runtime dependency.
- Updated the access widener to v2.
- Bundled TensorFlow through the `shadow` configuration and remapped the shadow jar.
- Added `scripts/dev.ps1` for JDK 17 builds.
