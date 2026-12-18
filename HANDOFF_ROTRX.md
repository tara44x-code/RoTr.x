# RoTr.x: handoff for the next chat

Owner: tara44x-code (talks in Iraqi Arabic, plays on a REDMAGIC Astra tablet: Snapdragon 8 Elite /
Adreno 830, Android 16, landscape). The owner cannot build locally: every change goes through GitHub
Actions, and the APK is downloaded from the release. The owner expects every change to be checked
before delivery, and honesty about what was only tested on the host and not on the device.

## Project
- Fork of the MIT project `Rinto02/rise-of-the-tomb-raider-android-aot` (upstream commit
  `933d2d731ebee110c017a2a7196723eafc19297e`, after release v0.2.0). Native ARM64 AOT port: Cranelift
  precompiles the owner's ROTTR.exe at first launch, then locks (no JIT). Clean-room Win64 HLE runtime,
  DXVK-Native D3D11 to Vulkan, SDL3.
- Same idea as the owner's earlier project `tara44x-code/Dmc.Hellgate` (see its HANDOFF_HELLGATE.md).
- Owner report before the fork: the upstream build ran at 54–60 FPS on the REDMAGIC.
- Package `com.rotrx.android` (Java namespace stays `com.rottr.android`), so it installs next to the
  upstream app. Version `0.2.0-rotrx.N`; versionCode = 1000 + CI run number.
- Signing: `android/rotrx-release.p12` (PKCS12, alias `rottrrecomp`, password `rotrx2026`), committed
  on purpose. The audit (`tools/audit_clean_tree.py`) allows exactly this file.
- CI: `.github/workflows/build-aot-apk.yml`. Builder image in `ghcr.io/<owner>/rotrx-builder`. On
  main it publishes the release tag `latest`: `RoTr.x.apk`, `RoTr.x.apk.sha256`, `version.json`.

## Engine notes for the trainer (differs from Hellgate)
- ROTTR uses Crystal Dynamics' Foundation engine, not Unreal: no GNames / GObjects name tables.
  The engine report has to work on values and pointers (value-diff scans), not on names.
- The guest runs in the same process as the app, so memory reads and writes are direct.
- Guest x86 code is AOT-compiled and locked: patching x86 bytes has no effect. Cheats must write data,
  or add a hook in the runtime / AOT layer at a known guest function address.

## Planned features (owner's list)
1. Arabic landscape tablet launcher: looping theme video, button sounds, neon look, round icon.
2. Owner's start-up video from Start until the game is playable (also covers first-launch AOT).
3. ⚡ trainer with automatic cheats and per-cheat status. Priority: infinite health, high damage.
   Then infinite ammo, resources / XP / skill points, speed, slow motion.
4. "🧪 فحص المحرك" report to find addresses.
5. Touch buttons in several shapes with per-button position and size; hide with a gamepad.
6. Gyroscope for camera and aim, sensitivity and invert.
7. 📷 screenshot, FPS and temperature pill, thermal protection.
8. Graphics: FPS cap 30/60/90/120, render resolution, shadows, textures, effects, full screen / 16:9.
9. Crash report after the game closes, and an update button (reads `version.json`).

## Status
- 0.2.0-rotrx.1: upstream imported, package renamed, CI adapted (own GHCR image, committed key,
  release publishing). No feature work yet.
