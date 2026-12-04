#!/usr/bin/env python3
"""
Turns the Battle Factory sets that ship inside Cobblemon's Showdown bundle into team pools the
mod reads like any pack's: data/cobblemon-trainers/cobblemontrainers/pools/factory/<tier>.json.

Run it again after bumping cobblemon_version, then commit what it wrote. The pools are what
matter; this script is how they were made.

    python3 scripts/convert-factory-sets.py [path/to/cobblemon.jar]

Without an argument the jar is looked up in the Gradle cache from gradle.properties.

What it does to a Showdown factory set:
- the first option of every slot (moves, item, ability, nature) is kept;
- a held item Cobblemon does not register is replaced by the next option; a set left with
  none of its items is dropped, the item being what it was built around (a Memory, a shield);
- a form suffix (`Rotom-Wash`) becomes the `Aspects:` line the mod's parser reads, by
  following Cobblemon's own species and species-feature files - the parser cannot do that,
  see "Limites connues" in CLAUDE.md;
- a battle-only form (`Zamazenta-Crowned`) is written as its base species, since Showdown
  turns it into that form itself;
- a species Cobblemon does not implement, or a form nobody can name, drops the set and is
  reported.
No `Level:` line: the trainer's `battle.level` applies.
"""

import io
import json
import re
import sys
import unicodedata
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "common/src/main/resources/data/cobblemon-trainers/cobblemontrainers/pools/factory"

SOURCES = {
    "data/mods/gen8/factory-sets.json": {
        "Uber": "uber", "OU": "ou", "UU": "uu", "RU": "ru", "NU": "nu", "PU": "pu", "LC": "lc",
    },
    "data/mods/gen8/bss-factory-sets.json": None,  # one pool, "bss"
}

STAT_NAMES = {"hp": "HP", "atk": "Atk", "def": "Def", "spa": "SpA", "spd": "SpD", "spe": "Spe"}


def find_jar() -> Path:
    props = (ROOT / "gradle.properties").read_text()
    version = re.search(r"^cobblemon_version=(\S+)", props, re.M).group(1)
    cache = Path.home() / ".gradle/caches/modules-2/files-2.1/maven.modrinth/cobblemon" / version
    jars = [j for j in cache.glob("*/*.jar") if "sources" not in j.name]
    if not jars:
        sys.exit(f"No Cobblemon jar for {version} in {cache}: run ./gradlew build once, or pass the jar.")
    return jars[0]


def normalize(name: str) -> str:
    """Cobblemon's species/move naming: NFD, no marks, [a-z0-9] only."""
    decomposed = unicodedata.normalize("NFD", name.lower())
    return re.sub(r"[^a-z0-9]", "", "".join(c for c in decomposed if not unicodedata.combining(c)))


def item_path(name: str) -> str:
    """ShowdownTeamParser.normalizeItemPath, transcribed."""
    decomposed = unicodedata.normalize("NFD", name.strip().lower())
    plain = "".join(c for c in decomposed if not unicodedata.combining(c))
    plain = re.sub(r"['’.]", "", plain)
    return re.sub(r"[^a-z0-9]+", "_", plain).strip("_")


class Cobblemon:
    def __init__(self, jar: zipfile.ZipFile):
        self.species = {}
        self.features = []
        for name in jar.namelist():
            if re.match(r"data/cobblemon/species/[^/]+/[^/]+\.json$", name):
                data = json.loads(jar.read(name))
                self.species[Path(name).stem] = data
            elif re.match(r"data/cobblemon/species_features/[^/]+\.json$", name):
                self.features.append(json.loads(jar.read(name)))
        # Every item model, block items included: the lang file files Big Root as a block.
        self.items = {Path(n).stem for n in jar.namelist()
                      if re.match(r"assets/cobblemon/models/item/[^/]+\.json$", n)}

    def property_for(self, aspect: str) -> str | None:
        """The `Aspects:` word that makes Cobblemon produce [aspect], or None."""
        for feature in self.features:
            if not feature.get("isAspect"):
                continue
            keys = feature.get("keys", [])
            if feature.get("type") == "flag" and aspect in keys:
                return aspect
            if feature.get("type") == "choice":
                fmt = feature.get("aspectFormat", "{{choice}}")
                for choice in feature.get("choices", []):
                    if fmt.replace("{{choice}}", choice) == aspect:
                        return f"{keys[0]}={choice}"
        return None

    def resolve_species(self, showdown: str):
        """(species id, aspect words) or raises ValueError."""
        whole = normalize(showdown)
        if whole in self.species:
            return whole, []
        parts = showdown.split("-")
        for cut in range(len(parts) - 1, 0, -1):
            base = normalize("-".join(parts[:cut]))
            if base not in self.species:
                continue
            form_name = "-".join(parts[cut:])
            forms = self.species[base].get("forms", [])
            form = next((f for f in forms if f["name"].lower() == form_name.lower()), None)
            if form is None:
                raise ValueError(f"no form '{form_name}' on {base}")
            if form.get("battleOnly"):
                return base, []
            words = []
            for aspect in form.get("aspects", []):
                word = self.property_for(aspect)
                if word is None:
                    raise ValueError(f"no species feature produces aspect '{aspect}' ({showdown})")
                words.append(word)
            return base, words
        raise ValueError(f"unknown species {showdown}")

    def item(self, options):
        for option in options:
            if item_path(option) in self.items:
                return option
        return None


def first(value):
    return value[0] if isinstance(value, list) else value


def stats_line(label, stats):
    parts = [f"{v} {STAT_NAMES[k]}" for k, v in stats.items() if k in STAT_NAMES]
    return f"{label}: {' / '.join(parts)}" if parts else None


def convert(cobblemon: Cobblemon, s: dict, report: list) -> str | None:
    try:
        species, aspects = cobblemon.resolve_species(s["species"])
    except ValueError as e:
        report.append(f"dropped {s['species']}: {e}")
        return None
    if not cobblemon.species[species].get("implemented", True):
        report.append(f"dropped {s['species']}: not implemented in Cobblemon")
        return None

    item_options = s.get("item") or []
    if not isinstance(item_options, list):
        item_options = [item_options]
    item_options = [i for i in item_options if i]
    item = cobblemon.item(item_options)
    if item_options and item is None:
        # A Memory, a Rusted Shield, an orb: the item is what the set is built around, so the
        # set without it is not the set any more.
        report.append(f"dropped {s['species']}: no held item Cobblemon knows among {item_options}")
        return None

    name = cobblemon.species[species].get("name", s["species"])
    lines = [f"{name} @ {item}" if item else name]
    if aspects:
        lines.append(f"Aspects: {', '.join(aspects)}")
    if s.get("ability"):
        lines.append(f"Ability: {first(s['ability'])}")
    for label, key in (("EVs", "evs"), ("IVs", "ivs")):
        if s.get(key):
            line = stats_line(label, s[key])
            if line:
                lines.append(line)
    if s.get("nature"):
        lines.append(f"{first(s['nature'])} Nature")
    for slot in s.get("moves", []):
        lines.append(f"- {first(slot)}")
    return "\n".join(lines)


def write_pool(name: str, sets: list):
    OUT.mkdir(parents=True, exist_ok=True)
    path = OUT / f"{name}.json"
    path.write_text(json.dumps({"sets": sets}, indent=2, ensure_ascii=False) + "\n")
    print(f"{path.relative_to(ROOT)}: {len(sets)} sets")


def main():
    jar_path = Path(sys.argv[1]) if len(sys.argv) > 1 else find_jar()
    with zipfile.ZipFile(jar_path) as jar:
        cobblemon = Cobblemon(jar)
        showdown = zipfile.ZipFile(io.BytesIO(jar.read("data/cobblemon/showdown.zip")))

    report = []
    for source, tiers in SOURCES.items():
        data = json.loads(showdown.read(source))
        if tiers is None:
            groups = {"bss": data}
        else:
            groups = {tiers[t]: data[t] for t in tiers if t in data}
        for pool, by_species in groups.items():
            sets = []
            for entry in by_species.values():
                for s in entry["sets"]:
                    text = convert(cobblemon, s, report)
                    if text and text not in sets:
                        sets.append(text)
            write_pool(pool, sets)

    for line in sorted(set(report)):
        print("  " + line)


if __name__ == "__main__":
    main()
