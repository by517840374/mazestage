"""Build a VAM bone armature + apply a pose preset in the live Blender (via MCP socket).

Run with the analysis bundle present. Reads vam_analysis.json, builds an armature
from the VAM bone hierarchy (parent chains inferred from the standard VAM skeleton),
sets each bone's rotation from the chosen .vap pose (degrees -> euler), and reports.

VAM bone coordinate note: VAM bones store rotation in degrees (XYZ order, 0-360 wrap)
and position as local offsets in metres. We map them onto Blender bones named 1:1.

Usage (host side):
  python vam_blender_build.py --analysis vam_analysis.json --pose Preset_07 --build
"""
import argparse
import json
import math
import socket
from pathlib import Path

# --- VAM skeleton: bone -> parent (standard Simone/VAM hierarchy) ---
PARENTS = {
    'control': None,
    'hip': 'control',
    'pelvis': 'hip',
    'abdomen': 'pelvis',
    'abdomen2': 'abdomen',
    'chest': 'abdomen2',
    'neck': 'chest',
    'head': 'neck',
    'rEye': 'head', 'lEye': 'head',
    'upperJaw': 'head', 'lowerJaw': 'upperJaw',
    'tongueBase': 'lowerJaw', 'tongue01': 'tongueBase', 'tongue02': 'tongue01',
    'tongue03': 'tongue02', 'tongue04': 'tongue03', 'tongue05': 'tongue04', 'tongueTip': 'tongue05',
    'rCollar': 'chest', 'lCollar': 'chest',
    'rShldr': 'rCollar', 'lShldr': 'lCollar',
    'rForeArm': 'rShldr', 'lForeArm': 'lShldr',
    'rHand': 'rForeArm', 'lHand': 'lForeArm',
    'rCarpal1': 'rHand', 'rCarpal2': 'rHand',
    'rIndex1': 'rCarpal1', 'rIndex2': 'rIndex1', 'rIndex3': 'rIndex2',
    'rMid1': 'rCarpal2', 'rMid2': 'rMid1', 'rMid3': 'rMid2',
    'rRing1': 'rCarpal2', 'rRing2': 'rRing1', 'rRing3': 'rRing2',
    'rPinky1': 'rCarpal1', 'rPinky2': 'rPinky1', 'rPinky3': 'rPinky2',
    'rThumb1': 'rCarpal1', 'rThumb2': 'rThumb1', 'rThumb3': 'rThumb2',
    'lCarpal1': 'lHand', 'lCarpal2': 'lHand',
    'lIndex1': 'lCarpal1', 'lIndex2': 'lIndex1', 'lIndex3': 'lIndex2',
    'lMid1': 'lCarpal2', 'lMid2': 'lMid1', 'lMid3': 'lMid2',
    'lRing1': 'lCarpal2', 'lRing2': 'lRing1', 'lRing3': 'lRing2',
    'lPinky1': 'lCarpal1', 'lPinky2': 'lPinky1', 'lPinky3': 'lPinky2',
    'lThumb1': 'lCarpal1', 'lThumb2': 'lThumb1', 'lThumb3': 'lThumb2',
    'rThigh': 'pelvis', 'lThigh': 'pelvis',
    'LGlute': 'pelvis', 'RGlute': 'pelvis',
    'rShin': 'rThigh', 'lShin': 'lThigh',
    'rFoot': 'rShin', 'lFoot': 'lShin',
    'rToe': 'rFoot', 'lToe': 'lFoot',
    'rBigToe': 'rToe', 'rSmallToe1': 'rToe', 'rSmallToe2': 'rToe', 'rSmallToe3': 'rToe', 'rSmallToe4': 'rToe',
    'lBigToe': 'lToe', 'lSmallToe1': 'lToe', 'lSmallToe2': 'lToe', 'lSmallToe3': 'lToe', 'lSmallToe4': 'lToe',
    'rPectoral': 'chest', 'lPectoral': 'chest',
    'rNipple': 'rPectoral', 'lNipple': 'lPectoral',
    'Gen1': 'pelvis', 'Gen2': 'Gen1', 'Gen3': 'Gen2', 'Testes': 'pelvis',
}


def socket_exec(code: str, timeout: int = 120):
    s = socket.create_connection(("127.0.0.1", 9876), timeout=timeout)
    s.sendall(json.dumps({"type": "execute_code", "params": {"code": code}}).encode())
    s.settimeout(timeout)
    buf = b""
    depth = 0
    started = False
    while True:
        d = s.recv(1 << 16)
        if not d:
            break
        for ch in d:
            buf += bytes([ch])
            if ch == 0x7B:
                depth += 1
                started = True
            elif ch == 0x7D:
                depth -= 1
                if started and depth == 0:
                    break
        if started and depth == 0:
            break
    s.close()
    return json.loads(buf.decode())


def build_armature_code(analysis: dict, pose_name: str) -> str:
    person = analysis['person']
    pose = analysis['poses'].get(pose_name, {})
    # bone set = PARENTS keys (the canonical skeleton), intersected with what the scene has
    scene_bones = set(person['bones'])
    skel = [b for b in PARENTS if b in scene_bones or b == 'control']
    bones_json = json.dumps(skel)
    parents_json = json.dumps(PARENTS)
    return f'''
import bpy, math, json
BONES = json.loads(r"""{bones_json}""")
PARENTS = json.loads(r"""{parents_json}""")
POSE = json.loads(r"""{json.dumps(pose)}""")

# fresh collection for the VAM rig
for nm in ("VAMRig",):
    o = bpy.data.objects.get(nm)
    if o: bpy.data.objects.remove(o, do_unlink=True)

arm = bpy.data.armatures.new("VAMRig")
rig = bpy.data.objects.new("VAMRig", arm)
bpy.context.scene.collection.objects.link(rig)
bpy.context.view_layer.objects.active = rig
for o in bpy.data.objects: o.select_set(False)
rig.select_set(True)
bpy.ops.object.mode_set(mode='EDIT')

# create bones along a vertical stack (rest positions refined when the mesh arrives)
created = {{}}
def depth(b):
    d = 0; p = PARENTS.get(b)
    while p: d += 1; p = PARENTS.get(p)
    return d
order = sorted(BONES, key=depth)
# layout: accumulate local position offsets down the parent chain (VAM stores
# each bone's position as a local offset from its parent). control is the root.
world = {{}}
def layout(b):
    if b in world: return world[b]
    p = PARENTS.get(b)
    base = world.get(p, (0.0, 0.0, 0.0)) if p else (0.0, 0.0, 0.0)
    pos = POSE.get(b, {{}}).get('position') or {{}}
    x = base[0] + float(pos.get('x', 0) or 0)
    y = base[1] + float(pos.get('y', 0) or 0)
    z = base[2] + float(pos.get('z', 0) or 0)
    world[b] = (x, y, z)
    return world[b]
for b in order:
    layout(b)
for b in order:
    eb = arm.edit_bones.new(b)
    h = world.get(b, (0, 0, 0))
    eb.head = (h[0], h[2], h[1])   # VAM y-up -> Blender z-up
    eb.tail = (h[0], h[2], h[1] + 0.05)
    created[b] = eb
for b, eb in created.items():
    p = PARENTS.get(b)
    if p and p in created:
        eb.parent = created[p]
bpy.ops.object.mode_set(mode='OBJECT')

# apply pose rotations (degrees)
applied = 0
for bname, data in POSE.items():
    pb = rig.pose.bones.get(bname)
    if not pb: continue
    rot = data.get('rotation')
    if rot:
        pb.rotation_mode = 'XYZ'
        pb.rotation_euler = (math.radians(float(rot['x'])), math.radians(float(rot['y'])), math.radians(float(rot['z'])))
        applied += 1
bpy.context.view_layer.update()
print(f"VAMRig built: {{len(arm.bones)}} bones, pose '{{'{pose_name}'}}' applied to {{applied}} bones")
'''


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--analysis', default='work/vam_megan/extracted/vam_analysis.json')
    ap.add_argument('--pose', default='Preset_07')
    ap.add_argument('--build', action='store_true')
    args = ap.parse_args()
    analysis = json.loads(Path(args.analysis).read_text(encoding='utf-8'))
    code = build_armature_code(analysis, args.pose)
    Path(args.analysis).with_name('vam_build_code.py').write_text(code, encoding='utf-8')
    print(f"[build] code written ({len(code)} chars), pose={args.pose}")
    if args.build:
        r = socket_exec(code)
        print(json.dumps(r, indent=1)[:1200])


if __name__ == '__main__':
    main()
