#!/usr/bin/env python3
"""Cut the faces of the bundled trainer skins into icons for Xaero's Minimap and World Map.

Xaero picks an entity's icon by the texture its renderer returns, and for a trainer whose skin is in
the client's resources that is the path of the skin (see NPCRendererMixin). So one definition file for
cobblemon:npc, mapping each skin to a sprite, is all it takes; without Xaero the files are ignored. A
trainer whose skin is not here keeps Xaero's dot and name.

Run it after adding or changing a skin. Needs Pillow.

Usage: python3 scripts/gen-minimap-icons.py            write the icons and the definition
       python3 scripts/gen-minimap-icons.py --check    only compare the files on disk with a fresh run
"""
import json
import sys
from pathlib import Path

from PIL import Image

ASSETS = Path(__file__).resolve().parent.parent / "common/src/main/resources/assets"
ICONS = ASSETS / "xaerominimap/entity/icon"
SPRITES = ICONS / "sprite/trainers"
DEFINITION = ICONS / "definition/cobblemon/npc.json"
NAMESPACES = ("cobblemon-trainers", "vantrainers")
CANVAS = 64  # what Xaero draws a sprite at
SCALE = 3  # 8 px of face to 24, the median size of the Pokemon icons players use
OUTLINE = (16, 16, 20, 255)


def icon(skin):
    """The face with the hat layer over it, outlined, in the middle of an empty canvas."""
    unit = skin.width // 64
    face = skin.crop((8 * unit, 8 * unit, 16 * unit, 16 * unit))
    face.putalpha(255)
    hat = skin.crop((40 * unit, 8 * unit, 48 * unit, 16 * unit))
    # A hat layer without a single clear pixel is an unused one painted solid; the game ignores it too.
    if hat.getchannel("A").getextrema()[0] < 255:
        face.alpha_composite(hat)
    size = 8 * SCALE
    face = face.resize((size, size), Image.NEAREST)
    image = Image.new("RGBA", (CANVAS, CANVAS), (0, 0, 0, 0))
    corner = (CANVAS - size) // 2
    image.paste(OUTLINE, (corner - 1, corner - 1, corner + size + 1, corner + size + 1))
    image.paste(face, (corner, corner))
    return image


def main():
    check = "--check" in sys.argv[1:]
    icons, variants = {}, {}
    for namespace in NAMESPACES:
        for path in sorted((ASSETS / namespace / "textures/trainers").glob("*.png")):
            if path.stem in icons:
                sys.exit(f"two skins are called {path.name}")
            icons[path.stem] = icon(Image.open(path).convert("RGBA"))
            variants[f"{namespace}:textures/trainers/{path.name}"] = f"normal_sprite:trainers/{path.name}"
    definition = json.dumps({"variants": variants}, indent=2) + "\n"

    if check:
        bad = [name for name, image in icons.items()
               if not (SPRITES / f"{name}.png").is_file()
               or Image.open(SPRITES / f"{name}.png").convert("RGBA").tobytes() != image.tobytes()]
        bad += sorted(p.stem for p in SPRITES.glob("*.png") if p.stem not in icons)
        if not DEFINITION.is_file() or DEFINITION.read_text() != definition:
            bad.append(DEFINITION.name)
        sys.exit(f"out of date: {', '.join(bad)}" if bad else 0)

    SPRITES.mkdir(parents=True, exist_ok=True)
    DEFINITION.parent.mkdir(parents=True, exist_ok=True)
    for old in SPRITES.glob("*.png"):
        if old.stem not in icons:
            old.unlink()
    for name, image in icons.items():
        image.save(SPRITES / f"{name}.png", optimize=True)
    DEFINITION.write_text(definition)
    print(f"{len(icons)} icons")


if __name__ == "__main__":
    main()
