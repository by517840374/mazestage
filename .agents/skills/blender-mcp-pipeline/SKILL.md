---
name: blender-mcp-pipeline
description: "Drive Blender through the mcp-for-blender addon and Codex MCP to model scenes, light them, animate camera moves, render stills or frame sequences, and encode mono/SBS/VR180 video with ffmpeg. Covers socket-bridge debugging, Blender 5.x API gotchas, EEVEE volumetric fog and lighting, Canon RF 5.2mm F2.8L Dual Fisheye reference geometry, configurable stereo baselines, VR180 half-equirectangular and equidistant projections, headless background rendering, VAM-style character animation, lip-sync from audio, Rigify + BVH mocap retargeting, and equirectangular/cubemap lens expansion. A Three.js/WebGL path (headless Chrome CDP) is included for fast stereo previews and lens-mode prototyping. Triggers: blender modeling, blender mcp, render animation, vr180, side by side sbs, stereo camera, fisheye render, volume fog, orbit camera, vam animation, lip sync, equirectangular, rigify, bvh mocap, three.js stereo, webgl vr180."
---

# Blender MCP Pipeline

Model, light, animate, render, and encode video in Blender, driven from Codex through the `mcp-for-blender` addon. Use this skill whenever the job involves Blender scene work that should end in an image, frame sequence, or video file.

**Core invariants (never break these):**
1. **Stereo parity** — both eyes render from the same saved scene, same frame, same settings, one process, one `frame_set` per pair (§Stereo/VR180 rig, §STEREO PARITY RULES).
2. **Aspect rules** — full VR180 frame is **2:1** (two square eyes side-by-side); each eye is **1:1**; a raw dual-fisheye circle frame is two circles on black. Never let an eye become non-square or the pair non-2:1.
3. **Lens** — Canon RF **5.2mm** F2.8L Dual Fisheye, **190°** H/Fov, **60mm** capture baseline (viewer IPD 65mm is separate). Equidistant `r = f·θ`.
4. **Headless for long renders** — `blender -b scene.blend -P render.py`; the MCP/GUI daemon-thread path dies between eyes on multi-frame runs.

## When to use which path

- **Interactive (MCP tool `execute_blender_code`)** — best when Codex has the MCP server loaded and you want live iteration: build, tweak, re-render single frames, inspect with `look`. This is the default.
- **Raw socket bridge (port 9876)** — use when the MCP tool is not loaded yet (mid-session config change) or you need scripted multi-step control. Same protocol the addon speaks.
- **Headless background (`blender -b file.blend -P script.py`)** — use for long animation renders (100+ frames). The MCP tool blocks Blender's main thread and a render that runs on a spawned thread can kill the process; headless runs the render on the main thread and is reliable.
- **Three.js / headless Chrome (CDP)** — use for fast stereo previews, lens-mode prototyping (stereo / rect / fisheye-circle / equirect), and GPU-particle-heavy scenes without a Blender render. See §Three.js VR180 path.

## Environment (this machine)

- Blender 5.3.1 at `C:\Program Files\Blender Foundation\Blender 5.3\blender.exe`
- Addon: `%APPDATA%\Blender Foundation\Blender\5.3\scripts\addons\blender_mcp.py` (enabled in userpref)
- MCP server: `uvx mcp-for-blender` (uv/uvx at `C:\Users\baita\AppData\Local\hermes\bin\`)
- Codex config: `[mcp_servers.blender]` in `~\.codex\config.toml`
- Addon starts a socket server on `127.0.0.1:9876` automatically when the Blender **GUI** launches (background mode skips it).
- ffmpeg + libx264 available. Workspace outputs go in `outputs\`, scratch in `work\`.

## Setup / reconnect checklist

1. Blender GUI running? Check `Get-NetTCPConnection -LocalPort 9876 -State Listen`. If nothing listens, launch `blender.exe` (GUI, not `-b`) and wait ~12s.
2. MCP tool loaded? Call `mcp__blender__get_addon_status`. If the tool is missing, the `[mcp_servers.blender]` config needs a Codex restart.
3. Fallback socket probe: send `{"type":"ping"}` over 9876 and read one JSON response.

## Socket bridge protocol (raw fallback)

- Connect TCP to `127.0.0.1:9876`. Send one JSON object per line: `{"type":"<command>","params":{...}}`.
- Server replies with one JSON object per command (no newline framing — parse by brace depth).
- Commands: `ping`, `get_scene_info`, `get_addon_info`, `get_object_info`, `list_scene_items`, `execute_code` (params: `{"code": "..."}`), `get_viewport_screenshot`, `pick_viewport_object`, `describe_node_type`, `bpy_api_lookup`, plus asset/generator tools.
- Note: the MCP tool is named `execute_blender_code` but the socket command is `execute_code`.
- `execute_code` returns `{"status":"success","result":{"executed":true,"result":"<stdout>"}}`; errors come back as `{"status":"error","message":"<traceback json>"}` — read the traceback, fix, resend. This error round-trip is the self-correction loop.

## Blender 5.x API gotchas (learned the hard way)

- `Action.fcurves` is gone (slotted actions). Use:
  ```python
  def fcurves_of(action):
      try:
          return action.fcurves
      except Exception:
          out = []
          for layer in action.layers:
              for strip in layer.strips:
                  for cb in strip.channelbags:
                      out.extend(cb.fcurves)
          return out
  ```
- `bpy.ops.mesh.primitive_torus_knot_add` needs the `add_mesh_extra_objects` extension registered; `hasattr` can be True before the op actually resolves. Safest: build a torus knot with `bmesh` directly (parametric curve + tube rings), no addon needed.
- EEVEE engine id is `BLENDER_EEVEE` (not `BLENDER_EEVEE_NEXT`).
- Pano camera: `cd.type='PANO'`, `cd.panorama_type='FISHEYE_EQUIDISTANT'` (enum is `FISHEYE_EQUIDISTANT`, not `EQUIDISTANT`). `fit_width`/`fit_height` may not exist on camera data in 5.3 — wrap in try/except.
- `eevee.shadow_ray_count` is a string enum, not int.
- Principled BSDF input is `Transmission Weight` (4.x+), `Emission Color` + `Emission Strength`.

## Scene build recipe (verified)

- Hero: bmesh torus knot (p=2, q=3), gold Principled (Metallic 1.0, Roughness ~0.18), `shade_smooth` via `polygon.use_smooth`.
- Floor: plane scaled to 3600m (huge, so the edge never enters frame), dark, Roughness ~0.3, Metallic ~0.4.
- Accents: glass icosphere (Transmission 1.0, IOR 1.45), small emissive orb (Emission Strength ~5, not 14 — 14 blows out to a white disc).
- Lights: AREA key (warm, ~2600W, size 4), SPOT rim (cool blue, ~3200W), POINT fill (~2200W, soft size 2). **Use a POINT fill, not a large AREA fill** — a big area light at distance creates a hard rectangular illumination boundary on the floor that reads as a "corner" artifact. Track-to constraint each light at the hero.
- World fog: `ShaderNodeVolumeScatter`, Color (0.6,0.75,1.0), Density ~0.035, Anisotropy ~0.45, linked to Volume input. Background dark blue, Strength 1.
- Color management: `view_transform='AgX'`, `look='AgX - Punchy'`.
- EEVEE: `taa_render_samples=48`, `use_raytracing=True` (screen-space; fine for this scene).

## Camera & animation

- Orbit rig: empty `CamRig` at hero center, camera parented with local offset `(0,-R,0)`, rotation `(90°,0,0)`, Track-to the hero. Keyframe `rig.rotation_euler.z` 0→360° and `rig.location.z` for a slight dolly. Linear interpolation on all keyframes.
- 24 fps, 180 frames = 7.5s loop.
- `sc.frame_set(n)` then `bpy.ops.render.render(write_still=True)` for single-frame tests.
- `bpy.ops.render.render(animation=True)` for the full sequence; `sc.render.filepath` sets the frame prefix.

## Stereo / VR180 rig — Canon RF 5.2mm F2.8 L Dual Fisheye

For 佳能双鱼眼, R5 C, VR180 or comparable dual cameras, start with [rf52_rig.py](rf52_rig.py). Use the measured baseline and calibration when a specific rig or converted reference is supplied. Preserve explicit custom settings. Apply this preset to a working scene or copy, as it selects a camera, switches to square per-eye output and disables border and native multiview. Choose Cycles for a projection reference. A regular perspective camera at 5.2 mm produces a different mapping.

```python
import bpy, runpy
from pathlib import Path
api = runpy.run_path(str(Path.home() / '.codex/skills/blender-mcp-pipeline/rf52_rig.py'))
scene = bpy.context.scene
scene.render.engine = 'CYCLES'
rig, left, right = api['create_rig'](mode='vr180', eye_size=1920, height_m=1.5)
# Keep the returned objects. Blender can auto-suffix names in populated scenes.
scene.frame_set(scene.frame_current)
api['validate_pair'](left, right, mode='vr180')
```

- **Physical reference.** [Canon Canada](https://www.canon.ca/en/product?name=RF5.2mm_F2.8_L_Dual_Fisheye&category=/en/products/Lenses/RF-Lenses) specifies 60 mm between optical systems. [Canon Asia](https://asia.canon/en/consumer/rf5-2mm-f-2-8l-dual-fisheye/main/product) lists 190° horizontal, vertical and diagonal, 0.20 m closest focus and f/2.8 maximum aperture. The 60 mm capture baseline is independent of viewer IPD. The minimum focus distance describes optics, not stereo comfort. Leave DOF off for geometric checks.
- **Fixed pair.** CamRig axes +X right, +Y forward, +Z up. Child positions ±30 mm on X, equal Y/Z, rotations `(90°,0,0)`, parallel optical axes. Move the parent for staging. Keep unit scale on the rig and avoid per-eye tracking. Start with a level, static camera at the intended viewer height. The example 1.5 m is adjustable. Use `baseline_mm=` on creation and validation for other rigs. Script uses `scene.unit_settings.scale_length` in metres per Blender unit.
- **Delivery** `mode='vr180'` → `PANO/EQUIRECTANGULAR`, longitude and latitude each from −π/2 to +π/2. Render square pixels at W×W per eye. Keep bounds constant. Left then right gives 2W×W full-width SBS, e.g. 3840×1920 or 8192×4096. Use the front 180° in both axes. Changing only the upper bounds can shift the center. Preserve the specified frame rate and eye order.
- **Circular intermediate** `mode='fisheye'` → `PANO/FISHEYE_EQUIDISTANT`, `fisheye_fov=radians(190)` (95° radius). Longitude and latitude settings apply to the equirectangular mode. The equidistant formula is an idealized comparison model. A sensor-accurate Canon simulation requires lens-specific per-eye calibration, crop and conversion settings. Neither `lens=5.2` nor `fisheye_lens=5.2` defines the equidistant projection. Distinguish raw circle layout from corrected LR output.
- **Existing scenes.** Reuse the intended rig position, orientation and animation when replacing a camera pair. Check old lens drivers, constraints, scale, camera markers and compositor overrides. Keep the same instant, scene state and random seeds across eyes. Use the direct VR180 path for CG unless a circular intermediate is requested.

## Headless render (reliable for long sequences)

1. Save the scene: `bpy.ops.wm.save_as_mainfile(filepath=...)` via MCP.
2. Write a standalone `render.py` that sets engine/resolution/frames, loops eyes, sets `sc.render.filepath`, calls `bpy.ops.render.render(animation=True)`, ends with `sys.stdout.flush(); os._exit(0)`.
3. Launch: `Start-Process blender.exe -ArgumentList "-b","scene.blend","-P","render.py" -WindowStyle Hidden -RedirectStandardOutput out.log -RedirectStandardError err.log`.
4. Poll frame counts on disk; check the log tail for `Saved:` lines and `err.log` for tracebacks.
5. Clear old frames at the top of the script, or stale frames from a previous run masquerade as progress.

### STEREO PARITY RULES

1. **Same scene, same run.** Render both eyes from the same saved scene in one headless run. One frame evaluation per pair. For stateful simulations, bake or cache before rendering. Explicitly assign `scene.camera` before rendering each eye to `eyeL/` and `eyeR/`. Keep sample count, exposure, color management, resolution, clipping, animation time and output format consistent. Animated characters are parented/keyframed ONCE and rendered in the same process for both eyes.
2. **Validate the pair.** After `frame_set`, run `api['validate_pair'](left, right, mode='vr180', baseline_mm=60)` with the actual mode and baseline. It checks evaluated transforms, signed distance along camera-right, rotation, coverage and render settings. Recheck at animated frames. Use separate single-view outputs for these cameras to prevent a second stereo shift.
3. **Inspect pairs.** Check frame counts, matching frame IDs and presentation times. Inspect representative pairs from start, middle, end and fastest motion. Compare the center, ±45° and edges using matched perspective viewports. Check clipping, polarity, vertical residuals after local rectification, lighting and synchronization. A constant horizontal shift across the entire spherical image is geometrically incorrect.
4. **Parallax sanity.** Centered test marker at distance D on the forward axis, parallel cameras and zero post offset: `xL − xR = W * 2 * atan(B / (2*D)) / pi` pixels for half-equirectangular. B and D use the same units. At B=60 mm and W=4096, expect 78.20, 39.11, 15.65 px at 1, 2, 5 m. Positive sign for a front marker in LR. Test off-axis points with separate rays per eye. Check a real headset for comfort and player recognition before reporting those results.
5. **Aspect-ratio enforcement (the "左右眼不一致" bug class).** The delivered frame must be exactly 2:1 with two identical-square eyes. If L and R look like different scenes, the cause is almost always: (a) the two eyes were rendered from different scene states/frames, (b) one eye's camera got a tracking constraint or parent offset the other lacks, or (c) the hstack/concat used mismatched resolutions. Guard: assert `resolution_x == resolution_y` per eye, assert both eyes share the same `scene.camera` rotation except the ±B/2 X offset, and ffprobe the final file to confirm `2W×W`. Re-render the offending eye from the same blend rather than re-framing.

### Note: panoramic camera + raytracing

EEVEE logs "Raytracing is not supported with panoramic camera yet" when `use_raytracing=True` with a PANO camera. Harmless (it just disables screen-space RT for pano), but don't be surprised by the warning in the render log.

## Debugging render artifacts

- Isolate by toggling: hide the floor (`hide_render=True`) to confirm which object owns an artifact.
- Isolate lights by hiding them one at a time and re-rendering the same frame.
- A hard rectangular "corner" on a floor that does not move when you rescale the floor is a **light illumination boundary**, not geometry. Fix: swap the offending large AREA light for a POINT light.
- Screen-space ray tracing can show a false "sky" reflection on glossy floors beyond its reach; disable `use_raytracing` or raise roughness to test.

## VAM-style character animation (planned pipeline)

VAM (Virt-A-Mate) characters are Unity/PhysX atoms with morphs, timeline animation, node materials. To bring one into Blender and animate it:

- **Import**: use `vam_import.py <model_path>` — supports .obj/.fbx/.glb directly, and .vascene (parses JSON, searches VAM dirs for referenced .prefab/.atom meshes). Auto-scales to 1.7m, places on floor, centers on origin. For rigged characters, export from VAM as FBX with armature, or use a VAM↔Blender bridge addon.
- **Morphs → shape keys**: VAM morphs map to Blender shape keys. A bridge script can bulk-transfer named morphs.
- **Motion**: retarget VAM timeline clips, or drive with Blender NLA/action clips, or import a moclo FBX. Keyframe bones + shape keys together.
- **Lip sync from audio**: no built-in MCP audio tool. Options: (a) compute per-frame mouth openness from an audio WAV (RMS envelope → shape key weight curve via fcurves), (b) use a viseme plugin (e.g. SoundTrack/Tab-Tools style auto-lipsync), (c) rhubarb/Rhubarb Lip Sync for phoneme-accurate visemes. Write the envelope into the jaw/mouth shape key fcurve.
- **Lighting**: same 3-light + fog recipe; add a rim/kick for the character and keep the floor reflective.
- **Render**: stereo rig as above; character in frame, fixed VR180 camera by default. Use orbit or dolly when directed.

## Projection and matching other dual-camera renderers

- For Three.js / OpenGL use two fixed origins `±B/2` along local X, +Y up and −Z forward, same scene time and orientation. Render per-eye cubemaps or trace rays directly. For top-left pixel centers `u=(x+0.5)/W`, `v=(y+0.5)/W`, set `a=π(u−0.5)`, `b=π(0.5−v)` and sample direction `(sin(a)cos(b), sin(b), −cos(a)cos(b))`. Blender's default rig above uses `(sin(a)cos(b), cos(a)cos(b), sin(b))`. Verify top/bottom texture orientation. Preserve fixed origins across all cubemap faces. Do not add headset eye separation to baked stereo.
- For centered square **ideal equidistant** renders only, [fisheye_to_equirect.py](fisheye_to_equirect.py) uses `r = circle_diameter * theta / radians(fov)` and normalizes the transverse direction. Run `python fisheye_to_equirect.py single eyeL eyeR expanded --projection vr180 --width 4096 --fov 190` with NumPy and Pillow. Single image: `python fisheye_to_equirect.py frame input.png output.png --projection vr180`. The legacy default `full` has a 360×180 canvas with unknown directions black. Use direct renders for high bit depth. One front circle cannot supply the rear hemisphere.
- For physical camera matching, establish camera model, crop, resolution, eye order and EOS VR Utility settings. Use calibrated manufacturer conversion for real RAW. Already converted LR needs no fisheye unwrap. To refine, compare surveyed markers across known depths and angles, measure per-eye circle centers, radii, distortion and relative rotation from raw data, then validate on held-out views. With converted media fit effective projection and offsets only. Record applied horizontal alignment, stabilization and zero-parallax adjustments. Preserve physical separation when correcting residual offsets. For an unfamiliar lens replace its geometry parameters with its calibration.
- [Ely-Harper et al. 2026, Table 3 and Figs. 3–6](https://doi.org/10.1080/25741136.2026.2648389) describe conversion, rectification, editing and headset QC. Their subject-specific zero-parallax adjustment is a post-production choice. Use linear longitude and latitude for equirectangular output.
- Join matching square image sequences after verification, e.g. `ffmpeg -framerate 24 -i eyeL/f_%04d.png -framerate 24 -i eyeR/f_%04d.png -filter_complex "[0:v][1:v]hstack" -c:v libx264 -crf 18 -pix_fmt yuv420p out.mp4` for a 24 fps preview. Use project fps and codec for delivery. Verify player-specific spatial metadata or select VR180 / LR manually. Generic MP4 text tags alone cannot guarantee recognition.

## Three.js VR180 path (fast stereo preview + lens prototyping)

Working scaffold: `work\threejs_vr180\` (`index.html`, `main.js`, `screenshot.mjs`, `package.json`; `three` + `ws` in `node_modules`). Mirrors the Blender rig in WebGL and captures headless screenshots via Chrome DevTools Protocol. Use it to iterate on stereo geometry, lens projection and lighting in seconds instead of minutes, then port the verified setup to Blender for the final render.

- **Rig**: two `PerspectiveCamera`s at `±IPD/2` on local X (IPD 0.065 m), same Y/Z/rotation, parallel optical axes — identical construction to `rf52_rig.py`. Render each to its own `WebGLRenderTarget`, composite to a 2:1 SBS frame with a fullscreen-quad shader.
- **Lens modes** (one composite shader, `uMode`): `0` stereo SBS (L|R halves), `1` single-eye rectilinear, `2` fisheye circle (equidistant `r = f·θ`, `f` scaled so `r=1 → θ=FOV_MAX=95°`), `3` equirectangular (lon/lat → direction → sample eye). This is the same four outputs Blender produces via PANO cameras + `fisheye_to_equirect.py`.
- **Headless capture**: `screenshot.mjs` serves the folder on `:8123`, launches Chrome `--headless=new --use-gl=angle --use-angle=swiftshader --enable-unsafe-swiftshader --remote-debugging-port=9333`, waits for `window.__ready`, then drives `window.__setMode(mode, eye)` + `window.__shot(t)` and `Page.captureScreenshot`. Run: `node screenshot.mjs shots`.
- **Headless Chrome gotchas (all hit 2026-12-16):**
  - `--disable-gpu --use-gl=swiftshader` alone can leave the canvas black; use `--use-gl=angle --use-angle=swiftshader --enable-unsafe-swiftshader`.
  - **GLSL ES 1.0 forbids ternary on samplers** (`texture2D(cond ? tR : tL, uv)` → "ternary operator is not allowed for opaque types"). Branch outside the sample: `cond ? texture2D(tR, uv) : texture2D(tL, uv)`. This silently kills the whole composite shader (black frame) — set `renderer.debug.onShaderError` to surface it.
  - A `const URL = ...` page-URL constant shadows the global `URL` class and breaks `new URL('.', import.meta.url)` — name it `PAGE_URL`.
  - `preserveDrawingBuffer: true` on the renderer is required for `Page.captureScreenshot` / `readPixels` to see the frame.
- **Verify**: `node --check screenshot.mjs`, then ffprobe/inspect the PNGs. Stereo shot must show two eyes of the same scene; fisheye shot a centered circle; equirect a 2:1 rect.

### VAM asset discovery

VAM assets live in `VaM/Assets/` (presets, appearances, animations) and often in custom `CONTENTS/`, `XFVC/` directories. The importer searches:
- `C:\VaM`, `D:\VaM`, `Program Files\VaM`, etc.
- `%APPDATA%\VaM`, `%USERPROFILE%\Documents\VaM`
- Any `*.prefab`, `*.atom`, `*.obj`, `*.fbx`, `*.glb` under those roots

For a `.vascene` file, it parses the JSON for atom references (Prefab/AssetPath/FileName keys) and locates matching mesh files. If no meshes are found, it lists available assets for manual selection.

### VAM `.var` asset pack — decoded format (verified 2026-12-16 on VAM-XJ.Megan.1.var)

A `.var` is a **zip** — rename to `.zip` and `Expand-Archive`, or use `zipfile`/`Expand-Archive` directly (verified both ways). Analyzer: `vam_var_import.py analyze <file.var> -o <outdir>` → writes `vam_analysis.json` (atoms, person, poses, morphs, textures, **lights**). Builder: `vam_blender_build.py --pose <Preset> --build` (drives the live Blender over the 9876 socket).

- **Scene JSON** (`Saves/scene/*.json` or `Custom/SubScene/**/*.json`): top keys `atoms[]`, each atom `{id, on, type, position, rotation, containerPosition, containerRotation, storables}`. **`storables` is a LIST of `{id:..., ...}` dicts, not a dict** — index by `s['id']`. A Person atom has ~154 storables.
- **Person storables**: `*Control` (40 physics controls: hipControl, chestControl, headControl, rHandControl… each with localPosition/localRotation in **degrees**), bone-level entries (102: hip, pelvis, abdomen, chest, neck, head, rShldr/rForeArm/rHand, rThigh/rShin/rFoot, fingers, tongue01-05, rEye/lEye, upperJaw/lowerJaw, …), plus `geometry`, `skin`, `textures`, `teeth`, `tongue`, `mouth`, `irises`, `sclera`, `AutoExpressions`, hair/eyelash/nail material refs.
- **`geometry` storable**: `{character: "Simone", clothing:[{id,internalId,enabled}], hair:[...], morphs:[{uid,name,value}]}`. **`character` names the BASE mesh** — the .var usually does NOT contain the body mesh; it lives in the VAM install (`Assets/Morphs/Base/Base/Simone/…` or similar). Morphs are `{uid: "SELF:/Custom/Atom/Person/Morphs/female/Megan - Body.vmi", name, value}`.
- **`textures` storable**: `SELF:/Custom/Atom/Person/Textures/...` refs (faceDiffuseUrl, torsoGlossUrl, limbsNormalUrl, …) resolving inside the extracted .var.
- **`.vmi`** (morph meta) is **JSON**: `{id, displayName, group, region, min, max, numDeltas, isPoseControl, formulas:[{targetType, target, multiplier}]}`. `targetType` ∈ BoneCenterX/Y/Z, OrientationX/Y/Z, RotationX/Y/Z, ScaleX/Y/Z, GeneralScale. `numDeltas` = vertex count the morph touches.
- **`.vmb`** (morph binary) = **uint32 count header + count × 16 bytes** (4 floats per vertex: delta x,y,z + a 4th float, likely weight/normal). Record count must equal `numDeltas` (verified: Body 21732, Head 8930, Genital 1452).
- **`.vap`** (pose preset) is **JSON**: `storables[]` with `*Control` physics params AND bone-level `{id, position:{x,y,z}, rotation:{x,y,z}}` — **rotation in degrees (0-360 wrap), position = local offset in metres** from the parent bone. ~29 bone entries per pose. This is directly retargetable: accumulate local positions down the parent chain for layout, map rotations to Blender euler.
- **SubScene JSON** (`Custom/SubScene/**/*.json`): atoms with a **`Light` storable** `{on, intensity, range, spotAngle, type: Spot|Point, shadowsOn, shadowStrength}` + `localPosition`. Megan's scene = 5 Spot (int 1-4, range 4.5-5, spotAngle 45-60) + 1 Point (int 1.3, range 3.6) all at y≈1.83. Map to Blender spot/point lights 1:1. The analyzer extracts these into `vam_analysis.json['lights']`.
- **VAM bone names → Blender**: 1:1 for the main chains (hip, pelvis, abdomen, chest, neck, head, rShldr→rForeArm→rHand, rThigh→rShin→rFoot, …). VAM is **Y-up**, Blender **Z-up** — swap y/z when placing bones. Build the armature from the `PARENTS` map in `vam_blender_build.py` (89-bone canonical skeleton).
- **Import routes for the mesh** (in order of fidelity): (1) find the **Simone base mesh** in a VAM install / asset pack, import, then apply `.vmb` deltas per-vertex (needs matching vertex count/order) → shape keys or direct edit; (2) export from VAM as **FBX/GLB with armature+baked morphs**; (3) community VAM↔Blender bridge addon. The .var alone gives bones + pose + morph deltas + textures but **not the base mesh**.
- **Where Simone lives**: `geometry.character` names VAM's **built-in default body** (ships with the app). In a VAM install: `VaM/Assets/Morphs/Base/Base/Simone/` (mesh `.prefab`/`.atom` + base `.vmi`). It is NOT inside the .var and NOT a normal download — you need a VAM install (or a community Blender export of the base body) to get it. Verified 2026-12-16: no VAM install on C:/D: of the dev machine.
- **Gotcha**: socket `execute_code` responses are large; parse by brace depth with a 60-90s timeout, not a fixed read. `bpy.ops.render.opengl(write_still=True)` needs `scene.render.filepath` set BEFORE the call.

## Output conventions

- Final deliverables → `outputs\`. Frame sequences, previews, diagnostics → `work\`.
- Name outputs by content: `blender_orbit_video.mp4` (mono), `blender_vr180_sbs.mp4` (stereo VR180).
- Always `ffprobe` the result to confirm duration/resolution/codec before declaring done.

## Quick reference

| Task | Command / tool |
|---|---|
| Live scene edit | MCP `execute_blender_code` |
| Socket probe | TCP 9876, `{"type":"ping"}` |
| Single frame test | `frame_set(n)` + `render(write_still=True)` |
| Long animation | `blender -b scene.blend -P render.py` |
| Stereo rig | `rf52_rig.py` `create_rig(mode='vr180')` + `validate_pair` |
| Lens reproject (Blender) | `fisheye_to_equirect.py single eyeL eyeR out --projection vr180` |
| Rigify build | `armature_human_metarig_add()` → `rigify_generate()` → DEF- rename |
| BVH mocap retarget | monkey-patch `import_bvh.read_bvh.__globals__["open"]` → bake FK |
| Three.js stereo preview | `node work\threejs_vr180\screenshot.mjs shots` |
| Stereo combine | ffmpeg `hstack` → 3840×1920 |
| VR180 playback | Verify player-specific metadata or select VR180 / LR |

## OpenVibeModel reference (saved 2026-12-16)

Repo: `https://github.com/Somiona/OpenVibeModel` (MIT) — AI-agent-native quad character modeling workflow for Blender. Cloned locally at `work\openvibe\`. Key facts for future face-sculpting / character work:

- **What it is**: agent builds editable quad-mesh characters from points/edges/faces via bpy/bmesh (NOT AI-generated mesh reconstruction). 7 skills: `ovm-native` (orchestrator), `ovm-head-face` (cranium/face-loops/ears-hair, face types: feline/anime/long-muzzle/chibi), `ovm-native-mesh` (`cage.py` explicit vertex-row meshing), `ovm-rig-deform` (joint topology, skinning weights, corrective shape keys, `pose_audit.py`), `ovm-review` (`check_mesh.py` QA: open edges, non-manifold, flipped faces), `ovm-body-wardrobe`, `ovm-teach`.
- **Dual MCP convention**: official Blender Lab `blender_mcp` on **9876** + community `ahujasid/mcp-for-blender` on **9877**. Our current setup has the community addon on 9876 — compatible, but OVM expects official on 9876. If adopting OVM fully: install official extension (Blender 5.1+, we have 5.3), move community to 9877, register both in config.toml.
- **Snow benchmark**: Astra 6.3 + multiple rounds of human feedback, multi-day project, full-body kemono character with ear seams, blink mid-frame checks, expression range. Method docs in `docs/lessons.md` (lock approved features, cross-sections before surfacing, clean-head passes with hair/glasses off, half-blink frames for eyelid checks).
- **Face sculpt time estimates** (from our measured iteration speed: 30-60s per render-inspect loop): clean head + eye/mouth loops ≈ **1.5-3 h on Qwen4**, ≈ 1-2 h on GPT-6.3-astra; with ears/hair/blink shape keys ≈ 4-6 h. Human-supervised (Snow mode) = days.
- **Install when needed**: `npx skills` or copy `work\openvibe\skills\*` into `~\.codex\skills\`. Scripts: `cage.py` (mesh building), `check_mesh.py` (headless QA: `blender -b --factory-startup --disable-autoexec model.blend --python check_mesh.py -- --out mesh.json`), `pose_audit.py` (pose/skinning audit), `rear_profile.py` (silhouette layer analysis).

## Rigging & animation (verified toolchain, 2026-12-16)

Blender 5.3 on this machine has the full rigging stack available (verified by probe):

| Capability | Status | Notes |
|---|---|---|
| **Rigify** | module present, enable with `addon_utils.enable("rigify")` | `bpy.ops.object.armature_human_metarig_add()` → 159-bone metarig; `bpy.ops.pose.rigify_generate()` builds the control rig. Also: basic/superhero metarigs, animal rigs via custom metarigs. |
| **BVH import** | `bpy.ops.import_anim.bvh` (io_anim_bvh) | Mocap / VAM timeline exports. Scale + offset often need fixing after import. |
| **FBX import/export** | `bpy.ops.import_scene.fbx` / `export_scene.fbx` | VAM→Blender character transfer, mocap FBX (Mixamo etc.), mesh+armature+animation in one file. |
| **glTF import/export** | `bpy.ops.import_scene.gltf` | Modern alternative; good for VAM bridge exports and web/AR. |
| **Pose Library** | enabled | Save/recall pose assets across sessions. |
| Shape keys | per-mesh | Lip sync / blink / expressions target shape keys, driven by fcurves. |

### Rigging paths (pick by source)

1. **Procedural rig (Rigify)** — best for our own models or humanoids. Add metarig → fit bones to mesh (or auto-fit) → generate → pose with controls. Fully scriptable via MCP: `armature_human_metarig_add()`, edit bone positions, `rigify_generate()`.
2. **BVH mocap** — import_anim.bvh → retarget to Rigify rig (or use the BVH armature directly). Fix scale (BVH often cm vs Blender m), re-map bone names if retargeting.
3. **VAM character** — three routes, in order of effort:
   - **FBX/GLB export from VAM** (bake atom+armature+clips) → import to Blender → Rigify or source armature + retarget.
   - **VAM↔Blender bridge addon** (community) — live scene/atom transfer if installed in VAM.
   - **Timeline clip CSV** — VAM timeline clips export as CSV keyframe data; parse and write to Blender fcurves/bones manually (most control, most work).
4. **Procedural animation (no rig)** — for objects/creatures: keyframe bones/shape keys directly, or use Blender's noise/fcurves modifiers for idle motion (breathing, sway). Works today with zero setup — we already did this for the orbit camera + hero rotation.

### Lip sync from audio (no MCP audio tool — build it)

Pipeline: WAV → per-frame mouth-openness curve → shape key fcurve.
```python
import bpy, wave, numpy as np
# 1. read WAV, compute RMS envelope at render fps
# 2. normalize 0..1, smooth
# 3. write into jaw/mouth shape key value fcurve:
sk = bpy.data.objects["Char"].data.shape_keys
fc = sk.key_blocks["mouthOpen"].keyframe_points  # or driver
# for each frame f: sk.key_blocks["mouthOpen"].value = envelope[f]
# (keyframe_insert on data_path='key_blocks["mouthOpen"].value')
```
Better: Rhubarb Lip Sync for phoneme visemes (AA/E/I/O/U), map each viseme to a shape key, write per-frame weights.

### Animation render notes (from stereo parity rules)

- Animated characters must be parented/keyframed ONCE and rendered in the same process for both eyes (parity rule #1).
- `bpy.ops.render.render(animation=True)` in headless = main thread, reliable. GUI daemon-thread render dies between eyes.
- For character animation: render both eyes from the same blend, same script, per-eye folder, then hstack.

### OVM rig-deform methodology (for character-grade rigging)

From `ovm-rig-deform` (saved in repo): draw the motion chain first (support/propulsion/contact), reproduce the failing pose, isolate one cause at a time, challenge with counter-poses (neutral, reversed, mixed-axis, mid-frames), verify with `pose_audit.py` (skin weights, mirror leakage, multi-frame strain, foot sliding). Key principle: "let the skeleton explain motion, the mesh carry stretch, the weights decide skin follow, corrective shape keys handle residuals."

### Rigify quick-start (verified end-to-end 2026-12-16)

Full pipeline tested via MCP on Blender 5.3:

```python
import bpy, addon_utils
addon_utils.enable("rigify", default_set=True, persistent=True)

# 1. create test mesh (or use existing)
bpy.ops.mesh.primitive_cylinder_add(...)   # body
bpy.ops.object.join()                       # merge parts

# 2. add metarig
bpy.ops.object.armature_human_metarig_add()  # 159 bones
meta = bpy.context.active_object

# 3. parent mesh to metarig with auto weights
bpy.ops.object.select_all(action='DESELECT')
mesh.select_set(True); meta.select_set(True)
bpy.context.view_layer.objects.active = meta
bpy.ops.object.parent_set(type='ARMATURE_AUTO')

# 4. generate rig
bpy.ops.object.mode_set(mode='POSE')
bpy.ops.pose.rigify_generate()               # -> RIG-<name>, 706 bones
bpy.ops.object.mode_set(mode='OBJECT')

# 5. CRITICAL FIX: repoint mesh to RIG + rename vertex groups to DEF- prefix
rig = bpy.data.objects["RIG-TestMetaRig"]
mesh.modifiers["Armature"].object = rig
mesh.parent = rig
mesh.matrix_parent_inverse = rig.matrix_world.inverted()
def_names = set(b.name for b in rig.pose.bones if b.name.startswith('DEF-'))
for g in mesh.vertex_groups:
    if not g.name.startswith('DEF-'):
        target = 'DEF-' + g.name
        if target in def_names:
            g.name = target

# 6. pose: set FK mode + rotate control bones
for side in ('L', 'R'):
    rig.pose.bones[f'upper_arm_parent.{side}']['IK_FK'] = 0.0  # 0=FK
pb = rig.pose.bones['upper_arm_fk.R']
pb.rotation_mode = 'XYZ'
pb.rotation_euler = (math.radians(-85), 0, 0)
```

**Gotchas (all hit during testing):**
- `parent_set(ARMATURE_AUTO)` binds vertex groups to **metarig** bone names (no DEF- prefix), but the generated RIG uses DEF- prefixed bones. Without the rename step, the mesh doesn't deform at all.
- MCP `execute_code` runs without a proper 3D viewport context — `bpy.ops.object.select_all()` / `mode_set()` fail with "context is incorrect". Use `bpy.context.temp_override(object=rig, active_object=rig, selected_objects=[rig], selected_editable_objects=[rig])` around mode switches.
- Rigify control bone names: `upper_arm_fk.L/R`, `forearm_fk.L/R`, `hand_fk.L/R`, `neck`, `head`, `chest`, `torso`, `hips`, `thigh_ik.L/R`, `hand_ik.L/R`. IK/FK switch is a custom property `IK_FK` on `upper_arm_parent.L/R` (0=FK, 1=IK).
- Filter out MCH-/ORG-/DEF-/VIS- prefixed bones to find the actual controls.
- A simple test mesh (cylinder+sphere) has no arm geometry, so arm control bones rotate "empty" — the pose looks wrong but the pipeline is proven. Use a mesh with actual limb geometry for visual confirmation.

## BVH mocap import → Rigify retarget (verified 2026-12-16)

Full pipeline on Blender 5.3.1: BVH file → monkey-patched import → retarget rotation channels onto Rigify FK bones → bake 60-frame keyframes → render.

### Blender 5.3.1 io_anim_bvh parser bugs (two off-by-one)

`io_anim_bvh/import_bvh.py` `read_bvh()` has two `lineIdx += 2` that should be `+= 1`:
- **A**: after ROOT/JOINT line — parser reads the CHANNELS line as the OFFSET line (OFFSET is at L+1). Fix symptom: `float('Xrotation')` ValueError or IndexError at first bone.
- **B**: after END SITE — `+= 2` runs even when no OFFSET line follows (spec says END SITE has no offset), skipping the next node line. Fix symptom: bones misaligned / trailing garbage.

**Patch strategy that works** (Program Files is read-only, `builtins.open` swap fails):
```python
import io_anim_bvh.import_bvh as core
orig_read = core.read_bvh
og = orig_read.__globals__          # Blender 5.3 namespace isolation: this IS the module dict
og["open"] = shadow_open            # shadow open fixes BVH text at read time
```
**Critical**: Blender 5.3 addons_core modules have **namespace isolation** — `builtins.open` replacement and `core.__dict__` injection both fail at runtime; **only `read_bvh.__globals__["open"]` sticks** (verified by probe). The shadow open inserts a dummy `OFFSET 0 0 0` line after every node/END-SITE line so the buggy `+= 2` lands on the real OFFSET.
- `mocap.bvh` also needs **16 missing `}`** (braces) — the generator didn't close joint blocks. Generate `mocap_braced.bvh` (add_braces.py) before import; import works only with braces present.
- Files: `work\bvh_fix\mp_bvh.py` (final monkey-patch), `work\rig_test\mocap_braced.bvh` (import file), `work\bvh_fix\sim_parser.py` (local Python simulation of the parser bug).

### Rigify FK chain diagnosis (the "ORG doesn't follow FK" bug)

Symptom: rotating `upper_arm_fk.L` 90° changes FK tail but **ORG tail and DEF tail stay at rest** → mesh doesn't deform.

**Root cause**: `ORG-upper_arm.L` carries `COPY_TRANSFORMS` from `upper_arm_fk.L` **and** from `upper_arm_ik.L`. A driver (`pose.bones["ORG-upper_arm.L"].constraints["tmp"].influence`, expr `1.0`) plus experiment residue (influence set to 0, constraint deleted and rebuilt by an earlier C-series experiment) left the chain dead. **Fix**: rebuild the FK→ORG `COPY_TRANSFORMS` (target=rig, subtarget=`upper_arm_fk.L`) — after rebuild FK→ORG→DEF→mesh all follow (verified: FK 90° → DEF tail moves, mesh diff 0.2584 on the test mesh).

**Diagnostic order that found it** (don't repeat these dead ends):
1. `make_test()` copies the mesh + Armature modifier → rotate bone → eval `to_mesh()` diff. **If mesh diff = 0 but bone tail moved**, the problem is in the constraint chain, not the mesh.
2. Mini armature single bone (no constraints, `use_deform=True`) → mesh diff 0.65 = **mesh + armature modifier path works**.
3. RIG rotate FK → ORG/DEF tail frozen = **COPY_TRANSFORMS chain dead**.
4. Compare ORG constraint lists: RIG had `[IK, FK]` after experiments vs C12 `[FK, IK]`; the FK→ORG constraint had been deleted/rebuilt without the rigify driver.

### mesh.copy() ghost vertex groups (Blender 5.3)

`char.data.copy()` **carries the object's 160 vertex groups into the copied mesh** (`new_obj.vertex_groups` = 160 immediately, before any `new()` call). Then `vertex_groups.new(name=...)` for the same names creates `.001`-suffixed duplicates (320 groups total). Weight assignment `new_obj.vertex_groups[name]` hits the ghost group (first match) — **deformation still works** (verified both ways), but `len(vertex_groups)` is misleading. Don't debug "missing weights" by group count.

### Retarget BVH → Rigify (verified)

BVH bone names match Rigify FK names 1:1 (`upper_arm_fk.L/R`, `forearm_fk.L/R`, `hand_fk.L/R`, `thigh_fk.L/R`, `shin_fk.L/R`, `foot_fk.L/R`). Mapping for the spine chain: BVH `hips`→RIG `hips`, `spine`→`spine_fk`, `chest`→`spine_fk.002`, `neck`→`neck`, `head`→`head`.

**Blender 5.3 keyframe path** — `action.fcurves` is gone, and `animation_data.fcurves` doesn't exist either. Use **per-bone `keyframe_insert`**:
```python
for layer in mocap.animation_data.action.layers:
    for strip in layer.strips:
        for cb in strip.channelbags:
            for fc in cb.fcurves:              # read source channels
                ...
# bake onto target rig
bpy.context.view_layer.objects.active = rig
rig.select_set(True)
for f in frames:
    for (bone, idx), samples in fc_map.items():
        pb = rig.pose.bones[MAP[bone]]
        pb.rotation_euler[idx] = samples[f]
        pb.keyframe_insert(data_path="rotation_euler", index=idx, frame=f)  # 3060 calls
```
The auto-created action ("RIG-HumanMetaRigAction") gets slot `OBRIG-HumanMetaRig` (handle matches the channelbag) — playback works out of the box.
- **Amplitude check**: this BVH is a subtle idle (R arm −85°..−55° about the bone axis, head ±8°, spine ±6°). Visual change from a front camera is small; rotate the camera to the side or scale rotations ×2-3 for a demo.

### Arm geometry for the test mesh (task A)

The cylinder+sphere test mesh has no limbs. Add arms with bmesh tubes along the DEF bone chain (`DEF-upper_arm.L`→`.001`→`DEF-forearm.L`→`.001`→`DEF-hand.L`, world coords from `bone.head_local/tail_local`), 5 tube segments per side, radii 0.048→0.020, then assign weight 0.85 to the closest bone by point-to-segment distance. Result: FK rotation deforms arms (verified 240/480 arm verts move, max 0.49 at 90°). Script: `work\add_arms.py`.

### Sky + dust particles

- "DustMotes" in this scene are **200 independent DustTemplate mesh objects** (DustGlow material, Principled Emission Strength 6.0), not a particle system. Half had `hide_render=True`.
- To make them visible: `hide_render=False` for all, reposition around the character (x 10±1.8, y ±2.2, z 0.3-2.6), scale 0.5-0.9 (0.045 base × random).
- Sky: world Background strength 3→6, ColorRamp (Z-height gradient) elements: ground warm (0.9,0.8,0.6), mid blue (0.3,0.55,0.95), zenith deep blue (0.12,0.32,0.85). VolumeScatter fog stays.
- White dust on bright sky needs **size + count**; a few large hexagons near camera read as artifacts — keep scale ≤0.9.
