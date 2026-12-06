#!/usr/bin/env python3
"""Renders the DS and 3DS card models (tools/ds-mould/models, CC licensed,
no credit required) straight on from the front, for make.py: the plastic's
shading in plain grey, and where the label goes. Needs Blender's Python
module (pip install bpy).

    python3 tools/ds-mould/render_models.py

writes tools/ds-mould/renders/{nds,n3ds}_{shade,label}.png: the DS card's
label is its model's Plane, the 3DS card's the faces of its sunken well.
Only the geometry is used, never a texture.
"""
from pathlib import Path

import bpy
import mathutils
from PIL import Image

HERE = Path(__file__).resolve().parent
MODELS, RENDERS = HERE / "models", HERE / "renders"
RES = 1800


def clear():
    for o in list(bpy.data.objects):
        bpy.data.objects.remove(o)


def meshes():
    return [o for o in bpy.context.scene.objects if o.type == "MESH"]


def frame(objs, view):
    """An orthographic camera looking down -view at the objects' bounds."""
    sc = bpy.context.scene
    d = mathutils.Vector(view).normalized()
    up = mathutils.Vector((0, 0, 1)) if abs(d.z) < 0.9 else mathutils.Vector((0, 1, 0))
    right = d.cross(up).normalized()
    up = right.cross(d).normalized()
    pts = [o.matrix_world @ mathutils.Vector(c) for o in objs for c in o.bound_box]
    us = [p.dot(right) for p in pts]
    vs = [p.dot(up) for p in pts]
    cu, cv = (min(us) + max(us)) / 2, (min(vs) + max(vs)) / 2
    w, h = max(us) - min(us), max(vs) - min(vs)
    centre = sum(pts, mathutils.Vector()) / len(pts)
    depth = centre.dot(d)
    cam = bpy.data.cameras.new("cam")
    cam.type = "ORTHO"
    cam.ortho_scale = max(w, h) * 1.02
    cam.clip_end = 1000
    co = bpy.data.objects.new("cam", cam)
    sc.collection.objects.link(co)
    sc.camera = co
    co.location = right * cu + up * cv + d * (depth - 10 * max(w, h))
    co.rotation_euler = mathutils.Matrix((right, up, -d)).transposed().to_euler()
    sc.render.resolution_x = sc.render.resolution_y = RES
    sc.render.film_transparent = True
    # The bounds' box within the square frame, in pixels.
    s = RES / cam.ortho_scale
    return (round(RES / 2 - w / 2 * s), round(RES / 2 - h / 2 * s),
            round(RES / 2 + w / 2 * s), round(RES / 2 + h / 2 * s))


def shade(path):
    """The plastic's relief: matte grey under a soft light from the upper
    left, so bevels and the label well's walls catch light and shadow."""
    sc = bpy.context.scene
    sc.render.engine = "CYCLES"
    sc.cycles.device = "CPU"
    sc.cycles.samples = 64
    sc.cycles.use_denoising = False
    sc.view_settings.view_transform = "Standard"
    world = bpy.data.worlds.new("w")
    world.use_nodes = True
    world.node_tree.nodes["Background"].inputs[0].default_value = (1, 1, 1, 1)
    world.node_tree.nodes["Background"].inputs[1].default_value = 0.35
    sc.world = world
    mat = bpy.data.materials.new("plastic")
    mat.use_nodes = True
    bsdf = mat.node_tree.nodes["Principled BSDF"]
    bsdf.inputs["Base Color"].default_value = (0.5, 0.5, 0.5, 1)
    bsdf.inputs["Roughness"].default_value = 0.6
    for o in meshes():
        o.data.materials.clear()
        o.data.materials.append(mat)
    cam = sc.camera
    sun = bpy.data.lights.new("sun", "SUN")
    sun.energy = 2.2
    sun.angle = 0.35
    so = bpy.data.objects.new("sun", sun)
    sc.collection.objects.link(so)
    # From the upper left of the picture, 35 degrees above the card's face.
    r, u, back = (cam.matrix_world.to_3x3().col[i] for i in range(3))
    import math
    dirn = (-r + u).normalized() * math.cos(math.radians(35)) + back * math.sin(math.radians(35))
    so.rotation_euler = (-dirn).to_track_quat("-Z", "Y").to_euler()
    sc.render.filepath = str(path)
    bpy.ops.render.render(write_still=True)
    bpy.data.objects.remove(so)


def render(path, colour_type, light="STUDIO", cavity=True):
    sc = bpy.context.scene
    sc.render.engine = "BLENDER_WORKBENCH"
    sh = sc.display.shading
    sh.light = light
    sh.color_type = colour_type
    sh.single_color = (0.5, 0.5, 0.5)
    sh.show_cavity = cavity
    sh.cavity_type = "BOTH"
    sh.show_specular_highlight = False
    sc.view_settings.view_transform = "Standard"
    sc.render.filepath = str(path)
    bpy.ops.render.render(write_still=True)


def crop(path, box, turn):
    """The card's bounds, stretched to the mould's front (936 x 882: the
    real card's 35 x 33 mm at three texels a pixel)."""
    im = Image.open(path).crop(box).resize((936, 882), Image.LANCZOS)
    if turn:
        im = im.rotate(180)
    im.save(path, optimize=True)


def nds():
    clear()
    bpy.ops.wm.obj_import(filepath=str(MODELS / "nds_card.obj"))
    objs = meshes()
    card = [o for o in objs if not o.name.startswith("Plane")]
    plane = [o for o in objs if o.name.startswith("Plane")]
    # The card lies face up, upright as modelled, its well's cut corner at
    # the bottom left like the 3DS card's.
    box = frame(card, (0, 0, -1))
    for o in plane:
        o.hide_render = True
    shade(RENDERS / "nds_shade.png")
    crop(RENDERS / "nds_shade.png", box, False)
    for o in card:
        o.hide_render = True
    for o in plane:
        o.hide_render = False
        o.location.z += 1  # above the shell, so nothing hides it
    sh = bpy.context.scene.display.shading
    sh.single_color = (1, 1, 1)
    render(RENDERS / "nds_label.png", "SINGLE", light="FLAT", cavity=False)
    crop(RENDERS / "nds_label.png", box, False)


def n3ds():
    clear()
    bpy.ops.import_scene.fbx(filepath=str(MODELS / "n3ds_card.fbx"))
    card = [o for o in meshes() if "CARTRIDGE" in o.name]
    for o in meshes():
        o.hide_render = o not in card
    box = frame(card, (0, 1, 0))
    shade(RENDERS / "n3ds_shade.png")
    crop(RENDERS / "n3ds_shade.png", box, False)
    # The label well: the front faces sunk below the card's face.
    import bmesh
    o = card[0]
    me = o.data.copy()
    bm = bmesh.new()
    bm.from_mesh(me)
    mw = o.matrix_world
    view = mathutils.Vector((0, 1, 0))
    def depth(f):
        return (mw @ f.calc_center_median()).dot(view)
    front = [f for f in bm.faces if (mw.to_3x3() @ f.normal).normalized().dot(view) < -0.99]
    face = min(depth(f) for f in front)
    keep = {f for f in front if depth(f) > face + 1e-5 and f.calc_area() > 0}
    bmesh.ops.delete(bm, geom=[f for f in bm.faces if f not in keep], context="FACES")
    bm.to_mesh(me)
    well = bpy.data.objects.new("well", me)
    bpy.context.scene.collection.objects.link(well)
    well.matrix_world = mw.copy()
    well.location -= view * 0.01  # in front of the shell
    o.hide_render = True
    sh = bpy.context.scene.display.shading
    sh.single_color = (1, 1, 1)
    render(RENDERS / "n3ds_label.png", "SINGLE", light="FLAT", cavity=False)
    crop(RENDERS / "n3ds_label.png", box, False)


if __name__ == "__main__":
    RENDERS.mkdir(exist_ok=True)
    nds()
    n3ds()
    print("wrote", ", ".join(sorted(p.name for p in RENDERS.glob("*.png"))))
