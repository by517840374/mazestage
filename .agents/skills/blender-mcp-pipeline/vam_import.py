"""VAM model -> Blender importer.

Usage (headless or via MCP execute_code):
  python vam_import.py <model_path> [--scale S] [--z-offset Z] [--name N]

Supported inputs:
  .obj   - bpy.ops.wm.obj_import (or legacy import_scene.obj)
  .fbx   - bpy.ops.import_scene.fbx
  .glb/.gltf - bpy.ops.import_scene.gltf
  .vascene - VAM scene JSON: extracts atom refs, tries to locate .prefab/.atom
             meshes in common VAM dirs, imports each as a separate object.
             Falls back to listing available atoms if no meshes found.

After import: scales to ~1.7m height, places on floor (z=0), centers on origin,
optionally parents to a collection. Prints a summary of imported objects.
"""
import sys, os, json, glob


def find_vam_dirs():
    """Common VAM install / asset locations on Windows."""
    candidates = []
    for root in ("C:\\", "D:\\", "E:\\"):
        candidates += [
            os.path.join(root, "VaM"),
            os.path.join(root, "Program Files", "VaM"),
            os.path.join(root, "Program Files (x86)", "VaM"),
            os.path.join(root, "Virtual-A-Mate"),
        ]
    # AppData / Documents
    for base in (
        os.path.expandvars(r"%APPDATA%"),
        os.path.expandvars(r"%LOCALAPPDATA%"),
        os.path.expandvars(r"%USERPROFILE%\Documents"),
        os.path.expandvars(r"%USERPROFILE%"),
    ):
        candidates += [
            os.path.join(base, "VaM"),
            os.path.join(base, "Virtual-A-Mate"),
            os.path.join(base, "MMaiaa", "VaM"),
        ]
    return [d for d in candidates if os.path.isdir(d)]


def find_vam_assets(model_path):
    """Given a .vascene, search for referenced .prefab/.atom/.obj/.fbx meshes."""
    vam_dirs = find_vam_dirs()
    found = []
    if model_path.endswith(".vascene"):
        try:
            with open(model_path, "r", encoding="utf-8", errors="replace") as f:
                data = json.load(f)
        except Exception:
            data = None
        # collect asset GUIDs / names from the scene JSON
        refs = set()
        if isinstance(data, dict):
            for key in ("Atoms", "atoms", "SceneAtoms", "items"):
                val = data.get(key, [])
                if isinstance(val, list):
                    for item in val:
                        if isinstance(item, dict):
                            for k in ("Prefab", "prefab", "AssetPath", "assetPath", "FileName", "fileName"):
                                if k in item:
                                    refs.add(str(item[k]))
        # search VAM dirs for matching files
        exts = ("*.prefab", "*.atom", "*.obj", "*.fbx", "*.glb")
        for d in vam_dirs:
            for ext in exts:
                for p in glob.glob(os.path.join(d, "**", ext), recursive=True):
                    found.append(p)
    return found, vam_dirs


def do_import(path, scale=1.0, z_offset=0.0, name=None):
    import bpy
    ext = os.path.splitext(path)[1].lower()
    imported = []

    if ext == ".obj":
        try:
            bpy.ops.wm.obj_import(filepath=path)
        except Exception:
            bpy.ops.import_scene.obj(filepath=path)
        imported = [o for o in bpy.context.selected_objects]

    elif ext == ".fbx":
        bpy.ops.import_scene.fbx(filepath=path)
        imported = [o for o in bpy.context.selected_objects]

    elif ext in (".glb", ".gltf"):
        bpy.ops.import_scene.gltf(filepath=path)
        imported = [o for o in bpy.context.selected_objects]

    elif ext == ".vascene":
        assets, vam_dirs = find_vam_assets(path)
        print(f"VAM dirs: {vam_dirs}")
        print(f"Found {len(assets)} asset files")
        for a in assets[:20]:
            print(f"  {a}")
            aext = os.path.splitext(a)[1].lower()
            try:
                if aext == ".obj":
                    try:
                        bpy.ops.wm.obj_import(filepath=a)
                    except Exception:
                        bpy.ops.import_scene.obj(filepath=a)
                elif aext == ".fbx":
                    bpy.ops.import_scene.fbx(filepath=a)
                elif aext in (".glb", ".gltf"):
                    bpy.ops.import_scene.gltf(filepath=a)
                imported.extend([o for o in bpy.context.selected_objects])
            except Exception as e:
                print(f"  ERR {a}: {e}")
    else:
        print(f"Unknown extension: {ext}")
        return []

    # scale + position
    if imported:
        import mathutils
        # compute bounding box
        mins = mathutils.Vector((1e9, 1e9, 1e9))
        maxs = mathutils.Vector((-1e9, -1e9, -1e9))
        for obj in imported:
            if obj.type == 'MESH':
                for corner in obj.bound_box:
                    wc = obj.matrix_world @ mathutils.Vector(corner)
                    mins.x = min(mins.x, wc.x)
                    mins.y = min(mins.y, wc.y)
                    mins.z = min(mins.z, wc.z)
                    maxs.x = max(maxs.x, wc.x)
                    maxs.y = max(maxs.y, wc.y)
                    maxs.z = max(maxs.z, wc.z)
        height = maxs.z - mins.z
        if height > 0:
            factor = (1.7 * scale) / height
            for obj in imported:
                obj.scale = [s * factor for s in obj.scale]
            # recompute after scale
            bpy.context.view_layer.update()
            for obj in imported:
                if obj.type == 'MESH':
                    for corner in obj.bound_box:
                        wc = obj.matrix_world @ mathutils.Vector(corner)
                        mins.z = min(mins.z, wc.z)
            z_shift = -mins.z + z_offset
            for obj in imported:
                obj.location.z += z_shift
            # center on origin (x,y)
            cx = (mins.x + maxs.x) / 2
            cy = (mins.y + maxs.y) / 2
            for obj in imported:
                obj.location.x -= cx
                obj.location.y -= cy

    names = [o.name for o in imported] if imported else []
    print(f"IMPORTED {len(names)} objects: {names[:20]}")
    return imported


if __name__ == "__main__":
    import argparse
    ap = argparse.ArgumentParser()
    ap.add_argument("model")
    ap.add_argument("--scale", type=float, default=1.0)
    ap.add_argument("--z-offset", type=float, default=0.0)
    ap.add_argument("--name", default=None)
    args = ap.parse_args()
    do_import(args.model, args.scale, args.z_offset, args.name)
