# Emulator startup / memory evidence (2026-11-25)

Target: `MazeStage_62` / `emulator-5554` / PICO Emulator 6.2.1.

## Reproduction

The previous build created both NOW and FUTURE render trees during Compose
composition. The emulator then reported:

- `Skipped 714 frames! The application may be doing too much work on its main thread.`
- `lowmemorykiller: Kill 'com.example.mazestage' ... reason: device is low on swap`
- `ActivityManager: Process com.example.mazestage ... has died`

The Spatial service had already created `YourStage` with `stageStyle=3` and
`immersion=100`; this was a resource-pressure failure, not a missing Spatial
stage registration.

## Fix applied

`MazeScene.create()` now creates the NOW layer first and stores a factory for the
FUTURE layer. The FUTURE render tree is created only on the first NOW/FUTURE
toggle. The optional 4.4 MB Tripo GLB is also excluded from the first frame;
the procedural gate remains active until an async asset-loading path is added.

## Verification

```text
testDebugUnitTest assembleDebug                 BUILD SUCCESSFUL
APK installed with pico-cli app install         Success
pico-cli app info ...                            running=true (PID 3698)
8+ minute log window                             no lowmemorykiller kill / ANR
SpatialSystemUI                                 YourStage, stageStyle=3, immersion=100
RenderWatchdog                                  focus=com.example.mazestage, advancing frames
```

The emulator's `capture screenshot --spatial` may still return black when its
FOV preview is not presenting the active spatial layer. That is a separate
preview limitation; use the app-running and RenderWatchdog evidence above for
startup health, and verify final visuals on a real headset or an emulator mode
that exposes the Spatial FOV.
