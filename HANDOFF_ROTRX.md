# RoTr.x: handoff for the next chat

Owner: tara44x-code (talks in Iraqi Arabic, plays on a REDMAGIC Astra tablet: Snapdragon 8 Elite /
Adreno 830, Android 16, landscape). The owner cannot build locally: every change goes through GitHub
Actions, and the APK is downloaded from the release. The owner expects every change to be checked
before delivery, and honesty about what was only tested on the host and not on the device.

## Project
- Fork of the MIT project `Rinto02/rise-of-the-tomb-raider-android-aot`. Since rotrx.8 the base is the
  release tag `v0.2.0` = `4b68c4004859cdfb39c9e60d0cd73ecb7c10f111`: the owner measured the upstream
  v0.2.0 APK at 54-60 FPS in gameplay on the REDMAGIC Astra, while our builds on `modern-dxvk` 38cbba1
  ran 11-22 FPS in the same areas even with the game's own lowest settings. rotrx.3-.7 were on
  `modern-dxvk`. Do not move the base forward again without an owner FPS comparison. Upstream `main` does NOT contain release
  v0.2.0 (real graphics registry, Win-FG x2, SGSR1/FSR1, DXVK 3.2.1); `modern-dxvk` does. rotrx.1/.2 were
  wrongly based on `main`; rotrx.3 rebased everything onto `modern-dxvk`.
- Reusable patch scripts for the launcher live in the chat history only; re-derive from the diff
  against upstream if the base changes again. Native ARM64 AOT port: Cranelift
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

## Launcher (RoTr.x changes)
- Arabic is the default `values/strings.xml` on every locale (values-de removed). Labels are live text
  in the system sans font (`arabic-ui-v1`); Teko and the English label sprites are not used.
- `gothic-ui-v1`: panel and rows drawn in code (dark glass, crimson neon, corner diamonds, blade on the
  focused row); ice icons tinted silver / white. The ice PNGs stay in the APK (CI counts 78).
- Background `res/drawable-nodpi/launcher_bg.jpg` = the owner's key art. Title = the owner's animated
  logo GIF keyed to alpha (`assets/title/rotrx_title.webp`, `title-anim-v1`, AnimatedImageDrawable).
- No upstream developer name in the UI: the repo row became "التحديثات"; MIT and third-party licence
  texts are in `assets/licenses/` behind the "التراخيص" row (required by the licences). CI fails if
  `Rinto02` appears in dex or resources.
- `ambient-v1` (AmbientView + Launcher): background slow push-in (scale 1.0-1.08, 16 s, reverse, infinite),
  snow with wind, rising crimson embers, moon glow pulse; paused in onPause.
- Icon: the owner's hooded portrait, background cut out, round, transparent adaptive background.
- About (Options page): only the developer line "المطور: مهند سات لنك 🤔", the updates row and the
  licences row. Location / help / about texts are no longer shown.
- `perf-v1` (2026-12-18, owner: gameplay 11-22 FPS, GPU 83 % at 22, with "balanced" = TressFX, SSR,
  tessellation, soft shadows, SMAA on). New 4th preset "perf" (أداء أقصى) in `rottr_apply_gfx_preset`:
  game-Low values, Medium textures, 2x filtering, FXAA, plus AmbientOcclusionQuality=0 and
  VolumetricLighting=0 (0 = Off assumed, not yet proven by a device log). Autotune now picks "perf" for
  every tier, Win-FG / motion blur / DOF off, and `rotrx_autotuned_v2` re-applies it once to existing
  installs (status line on the launcher says so).
- `autotune-v1`: "🎯 ضبط تلقائي للجهاز" row on Graphics, also applied once on first launch when the
  user never chose a resolution. SoC tiers: SM8750/8850/8845 and SM8735/8650/8635 -> h720, balanced,
  60 FPS, FXAA, SGSR1; SM8550/8475/8450 -> h640, balanced, 30; others -> 540, low, 30. RAM <= 9 GB -> low.
- `splash-v1` (RottrActivity): the owner's video `res/raw/rotrx_splash.mp4` (re-encoded, no audio, 3.7 MB)
  plays muted and looping in a black VideoView over the pad from game start; the boot progress text
  stays on top. It fades out 2.5 s after the first Present (nativeBootStats()[2] > 0).
- `gyro-v1` (PadView): TYPE_GYROSCOPE at SENSOR_DELAY_GAME, landscape mapping by display rotation,
  deadzone 0.03 rad/s, gain 0.55 x sensitivity, added to the touch right stick in `sendPad()`. Off while
  a finger owns the camera stick or swipe-look, in menus, the editor, or with a real gamepad. Prefs
  `rotrx_gyro_on` (default off), `rotrx_gyro_sens` (20..300 %), `rotrx_gyro_inv_x/y`; rows on Controls.
- Trainer (`trainer-v1`): native `android/native/rotrx_trainer.c` (+ `_jni.c`, `.h`), compiled into both
  libmain and libmain19; host test `tests/test_rotrx_trainer.c` runs in CI. Scans process memory regions
  (anon rw-p, `[anon:*]` heaps except dalvik/stack, the `memfd:w64heap` arena), resident pages only
  (mincore), reads/writes through process_vm_readv/writev. Per slot: exact int32 scans (first/next),
  unknown float = snapshot file in `cacheDir/trainer` then decreased/increased/unchanged; lock <= 64
  addresses (value / current), freeze thread every 100 ms. Report: regions, locked addresses, 256 bytes
  around each, level-1 pointers inside the exe image.
- `TrainerPanel.java`: ⚡ button top-left in the game (translationZ, never bringToFront), Arabic cards:
  0 health (unknown float, lock current), 1 ammo (exact, lock current), 2 resources (999), 3 skill points
  (99), 4 XP (typed value), 5 coins (9999). Built-in number pad (no soft keyboard over SDL). Status line
  per cheat from nativeTrStatus (addresses / writes / failures). Damage, speed and slow motion are NOT
  done: they need code hooks or known addresses from the owner's report.
- trainer-v3 (rotrx.10): layout facts from the owner's CE table (author mul0, "1.0 build 0.0_64", all
  scripts are code hooks, unusable as such): health component H = [P+0x2A8], int hp at H+0x28, float hp
  at H+0x2C, int max at P+0x2C4, player flag [[H+8]+0x20] != 0; item/ammo counts are WORDs at node+0x0C
  (node = {next, id@8, count@0xC}); skill points int32 at obj+0x44; clip int32 at weapon+0x588.
  `tr_struct_probe` finds the godmode instruction bytes in the mapped exe (masked AOB) and takes the
  offsets from it. `tr_actors_scan` walks resident memory for P/H pairs; god = keep player hp at max;
  damage = for flag==0 actors scale each hp drop x5; rescan every ~12 s. Ammo, resources, coins scan as
  int16; resources lock walks the item list and sets every count to 999 (TR_MAX_LOCK 512).
  Owner's rotrx.9 report: int32 scans never converged (2.4 M results) = wrong width.
- hooks-v1 (rotrx.13): FLiNG/CE-style cheats inside the AOT. `jit/src/lower.rs` `lower_insn` emits
  flush -> call `HelperId::Hook` (22, `se_jit_hook` in memory.rs) -> reload before any guest pc in the hook
  set (`w64_jit_set_hooks`, lib.rs; sorted Vec + binary search). The hook set is part of the disk-cache key
  (`<sha16>h<sha8 of pcs>`), so the first launch after adding hooks recompiles once.
  `runtime/src/w64_jit.c` calls weak `rotrx_hooks_setup(base,size)` before `w64_jit_init`;
  `android/native/rotrx_hooks.c` finds the CE table byte patterns in the mapped exe (god at the
  `mov rax,[rcx+2A8]` start, ammo `movzx eax,[r8+0C]`, items pattern+18 `movzx eax,[rax+0C]`, skill
  `mov ebx,[rax+44]`, reload `mov ecx,[rdi+588]`) and does the scripts' data writes in the callback
  (registers from SeCpu r[16], identity memory). Damage x5 shares the god site (enemies = flag 0,
  per-H last-hp table). Host test `tests/test_rotrx_hooks.c` in CI. Rust not compiled locally (no
  crates offline): CI is the compile check.
- speed-v1: `w64_guest_ns()` in k32_sync.c scales the guest-visible clock (QPC, GetTickCount(64),
  timeGetTime) by `w64_time_scale`, continuous and monotonic; runtime-internal timing stays real.
- Panel (rotrx.13): toggles for god, damage x5, ammo 999, no reload, items 999, skill 99, speed x2,
  slow x0.5; coins remain a manual word search. Report starts with per-hook found/hits/writes.
- ct-v1 (rotrx.14): our own reader for Cheat Engine .CT tables (no CE code). Launcher Options
  "📜 استيراد جدول CT" copies the table to filesDir/ct/active.ct; RottrActivity sets ROTRX_CT_PATH;
  `rotrx_hooks_setup` calls `rotrx_ct_load` (android/native/rotrx_ct.c) which parses each
  AssemblerScript [ENABLE] block: aobscanmodule/aobscan (?? wildcards), alloc entry label, "name+N:"
  injection offset, data cells (dq/dd/dw/db) as shared symbols. The injection pc joins the AOT hook set;
  at runtime the entry block is interpreted on a COPY of the guest registers (x86 subset: mov/movzx/movsx/
  lea/add/sub/and/or/xor/inc/dec/neg/not/cmp/test/jcc/jmp/push/pop/ret/nop + movd/movq/movss/cvtdq2ps/
  cvtsi2ss/cvt(t)ss2si/addss/subss/mulss/divss/xorps), stopping at originalcode/exit/returnhere/ret, max
  4096 steps; only memory writes reach the game. Scripts with anything else are listed "unsupported" and
  never run. The owner's table (6 scripts) passed locally against fake objects (not committed: it is
  mul0's work); CI uses our own fixture tests/fixtures/rotrx_selftest.ct + tests/test_rotrx_ct.c.
  A new table changes the hook set = one AOT recompile on the next launch.
- `Updater.java` (`updater-v1`): quiet check on launcher start, manual check from the updates row.
  Reads `version.json` from our release, downloads `RoTr.x.apk`, checks SHA-256, installs in place
  with PackageInstaller (`REQUEST_INSTALL_PACKAGES`). Upstream updates are never checked.

## Status
- 0.2.0-rotrx.1: upstream imported, package renamed, CI adapted (own GHCR image, committed key,
  release publishing). No feature work yet.
- 0.2.0-rotrx.2: Arabic gothic launcher, animated logo, owner's background, own updater, licences row.
- 0.2.0-rotrx.19: owner's CT-only report (rotrx.17): table Godmode 6161 hits / 12298 writes = it heals every
  flagged actor (enemies + bear immortal); Lara still died (big hit / scripted kill before the next check).
  * ct-lock-v1: per script, object register = base of its first [reg+..] operand (rcx for Godmode).
    "🎯 للارا بس" learns for 120 hits; exactly one object -> locked, the script then runs only for it;
    several objects -> state 3 ("move away from enemies and retry").
  * ct-dmg-v1: with a lock, every OTHER object at that site gets the ROTTR health layout damage x5
    (H=[obj+2A8], hp H+28 int, H+2C float), per-H last-hp table. Buttons on godmode-like CT cards.
- 0.2.0-rotrx.18: owner: turbo LOWERED FPS (Win-FG x2 needs GPU time and the GPU was already at 100 %);
  Lara still died, CT scripts listed but "not active" (no report yet). turbo-v2 = ADPF only; enabling it
  turns Win-FG off and the cap to 60; a one-time reset (rotrx_turbo_v2_reset) does the same for owners who
  pressed turbo-v1.
- 0.2.0-rotrx.17: owner (morning, rotrx.16): CT toggles work; with godmode on some enemies and the bear
  never die and one died but stayed standing -> the [[H+8]+0x20] flag is not player-only in this build (CT
  godmode and our god both heal any flagged actor). Owner chose "CT table only". Changes:
  * ct-only-v1 (default ON, launcher Options toggle): ROTRX_CT_ONLY=1 -> rotrx_hooks_setup registers no
    built-in hooks, no learned sites, no discovery; panel shows only the table scripts + speed cards.
  * ct-v2: panel rebuilds the CT section when the script count changes (table loads during boot) and
    re-enables the scripts left on last time (prefs set rotrx_ct_enabled_v1, by script name).
  * turbo-v1: android/native/rotrx_turbo.c, ADPF APerformanceHint via dlsym; after 300 frames the 6
    busiest threads join a session, target = 1e9/FPS cap, each Present (gfx/hp_d3d11.cpp, weak call)
    reports the frame interval. ROTRX_TURBO (default on) / ROTRX_FPS_CAP. Launcher Graphics "🚀 تيربو"
    = turbo + Win-FG x2 + FPS cap 120 in one tap. appCategory="game" was already in the manifest.
- 0.2.0-rotrx.16: owner's rotrx.15 run: god healed 4906 times yet Lara died to the bear (one big hit
  reaches 0 before the god site runs again); damage writes 0 at the god site (it only sees Lara); speed did
  nothing. Fixes:
  * speed-v2: the scale moved into `w64_qpc` itself (all its callers are guest-facing: QPC import, core.c
    HF_QPC fast path, msvcp _Query_perf_counter). v1 scaled only the import, the game uses the fast path.
  * discover-v1: launcher toggle "🔬 وضع الاكتشاف" -> ROTRX_DISCOVER=1 -> `w64_jit_set_discover` (lib.rs,
    part of the cache key "d1") -> lower.rs `discover_tag` hooks every `mov [base+28h], r32` and
    `movd [base+28h], xmm` with tag 1<<63|xmm<<62|base<<56|src<<52|pc. `rotrx_hooks.c watch()`: the god site
    records Lara's component (g_lara_h); a store that LOWERS it is the damage store -> saved to
    filesDir/rotrx_sites.txt (ROTRX_SITES_PATH) and applied from then on: before the store, the source
    register (or xmm low dword) in SeCpu is changed: Lara keeps her old value (god, blocks the hit), other
    health-shaped components (valid [H+8]) lose the difference x multiplier. Learned sites load at boot as
    plain hooks, so discovery is needed once; the report shows "discover-v1 ... site 0x..." lines.
- 0.2.0-rotrx.15: owner's first hooks report on device (rotrx.14): found=0x3f, god hits 30986 writes 1,
  ammo hits 21678 writes 1, items writes 13, skill hits 0 (skill screen not opened), reload hits 3272
  (not enabled), damage on but writes 0 (unclear: no fight yet, or the god site only sees Lara), ct not
  imported. Fix: idle hook cards re-read "found" when the panel opens (built before the exe scan).
- 0.2.0-rotrx.14: ct-v1 table import + per-script toggles.
- 0.2.0-rotrx.13: hooks-v1 + speed-v1, panel of toggles.
- 0.2.0-rotrx.12: trainer-v5 after the owner's rotrx.11 report (aob=match, offsets 2A8/28/2C4 confirmed, but
  all 45 "actors" were static tables inside the exe image, max 122, hp garbage; safety refused god, nothing
  crashed). Now: P inside the exe image is skipped; the float at H+0x2C only has to be sane (0..max+1),
  not equal; god watches up to 64 player candidates and heals only one that takes a real hit
  (`confirmed`, kept across rescans with `banned`). Report header "RoTr.x trainer report (v5)", actors
  marked LARA / player? / enemy.
- 0.2.0-rotrx.11: trainer-v4 after the owner's first run (god counter kept rising without damage, then the
  game exited when he touched the ammo card): hp must be > 0 (0 == 0.0f matched zeroed memory), god only
  with 1-2 player matches, damage only with <= 200 enemies, actors whose value no longer mirrors or that
  need > 15 (god) / > 30 (damage) writes in 3 s are banned. Report lists up to 16 actors.
- 0.2.0-rotrx.10: trainer-v3 (auto god, damage x5, word scans, item list).
- 0.2.0-rotrx.9: owner confirmed rotrx.8 runs like upstream (54-60 FPS). trainer-v2: exe range read at every
  JNI call (v1 report said exe 0x0-0x0 because init runs before the exe is mapped); report marks unscanned
  cheats. First owner report had no scans at all (results=0 everywhere).
- 0.2.0-rotrx.8: rebased on tag v0.2.0; autotune upscale OFF (upstream default), marker rotrx_autotuned_v3.
  No hide-camera-stick / swipe-look (they came with modern-dxvk). Patch scripts were re-applied.
- 0.2.0-rotrx.7: perf-v1 preset and one-time retune.
- 0.2.0-rotrx.6: looping launcher background effect.
- 0.2.0-rotrx.5: trainer-v1 (guided scans + freeze + engine report).
- 0.2.0-rotrx.4: start-up video, gyroscope camera/aim.
- 0.2.0-rotrx.3: rebased on upstream `modern-dxvk` (v0.2.0 features), new icon, autotune, short About.

## rotrx.20 — ct-auto-v1
- Device report rotrx.19: Godmode writes 35266, bear did not die: manual "Lara only" lock never took (state not 2).
- ct-auto-v1: for scripts named god/health with an object register, no button needed.
  Tracks objects at the site (64 slots, spinlock); Lara = earliest-seen object still active
  (seen within the last 2000 site hits). Others: script skipped, x5 damage applied if on.
  Manual lock (state 2) still overrides. Report line adds lock/learn/auto/seen/dmg/dmghits.
- Host test: Lara + bear interleaved → auto=1, bear 200→190 became 150, Lara healed.

## rotrx.21 — fsr-adreno-v2, fsr-guard-v1, auto-res-v1
- Device log 2026-12-19: FSR1 crashes inside vulkan.adreno.so (SIGSEGV addr 0xf0) before the first
  frame, every time; SGSR1 runs at 1.3–1.6 ms. Our FSR1 shaders were already FP32 (no half types).
- fsr-adreno-v2: EASU no longer uses textureGather (the one feature EASU uses that SGSR1/RCAS do not);
  2x2 footprint emulated with texelFetch, size from con1. Python check: 0 mismatches vs Vulkan gather
  rules on 20000 corner samples. CI now regenerates SPIR-V with glslang + spirv-val inside the builder
  image (no local glslang) and asserts no OpImageGather (check_upscale_spirv.py --after-regen).
- fsr-guard-v1: game writes files/fsr_pending; native writes fsr_ok on the first upscaled frame;
  launcher onResume: pending + no ok + :game not running → upscale = sgsr1 + toast.
- auto-res-v1: HudView saves files/perf_last (after 30 s, every 15 s): n, avg fps, avg gpu, gpu-bound polls.
  Launcher (upscaler on, res unchanged since launch): ≥50% GPU-bound & fps<52 & gpu≥88 → one mode down;
  fps≥58 & gpu<70 → one mode up, cap h720. Between sessions, not live (the game's render size is fixed at start).

## rotrx.22 — fsr-compute-v1, pace-v2
- Owner device: FSR1 (fragment, 2 render passes) works on imported Turnip A8xx, crashes in vulkan.adreno.so.
  GoW3 Android port (zFitness/gow3_android, shadPS4 core) runs FSR1 as compute shaders (FP16, gather) on Turnip.
- fsr-compute-v1: new mode "fsr1c". gfx/upscale/shaders/fsr1_{easu,rcas}.comp = compute twins of our FP32
  fragment shaders (gather-free EASU), 8x8 groups, RGBA8 storage images padded to multiples of 8 (no OOB
  store, no imageSize). EASU -> storage -> RCAS -> storage -> 1:1 NEAREST blit onto the swapchain image.
  Separate compute dsl/pool/layout; breadcrumb WLOGs around vkCreateComputePipelines. fsr-guard-v1 covers fsr1c.
  Host: presenter syntax-checked with Khronos Vulkan-Headers; SPIR-V built + spirv-val'd in CI only.
- pace-v2: FPS caps 40 (panel 120 Hz, every 3rd vsync) and 45 (panel 90 Hz, every 2nd vsync).
  Pacer in hp_d3d11.cpp already takes any value; android_main accepts 40/45.

## rotrx.23 — fsr-mobile-v1, log-fix-v1
- Device log rotrx.22: fsr1c crashed at the SAME vulkan.adreno.so offset as fsr1 (~3 s after start).
  Common factor = ffx FSR shader code → the vendor shader compiler. Breadcrumbs were missing because
  release builds gate every logger on W64_LOG (WLOG printed nothing).
- log-fix-v1: WLOGK = ungated once-per-launch lines (upscale mode/ready/GATE FAILED/ACTIVE and the
  fsr-compute/fsr-mobile pipeline breadcrumbs) to stderr.log, which the copy/export log already tails.
- fsr-mobile-v1 ("fsr1m"): gfx/upscale/shaders/fsr1_mobile.frag, our own plain-GLSL rewrite of the EASU
  algorithm (no ffx headers, no bit-cast approximations, texelFetch only) + a one-pass clamped sharpen;
  SGSR1's slot/layout/push constants (sharpen 0.1/0.3/0.5). CPU mirror test: flat image exact,
  ramp max err 0.0014, hard edge no overshoot and centred. Guarded by fsr-guard-v1.

## rotrx.24 — fsr-guard-v2, ct-ingame-v1, ctv-v1
- Owner: rotrx.23's FSR reached up to 120 FPS for him; asked that the chosen FSR never auto-switch.
  fsr-guard-v2: launcher only shows a toast after an FSR crash, the pref is kept.
- ct-ingame-v1: «📂 استدعاء CT من هنا» in the ⚡ panel (ACTION_OPEN_DOCUMENT in RottrActivity, copied to
  files/ct/active.ct). Value entries load at once; AA scripts need the next launch (hooks are AOT-compiled).
- ctv-v1 (setting «الترينر الجديد (CT.ENGINE)», default off; the old trainer is untouched):
  android/native/rotrx_ctv.c ports the owner's CT.ENGINE cttable.cpp to C: nested CheatEntries/groups,
  static / ROTTR.exe+off / "ROTTR.exe"+off / [ptr] expressions, CE pointer chains (last <Offset> first),
  Byte/2/4/8/Float/Double, write, freeze (100 ms thread, re-resolves the chain), restore-all, scanner add,
  export (CE XML, scripts re-emitted raw) to Downloads via MediaStore. Memory only via process_vm_readv/
  writev on self (bad pointers fail, no crash). Panel: value cards (✏ write / 📌 freeze / ⏹), memory scan
  (4/2 bytes, float; new, =, increased, decreased, changed, same; + adds a result) on trainer slot 7.
  tests/test_rotrx_ctv.c: chains, moved pointer, broken pointer, dll, freeze thread, restore, export/re-import.

## rotrx.25 — ctv-v2
- Owner: with the new trainer on, show only the imported CT's list. TrainerPanel: new mode hides the
  fixed cards (built-in hooks, speed, coins) and the old Lara-only/x5 row on CT script cards; CT scripts
  (plain on/off) + CT values + scanner remain. Auto Lara in native godmode is unchanged.

## rotrx.26 — backup-v1, update-v1
- Correction: saves live in app-private internal storage (Launcher.saveDir = filesDir/saves), not
  userDir/steam_saves; a PC cannot reach them. Clearing app storage deletes them.
- Owner tip (2026-12-22): a dub installed into the source folder after import does not reach the game
  (the app plays from its own copy); clear storage + re-import + language French made the Arabic dub work.
- backup-v1: SaveBackup.java (plain java.util.zip) zips saves/, ct/active.ct, prefs.json (+ marker).
  Restore unpacks to filesDir/restore_tmp first, rejects foreign zips and ../ entries, replaces saves only
  on a complete backup, writes a safety copy of the current state to Downloads first; driver prefs are
  not restored. Launcher rows «💾 نسخ احتياطي» (CREATE_DOCUMENT) / «♻️ استرجاع» (blocked while :game runs).
  tests/TestSaveBackup.java in CI.
- update-v1: «🔄 تحديث ملفات اللعبة» = folder import with GameImporter.verifySame: same-size files are
  compared at 3 x 64 KiB samples (start/middle/end), so size-preserving mods are copied too; saves untouched.
- README: «مشاكل وحلول» section (dub tip, save location/backup, FSR on Qualcomm).
