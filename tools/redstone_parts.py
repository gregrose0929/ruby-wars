"""Textures, models, loot and names for the redstone base parts: Door Panel, Lift Platform, Redstone Receiver, Remote Control.

Usage:  python tools/redstone_parts.py   (from the project root; needs Pillow)
"""
import json
import os

from PIL import Image, ImageDraw

from belt_textures import STEEL, STEEL_HI, STEEL_LO, YELLOW, RUBY, RUBY_HI, panel

ROOT = "src/main/resources/assets/rubymod"
DATA = "src/main/resources/data"
TEX = f"{ROOT}/textures/block"
BLACK = (28, 28, 32)


def write(path, data):
    with open(path, "w", newline="\n") as f:
        json.dump(data, f, indent="\t")
        f.write("\n")


def save(im, name, kind="block"):
    im.save(f"{ROOT}/textures/{kind}/{name}.png")


def c(rgb):
    return rgb + (255,)


# ------------------------------------------------------------------ textures

def door_panel():
    """Corrugated steel, ribbed side to side (a hangar door's shutter), with a rivet at each end of a rib."""
    im = Image.new("RGBA", (16, 16), c((96, 102, 112)))
    d = ImageDraw.Draw(im)
    for y in range(0, 16, 4):
        d.line([0, y, 15, y], fill=c(STEEL_HI))
        d.line([0, y + 1, 15, y + 1], fill=c((110, 117, 128)))
        d.line([0, y + 3, 15, y + 3], fill=c((70, 75, 84)))
        d.point((1, y + 2), fill=c(STEEL_LO))
        d.point((14, y + 2), fill=c(STEEL_LO))
    return im


def lift_top():
    """Checker plate steel inside a yellow and black hazard border."""
    im = Image.new("RGBA", (16, 16), c((84, 90, 100)))
    d = ImageDraw.Draw(im)
    for y in range(2, 14, 3):
        for x in range(2 + (y // 3) % 2, 14, 3):
            d.line([x, y, x + 1, y + 1], fill=c((124, 130, 140)))
    for i in range(16):
        col = YELLOW if (i // 2) % 2 == 0 else BLACK
        for (x, y) in ((i, 0), (15, i), (15 - i, 15), (0, 15 - i)):
            d.point((x, y), fill=c(col))
    return im


def lift_side():
    """Hazard stripes along the top, steel below."""
    im = panel()
    d = ImageDraw.Draw(im)
    for x in range(-6, 16):
        for k in range(5):
            xx, yy = x + k, k
            if 0 <= xx < 16 and ((x // 3) % 2 == 0):
                d.point((xx, yy), fill=c(YELLOW))
            elif 0 <= xx < 16:
                d.point((xx, yy), fill=c(BLACK))
    d.line([0, 5, 15, 5], fill=c(STEEL_LO))
    return im


def receiver_side(on):
    """A steel box with a little antenna badge and a lamp: dark red off, bright red on."""
    im = panel()
    d = ImageDraw.Draw(im)
    d.rectangle([4, 4, 11, 11], fill=c(STEEL_LO))
    lamp = RUBY_HI if on else (90, 24, 34)
    d.rectangle([6, 6, 9, 9], fill=c(lamp))
    if on:
        d.point((6, 6), fill=c((255, 200, 210)))
    # Signal arcs over the lamp.
    arc = YELLOW if on else (120, 110, 60)
    d.line([5, 2, 10, 2], fill=c(arc))
    d.point((4, 3), fill=c(arc))
    d.point((11, 3), fill=c(arc))
    return im


def receiver_top(on):
    im = panel()
    d = ImageDraw.Draw(im)
    d.ellipse([5, 5, 10, 10], fill=c(STEEL_LO))
    d.rectangle([7, 7, 8, 8], fill=c(RUBY_HI if on else (90, 24, 34)))
    return im


def remote_item():
    """A black handheld remote: antenna, a little screen, four coloured buttons."""
    im = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    d.line([11, 0, 11, 3], fill=c((150, 150, 160)))                      # antenna
    d.point((11, 0), fill=c(RUBY_HI))
    d.rounded_rectangle([4, 3, 12, 15], radius=2, fill=c(BLACK), outline=c((60, 60, 70)))
    d.rectangle([6, 5, 10, 7], fill=c((40, 90, 80)))                     # screen
    d.point((7, 6), fill=c((120, 230, 190)))
    for (x, y, col) in ((6, 9, RUBY), (9, 9, (60, 140, 240)), (6, 12, (80, 210, 90)), (9, 12, YELLOW)):
        d.rectangle([x, y, x + 1, y + 1], fill=c(col))
    return im


# ------------------------------------------------------------------ models

def cube(faces, particle):
    return {"parent": "minecraft:block/block", "textures": {**faces, "particle": particle},
            "elements": [{"from": [0, 0, 0], "to": [16, 16, 16],
                          "faces": {f: {"texture": "#" + f, "cullface": f} for f in ("north", "south", "east", "west", "up", "down")}}]}


def loot(name):
    write(f"{DATA}/rubymod/loot_table/blocks/{name}.json", {"type": "minecraft:block", "pools": [{
        "rolls": 1, "entries": [{"type": "minecraft:item", "name": f"rubymod:{name}"}],
        "conditions": [{"condition": "minecraft:survives_explosion"}]}]})


def main():
    t = "rubymod:block/"
    M = f"{ROOT}/models/block"
    S = f"{ROOT}/blockstates"
    I = f"{ROOT}/items"
    save(door_panel(), "door_panel")
    save(lift_top(), "lift_platform_top")
    save(lift_side(), "lift_platform_side")
    for on in (False, True):
        save(receiver_side(on), "redstone_receiver_side" + ("_on" if on else ""))
        save(receiver_top(on), "redstone_receiver_top" + ("_on" if on else ""))
    save(remote_item(), "remote_control", "item")

    # Door Panel: the same ribbed steel all round (an open panel isn't drawn at all).
    write(f"{M}/door_panel.json", {"parent": "minecraft:block/cube_all", "textures": {"all": t + "door_panel"}})
    write(f"{S}/door_panel.json", {"variants": {"": {"model": "rubymod:block/door_panel"}}})
    write(f"{I}/door_panel.json", {"model": {"type": "minecraft:model", "model": "rubymod:block/door_panel"}})

    # Lift Platform: checker plate on top, hazard stripes round the edge.
    write(f"{M}/lift_platform.json", {"parent": "minecraft:block/cube_bottom_top", "textures": {
        "top": t + "lift_platform_top", "bottom": "rubymod:block/security_steel", "side": t + "lift_platform_side"}})
    write(f"{S}/lift_platform.json", {"variants": {"": {"model": "rubymod:block/lift_platform"}}})
    write(f"{I}/lift_platform.json", {"model": {"type": "minecraft:model", "model": "rubymod:block/lift_platform"}})

    # Redstone Receiver: its lamp lights up when it's on.
    for on in (False, True):
        sfx = "_on" if on else ""
        side = t + "redstone_receiver_side" + sfx
        write(f"{M}/redstone_receiver{sfx}.json", cube({"north": side, "south": side, "east": side, "west": side,
                                                        "up": t + "redstone_receiver_top" + sfx, "down": "rubymod:block/security_steel"}, side))
    write(f"{S}/redstone_receiver.json", {"variants": {"powered=false": {"model": "rubymod:block/redstone_receiver"},
                                                       "powered=true": {"model": "rubymod:block/redstone_receiver_on"}}})
    write(f"{I}/redstone_receiver.json", {"model": {"type": "minecraft:model", "model": "rubymod:block/redstone_receiver"}})

    # Remote Control: a flat item.
    write(f"{ROOT}/models/item/remote_control.json", {"parent": "minecraft:item/handheld", "textures": {"layer0": "rubymod:item/remote_control"}})
    write(f"{I}/remote_control.json", {"model": {"type": "minecraft:model", "model": "rubymod:item/remote_control"}})

    for name in ("door_panel", "lift_platform", "redstone_receiver"):
        loot(name)
    tag = f"{DATA}/minecraft/tags/block/mineable/pickaxe.json"
    tags = json.load(open(tag))
    for name in ("door_panel", "lift_platform", "redstone_receiver"):
        if f"rubymod:{name}" not in tags["values"]:
            tags["values"].append(f"rubymod:{name}")
    write(tag, tags)

    lang_path = f"{ROOT}/lang/en_us.json"
    lang = json.load(open(lang_path, encoding="utf-8"))
    lang.update({
        "block.rubymod.door_panel": "Door Panel",
        "block.rubymod.door_panel.desc": "Build a wall of them for a hangar door, or lay them in a roof for a hatch: all the panels touching open together "
                                         "when one is powered, or with a Remote Control. Right-click with an empty hand: split open or roll up.",
        "block.rubymod.lift_platform": "Lift Platform",
        "block.rubymod.lift_platform.desc": "Lay a floor of them: they rise together (up to 16 blocks) with whatever's parked on them, and come back down. "
                                            "A button beside it, redstone or a Remote Control sends it. Right-click with an empty hand: how high.",
        "block.rubymod.redstone_receiver": "Redstone Receiver",
        "block.rubymod.redstone_receiver.desc": "A lever your Remote Control switches from afar: put it beside a Ruby Piston, lamps or any redstone.",
        "item.rubymod.remote_control": "Remote Control",
        "item.rubymod.remote_control.desc": "Four buttons for your Door Panels, Lift Platforms and Redstone Receivers. Crouch + right-click one to link it.",
    })
    with open(lang_path, "w", encoding="utf-8", newline="\n") as f:
        json.dump(lang, f, indent="\t", ensure_ascii=False)
        f.write("\n")


if __name__ == "__main__":
    os.chdir(os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
    import sys
    sys.path.insert(0, "tools")
    main()
