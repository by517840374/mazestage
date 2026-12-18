"""Canon RF 5.2 mm nominal stereo geometry for Blender. Run via runpy.run_path."""
import math

import bpy


BASELINE_MM = 60.0
FISHEYE_DEG = 190.0
HALF_PI = math.pi / 2


def create_rig(*, mode='vr180', eye_size=1920, baseline_mm=BASELINE_MM,
               height_m=1.5, name='CamRig'):
    """Create a new isolated pair facing +Y. Returns the actual rig, left and right objects."""
    if mode not in ('vr180', 'fisheye'):
        raise ValueError('Expected vr180 or fisheye')
    if not math.isfinite(baseline_mm) or baseline_mm <= 0 or not math.isfinite(height_m):
        raise ValueError('Invalid physical dimensions')
    if not isinstance(eye_size, int) or not 4 <= eye_size <= 65536:
        raise ValueError('Invalid per-eye resolution')
    scene = bpy.context.scene
    units_m = scene.unit_settings.scale_length
    rig = bpy.data.objects.new(name, None)
    scene.collection.objects.link(rig)
    rig.location.z = height_m / units_m
    rig.empty_display_type = 'PLAIN_AXES'
    rig.empty_display_size = 0.12 / units_m
    rig['baseline_mm'] = baseline_mm
    rig['projection'] = mode
    rig['reference'] = 'Canon RF 5.2mm F2.8 L Dual Fisheye | ideal parallel pair'
    cameras = []
    for label, sign in [('CamL', -1), ('CamR', 1)]:
        data = bpy.data.cameras.new(label)
        camera = bpy.data.objects.new(label, data)
        scene.collection.objects.link(camera)
        camera.parent = rig
        camera.location.x = sign * baseline_mm / (2000 * units_m)
        camera.rotation_euler = (HALF_PI, 0, 0)
        data.display_size = 0.04 / units_m
        data.type = 'PANO'
        data.panorama_type = 'EQUIRECTANGULAR' if mode == 'vr180' else 'FISHEYE_EQUIDISTANT'
        data.longitude_min, data.longitude_max = -HALF_PI, HALF_PI
        data.latitude_min, data.latitude_max = -HALF_PI, HALF_PI
        data.fisheye_fov = math.radians(FISHEYE_DEG)
        data.clip_start = 0.01 / units_m
        data.clip_end = 1000 / units_m
        data.dof.use_dof = False
        data.stereo.use_spherical_stereo = False
        data.stereo.convergence_mode = 'PARALLEL'
        data.stereo.interocular_distance = baseline_mm / (1000 * units_m)
        cameras.append(camera)
    render = scene.render
    render.use_multiview = False
    render.use_border = False
    render.resolution_x = render.resolution_y = eye_size
    render.resolution_percentage = 100
    render.pixel_aspect_x = render.pixel_aspect_y = 1.0
    scene.camera = cameras[0]
    bpy.context.view_layer.update()
    validate_pair(*cameras, mode=mode, baseline_mm=baseline_mm)
    return rig, *cameras


def validate_pair(left, right, *, mode='vr180', baseline_mm=BASELINE_MM):
    """Check the evaluated cameras at the current frame, including parent transforms."""
    scene = bpy.context.scene
    render = scene.render
    if (render.use_multiview or render.use_border or render.resolution_x != render.resolution_y
            or render.pixel_aspect_x != render.pixel_aspect_y):
        raise ValueError('Use square, uncropped, single-view renders per eye')
    if left.parent is None or left.parent != right.parent:
        raise ValueError('Expected one shared camera rig')
    depsgraph = bpy.context.evaluated_depsgraph_get()
    eyes = [obj.evaluated_get(depsgraph) for obj in (left, right)]
    projection = {'vr180': 'EQUIRECTANGULAR', 'fisheye': 'FISHEYE_EQUIDISTANT'}[mode]
    for eye in eyes:
        data = eye.data
        if data.type != 'PANO' or data.panorama_type != projection or data.shift_x or data.shift_y:
            raise ValueError(f'{eye.name}: projection or lens shift changed')
        if mode == 'vr180':
            bounds = (data.longitude_min, data.longitude_max, data.latitude_min, data.latitude_max)
            expected = (-HALF_PI, HALF_PI, -HALF_PI, HALF_PI)
        else:
            bounds = (data.fisheye_fov,)
            expected = (math.radians(FISHEYE_DEG),)
        if any(abs(a-b) > 1e-6 for a, b in zip(bounds, expected)):
            raise ValueError(f'{eye.name}: angular coverage changed')
    a, b = eyes
    if (a.data.clip_start, a.data.clip_end) != (b.data.clip_start, b.data.clip_end):
        raise ValueError('Different near/far clipping')
    basis = a.matrix_world.to_3x3()
    other = b.matrix_world.to_3x3()
    if any((basis.col[i] - other.col[i]).length > 1e-5 for i in range(3)):
        raise ValueError('Eye rotations or scales differ')
    if not basis.is_orthogonal_axis_vectors or basis.determinant() <= 0:
        raise ValueError('Sheared or mirrored camera transform')
    delta = b.matrix_world.translation - a.matrix_world.translation
    delta_mm = delta * (1000 * scene.unit_settings.scale_length)
    target = basis.col[0].normalized() * baseline_mm
    if (delta_mm - target).length > 0.01:
        raise ValueError(f'Check eye order, rig scale and baseline: measured {tuple(delta_mm)} mm')
    return delta_mm.length
