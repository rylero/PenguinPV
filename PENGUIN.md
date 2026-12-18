# PenguinPV

PenguinPV is PhotonVision `main` plus [NAPA](https://github.com/zwatx/NAPA) AprilTag detection,
camera-mount calibration, camera kits and a tag-metered exposure assistant. It targets WPILib
2027 / SystemCore. The robot uses the photonlib built from this tree, published as the
**PenguinPV** vendordep, so the coprocessor and robot code always come from the same commit.

## Version

One version string identifies everything built from a commit:

```
v<WPILib version>-penguin.<build>      e.g.  v2027.0.0-alpha-7-penguin.1
```

The server jar (`PhotonVersion`), the photonlib/photontargeting Maven artifacts, `PenguinPV.json`
and the SystemCore `.ipk` all report it. It never collides with upstream tags (`v2027.0.0-alpha-2`,
`v2026.x`), and it names the WPILib release the robot project has to use.

All inputs live in [`penguin.properties`](penguin.properties):

| key | meaning |
| --- | --- |
| `penguinWpilibVersion` | WPILib the coprocessor and photonlib build against. Must match the robot project. |
| `penguinOpenCVversion` | WPILib's OpenCV build for that release (alpha-7 `2027-4.13.0-3`, alpha-8 `2027-4.13.0-4`). |
| `penguinBuild` | PenguinPV release counter for that WPILib. |
| `penguinMavenUrl` | Where robot projects fetch PenguinPV from (goes into `PenguinPV.json`). |

`settings.gradle` reads the file and sets `versionString` before any build script runs. The
WpilibTools plugin then skips its `git describe` fallback. Any key can be overridden for a single
build with `-P<key>=<value>`.

### Bumping

- **New PenguinPV release, same WPILib:** increment `penguinBuild`, commit, then tag
  `v<wpilib>-penguin.<build>`.
- **Move to a new WPILib (e.g. alpha-8 once CTRE ships it):** set `penguinWpilibVersion` and
  `penguinOpenCVversion` (copy the values from upstream's alpha bump commit, e.g. `4b8d9b50`), and
  reset `penguinBuild=1`. Then update the robot project's GradleRIO and re-import `PenguinPV.json`.

## Building

Use the WPILib JDK (`C:\Users\Public\wpilib\2027_alpha7\jdk`).

```
gradlew :photon-targeting:test :photon-core:test        # includes the NAPA tests
run-shadowjar.bat                                        # winx64 jar, UI included
run-shadowjar.bat linuxarm64                             # SystemCore / arm64 jar
python packaging/systemcore/build_ipk.py --jar photon-server/build/libs/photonvision-<version>-linuxarm64.jar
```

`build_ipk.py` takes the package version from `penguin.properties` unless you pass `--version`.

When building jars by hand, run `:photon-targeting:jar` before `:photon-server:shadowJar` in the
same Gradle invocation, as upstream CI does. Otherwise the jar has no photontargeting JNI and NAPA
fails with `UnsatisfiedLinkError`. Likewise, run photon-core tests together with
`:photon-targeting:test`.

## Publishing the vendordep

```
gradlew publishPenguinPV                                            # host platform (winx64: sim)
gradlew publishPenguinPV -Ponlylinuxsystemcore                      # robot natives (SystemCore)
```

The SystemCore run doesn't publish the server jar: its photon-targeting has no host natives, so
that jar would have no photontargetingJNI and would replace the host one.

This writes a static Maven repo with `org.photonvision:photonlib-java`, `photontargeting-java`,
`photonlib-cpp`, `photontargeting-cpp` (JNI + natives for the platform built),
`org.photonvision:PenguinPV-json:1.0`, and the server jar for the platform built,
`org.photonvision:photonvision-server:<version>:<platform>` (e.g. `winx86-64`, UI included). A robot
project can fetch that jar by `PenguinPV.json`'s version to run the real server against its
simulation (docs/sim-stream-camera.md), so the two can't drift apart. It also copies `PenguinPV.json` to the repo root. The JSON
artifact id differs from upstream's `photonlib-json` on purpose.

By default the repo is written to the `penguinMavenUrl` folder when that is a `file:` URL,
otherwise to `build/penguin-maven`. `-PpenguinMavenRepo=<dir>` overrides it. To host on GitHub
Pages, set `penguinMavenUrl=https://rylero.github.io/PenguinPV`, publish into a checkout of the
`maven` branch with `-PpenguinMavenRepo=<checkout>`, and push that branch.

In the robot project, remove `photonlib.json` and drop in `PenguinPV.json`. It declares a
`conflictsWith` on upstream photonlib, so having both is an error.

## Wire format

The packet serde is upstream's, generated from `photon-serde/messages`: nanosecond timestamps and
upstream message UUIDs. NAPA adds no fields to `PhotonPipelineResult`, so this fork stays
wire-compatible with a stock 2027 photonlib built from the same upstream commit.
