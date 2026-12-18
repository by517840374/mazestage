"""VAM .var asset-pack analyzer / Blender importer.

A .var is a zip. This script:
  1. extracts it,
  2. parses Saves/scene/*.json (the scene) and Custom/SubScene/**/*.json,
  3. reads the Person atom: bone controls, geometry refs, morph list, textures,
  4. parses .vap pose presets -> per-bone position/rotation (degrees),
  5. parses .vmi (JSON morph meta + bone formulas) and .vmb (binary vertex deltas),
  6. writes a normalized JSON bundle + (with --blender) builds/imports into Blender.

Usage:
  python vam_var_import.py analyze <file.var> [-o outdir]
  python vam_var_import.py blender <file.var> [--simone mesh.blend|path] [--pose Preset_07]

Key facts (verified on VAM-XJ.Megan.1.var):
  - scene atoms[].storables is a LIST of {id:...} dicts (not a dict).
  - geometry.character = "Simone"  -> base mesh lives in the VAM install, NOT the .var.
  - .vmi is JSON: {numDeltas, formulas:[{targetType,target,multiplier}], ...}
  - .vmb is binary: uint32 count header + count*16 bytes (4 floats/vertex delta).
  - .vap pose: storables[] with *Control physics + bone-level {position,rotation} in degrees.
  - textures use SELF:/... refs resolving inside the extracted .var.
"""
import argparse
import json
import struct
import sys
import zipfile
from pathlib import Path


def extract_var(var_path: str, out_dir: str) -> Path:
    out = Path(out_dir)
    out.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(var_path) as z:
        z.extractall(out)
    return out


def storable_list(atom: dict) -> list:
    st = atom.get('storables', [])
    return st if isinstance(st, list) else []


def storable_map(atom: dict) -> dict:
    return {s.get('id'): s for s in storable_list(atom) if isinstance(s, dict)}


def find_scene(root: Path):
    saves = list(root.glob('Saves/scene/*.json'))
    if saves:
        return saves[0]
    subs = list(root.glob('Custom/SubScene/**/*.json'))
    return subs[0] if subs else None


def parse_vmi(path: Path):
    return json.loads(path.read_text(encoding='utf-8'))


def parse_vmb(path: Path, expected: int):
    raw = path.read_bytes()
    count = struct.unpack('<I', raw[:4])[0]
    body = raw[4:]
    recs = len(body) // 16
    return {'header_count': count, 'expected': expected, 'records': recs,
            'bytes': len(raw), 'first4': [list(struct.unpack('<4f', body[i*16:(i+1)*16])) for i in range(min(4, recs))]}


def parse_vap(path: Path):
    d = json.loads(path.read_text(encoding='utf-8'))
    bones = {}
    for s in d.get('storables', []):
        sid = s.get('id', '')
        if 'Control' in sid:
            continue
        pos, rot = s.get('position'), s.get('rotation')
        if pos or rot:
            bones[sid] = {'position': pos, 'rotation': rot}
    return bones


def analyze(var_path: str, out_dir: str):
    root = extract_var(var_path, out_dir)
    scene_path = find_scene(root)
    scene = json.loads(scene_path.read_text(encoding='utf-8'))
    report = {'var': var_path, 'root': str(root), 'scene': str(scene_path),
              'atoms': [], 'person': None, 'poses': {}, 'morphs': {}, 'textures': {}}

    for a in scene.get('atoms', []):
        report['atoms'].append(a['id'])

    person = next((a for a in scene['atoms'] if a['id'] == 'Person'), None)
    if person:
        sm = storable_map(person)
        geo = sm.get('geometry', {})
        report['person'] = {
            'character': geo.get('character'),
            'clothing': [c.get('id') for c in geo.get('clothing', [])],
            'hair': [h.get('id') for h in geo.get('hair', [])],
            'morph_weights': {m['name']: m['value'] for m in geo.get('morphs', [])},
            'bone_controls': [k for k in sm if k.endswith('Control')],
            'bones': [k for k in sm if not k.endswith('Control') and k not in
                      ('geometry','skin','textures','teeth','tongue','mouth','irises','sclera',
                       'AutoExpressions','FemaleEyelashes','MaleEyelashes','BreastPhysicsMesh')],
        }
        tx = sm.get('textures', {})
        report['textures'] = {k: v for k, v in tx.items() if isinstance(v, str) and v.startswith('SELF:')}

    # morph files
    for vmi in root.glob('Custom/Atom/Person/Morphs/**/*.vmi'):
        meta = parse_vmi(vmi)
        vmb = vmi.with_suffix('.vmb')
        bin_info = parse_vmb(vmb, meta.get('numDeltas', 0)) if vmb.exists() else None
        report['morphs'][meta['id']] = {'vmi': str(vmi.relative_to(root)), 'meta': {
            'numDeltas': meta.get('numDeltas'), 'formulas': len(meta.get('formulas', [])),
            'group': meta.get('group'), 'region': meta.get('region')}, 'vmb': bin_info}

    # poses
    for vap in root.glob('Custom/Atom/Person/Pose/*.vap'):
        report['poses'][vap.stem] = parse_vap(vap)

    # lights from any SubScene JSON (VAM InvisibleLight / ImagePanelEmissive atoms)
    lights = []
    for sub in root.glob('Custom/SubScene/**/*.json'):
        sd = json.loads(sub.read_text(encoding='utf-8'))
        for a in sd.get('atoms', []):
            sm = {s['id']: s for s in a.get('storables', []) if isinstance(s, dict)}
            L = sm.get('Light')
            if not L:
                continue
            lp = a.get('localPosition') or a.get('position') or {}
            lights.append({
                'id': a['id'], 'type': L.get('type'), 'intensity': L.get('intensity'),
                'range': L.get('range'), 'spotAngle': L.get('spotAngle'),
                'shadows': L.get('shadowsOn'), 'shadowStrength': L.get('shadowStrength'),
                'pos': {k: lp.get(k) for k in ('x', 'y', 'z')},
            })
    report['lights'] = lights
    if lights:
        print(f"[analyze] lights: {len(lights)} ({sum(1 for l in lights if l['type']=='Spot')} spot, "
              f"{sum(1 for l in lights if l['type']=='Point')} point)")

    out = Path(out_dir) / 'vam_analysis.json'
    out.write_text(json.dumps(report, indent=1, ensure_ascii=False), encoding='utf-8')
    print(f"[analyze] atoms={len(report['atoms'])} poses={len(report['poses'])} morphs={len(report['morphs'])}")
    if report['person']:
        p = report['person']
        print(f"[analyze] character={p['character']} clothing={len(p['clothing'])} "
              f"boneControls={len(p['bone_controls'])} bones={len(p['bones'])} "
              f"morphWeights={len(p['morph_weights'])}")
    for mid, m in report['morphs'].items():
        print(f"[analyze] morph {mid}: deltas={m['meta']['numDeltas']} formulas={m['meta']['formulas']} "
              f"vmb_recs={m['vmb']['records'] if m['vmb'] else '-'}")
    print(f"[analyze] -> {out}")
    return report


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('mode', choices=['analyze', 'blender'])
    ap.add_argument('var')
    ap.add_argument('-o', '--outdir', default=None)
    ap.add_argument('--simone', default=None, help='path to a Simone base-mesh .blend or .obj')
    ap.add_argument('--pose', default=None, help='pose preset stem to apply (blender mode)')
    args = ap.parse_args()
    outdir = args.outdir or str(Path(args.var).with_suffix('') .parent / (Path(args.var).stem + '_var'))
    if args.mode == 'analyze':
        analyze(args.var, outdir)
    else:
        analyze(args.var, outdir)
        print('[blender] mode: import into Blender via MCP/headless (see vam_blender_build.py)')


if __name__ == '__main__':
    main()
