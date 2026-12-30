# Cobblemon Trainers – Pokeland fork

**English** · [Česky](#česky)

This is the [Pokeland](https://github.com/Pokeland-cz) fork of
[matheo-1712/cobblemon-trainers](https://github.com/matheo-1712/cobblemon-trainers), a Fabric and NeoForge
mod for Minecraft 1.21.1 and Cobblemon 1.8 that adds configurable Pokémon trainers.

The fork is based on upstream release **1.1.3** (tag `v1.1.3`, 30 October 2026) and adds only the changes
listed below.
For the mod itself (datapack format, commands, Battle Phone), see the
[upstream repository](https://github.com/matheo-1712/cobblemon-trainers) and the `docs/` folder.

## Changes from 1.1.3

### A trainer who is already battling can't be challenged

**Problem:** Version 1.1.3 doesn't check whether a trainer is already in a battle, and Cobblemon doesn't
either. A second player could right-click a trainer that was already fighting, usually one called with the
Battle Phone, and start their own battle. Both battles then used the trainer's single party, and the first
player's battle broke and ended.

**Fix:** `TrainerBattleInteraction.isBusy` checks whether the trainer is busy with someone else. A trainer is
busy if one of their battles is still open in `BattleRegistry`, or if another player's versus screen is
counting down to a battle with them. The check runs:

- when the dialogue opens: the player sees *"{trainer} is already battling someone else"* instead of the
  greeting;
- again in `startBattle`;
- once more just before a battle opens at the end of a versus screen.

A player who is in a battle themselves still gets Cobblemon's own error, as before.

### A called trainer battles only the player who called them

A trainer summoned with the Battle Phone can only be challenged by the player who called them. Anyone
else sees *"{trainer} came at another player's call. Only the player who called them can challenge
them."* in the dialogue. Trainers placed by a command or a spawner block can still be challenged by
anyone. The check runs in the same three places as the one above (`TrainerBattleInteraction.takenRefusal`).

### A called trainer arrives where the player can see them

A trainer called with the Battle Phone used to turn up 10 to 20 blocks away in a random direction,
often behind the player or a tree, and the player had to look for them. They now arrive **in front
of the player**, 6 to 12 blocks away, and only on a spot the player has a clear line of sight to.
If there is no room in front, the rest of the front half and then all around the player are tried,
still in sight; only when nothing in sight works within 20 blocks does the old search take over.
The trainer also glows for 10 seconds after arriving. Details are in `docs/SPAWNING.md`.

### VanTrainers is built in

The former **VanTrainers** add-on is now part of the mod. **Remove `vantrainers-*.jar`** from the server
and the client: with both installed, the rules would be applied twice.

A trainer file can contain a `vantrainers` block. It keeps the add-on's name, so existing datapacks load
without any changes:

```json
"vantrainers": { "maxLevel": 60, "message": "...", "healPlayer": "after" }
"vantrainers": { "allowedLabels": ["gen1"], "bannedLabels": ["legendary", "mythical"], "healPlayer": "before" }
```

| Field | Default | Meaning |
|---|---|---|
| `maxLevel` | none | The trainer refuses a player with any party Pokémon above this level (a whole number, at least 1) |
| `message` | built-in text | Custom first line of the refusal. A translation key or plain text; `%s` is replaced by the level cap |
| `healPlayer` | `none` | Heals the player's party `before` the battle, `after` it, `both`, or `none` |
| `allowedLabels` | none | Only Pokémon with at least one of these Cobblemon labels may take part, e.g. `["gen1"]`. New in the fork |
| `bannedLabels` | none | Pokémon with any of these labels may not take part, even if `allowedLabels` lets them in. New in the fork |
| `labelMessage` | built-in text | Custom first line of the label refusal; `%1$s` is replaced by the allowed labels, `%2$s` by the banned ones |

How it behaves:

- **Level cap:** instead of the greeting, the dialogue shows the refusal and lists the Pokémon over the
  cap. If such a battle starts some other way, it is cancelled with *"Your party has a Pokémon above
  level X."*
- **Allowed labels:** works like the level cap, but checks the Pokémon's labels
  (`CobblemonPokemonLabels`: `gen1` to `gen9`, `legendary`, `mythical`, `ultra_beast`, `paradox`, `baby`, `fossil`, ...). A Pokémon
  passes `allowedLabels` if it has **at least one** of the listed labels, so `["gen1", "gen2"]` allows
  Kanto and Johto. A Pokémon with **any** label from `bannedLabels` is refused, and the ban wins: with
  `allowedLabels: ["gen1"]` and `bannedLabels: ["legendary", "mythical"]`, Mewtwo and Mew are refused.
  Each of the two fields also works on its own.
  Labels come from the Pokémon's form, so a regional form is judged by its own labels: an Alolan Raichu
  is not `gen1`. The two rules can be combined, and the dialogue then lists both.
- **`before`:** the party is healed when the battle starts, so the trainer doesn't refuse a party with
  fainted Pokémon. A party over the level cap or outside the allowed labels isn't healed.
- **`after`:** the party is healed when the battle ends, whether it was won, lost or stopped.

The skins `vantrainers:textures/trainers/<name>.png` of all 24 gym leaders of Kanto (Brock to Giovanni),
Johto (Falkner to Clair) and Hoenn (Roxanne to Wallace) are included in the jar.
So are the skins of the 18 characters from the Pokeland quests: `grunt_rip`, `grunt_vex`, `sable`, `kuryr_milo`,
`hana`, `petra`, `mia`, `ben`, `tara`, `kral_magikarpu`, `zastankyne_mladych` and `vez_1` to `vez_7`. Seven of them have
slim arms and need `"model": "slim"` in the trainer file: `grunt_vex`, `sable`, `hana`, `petra`, `mia`, `tara` and
`zastankyne_mladych`.

Since `1.1.3+pokeland.3` the jar also has the 8 gym leaders of Sinnoh (`roark`, `gardenia`, `maylene`, `crasher_wake`, `fantina`, `byron`,
`candice`, `volkner`), the 8 of Unova (`cilan`, `lenora`, `burgh`, `elesa`, `clay`, `skyla`, `brycen`, `drayden`),
the 8 of Kalos (`viola`, `grant`, `korrina`, `ramos`, `clemont`, `valerie`, `olympia`, `wulfric`), 8 captains and
kahunas of Alola (`ilima`, `hala`, `kiawe`, `olivia`, `acerola`, `nanu`, `mina`, `hapu`), 8 gym leaders of Galar
(`milo`, `nessa`, `kabu`, `bea`, `opal`, `melony`, `piers`, `raihan`) and 8 original Pokeland characters for Paldea
(`zora`, `habr`, `jiskra`, `racek`, `benes`, `morana`, `stela`, `severin`).
Of these, `gardenia`, `maylene`, `fantina`,
`candice`, `lenora`, `elesa`, `skyla`, `viola`, `korrina`, `valerie`, `olympia`, `olivia`,
`acerola`, `mina`, `hapu`, `nessa`, `bea`, `opal`, `melony`, `zora`, `jiskra`, `morana` and `stela` need `"model": "slim"`.

### Backported from upstream

Taken from the upstream releases 2.0.0 to 2.2.1, without the rest of those versions (leagues,
automatic levels, the Battle Phone split into its own mod):

- **Mega Evolution reset:** a trainer who won a battle kept their Pokémon's battle form (a Mega
  Evolution) and started the next battle already Mega Evolved, unable to Mega Evolve again. The
  team's forms are now restored after every battle. A trainer already stuck in a Mega form is
  fixed by respawning it (the **Respawn** button of its spawner block).
- **`entity` block:** `invulnerable: true` keeps players, mobs and the world from hurting the
  trainer, `pushable: false` keeps entities from shoving it. With `invulnerable`, the trainer can
  answer a player's blow with `messages.hit`.
- **Command rewards:** a reward can be `"command": "..."` instead of an item, run as the winner
  (`{player}` is replaced by their name).
- **`messages.alreadyDefeated`:** the trainer's own line for a player who has already beaten them
  and may not have a rematch.

The fields are described in `docs/DATAPACK.md`. Also fixes the missing translation of the example
trainer Mr. Azertor's `locked` line.

### Other changes

- **Czech by default** (since `1.1.3+pokeland.4`): the built jar carries the Czech texts in `en_us.json` as well,
  so the mod is Czech for players who run the game in English. The source `en_us.json` stays English, and
  `./gradlew :fabric:build -Pdefault_language=en_us` builds an English jar (`default_language` in `gradle.properties`).
- The Battle Phone shows a name instead of a datapack's namespace when the language file has the key
  `cobblemon-trainers.datapack.<namespace>`, and the label refusals do the same for `cobblemon-trainers.label.<label>`
  (`gen1` to `gen9`, `legendary`, `mythical`, `ultra_beast` and `paradox` are included).
- **Trainer faces in Xaero's Minimap and World Map** (since `1.1.3+pokeland.5`): the jar carries an icon for every
  bundled skin, so the map shows a face instead of a yellow dot with a name. Only the client needs it. After adding or
  changing a skin, run `python3 scripts/gen-minimap-icons.py` (Pillow); `--check` compares the files.
- The version is `1.1.3+pokeland.5`, so the jar can be told apart from the official release.
- New translation keys `chat.trainer_busy`, `chat.called_by_other`, `chat.level_cap`, `chat.level_cap.pokemon`,
  `chat.level_cap.battle`, `chat.allowed_labels`, `chat.allowed_labels.pokemon`,
  `chat.allowed_labels.battle`, `chat.banned_labels`, `chat.banned_labels.pokemon` and
  `chat.banned_labels.battle` (prefix `cobblemon-trainers.`) in `en_us` and `fr_fr`, plus a new `cs_cz` file
  with a complete Czech translation of the mod (informal address).

## Building

Requires JDK 21.

```bash
./gradlew :fabric:build
```

The jar is written to `fabric/build/libs/cobblemon-trainers-1.1.3+pokeland.5.jar`. The mod is needed on both
the server and the client.

## License

CC0-1.0, the same as upstream. All credit for the mod goes to its author, matheo1712.

---

## Česky

Tohle je fork projektu [matheo-1712/cobblemon-trainers](https://github.com/matheo-1712/cobblemon-trainers)
pro server [Pokeland](https://github.com/Pokeland-cz). Jde o mód pro Fabric a NeoForge (Minecraft 1.21.1,
Cobblemon 1.8), který přidává nastavitelné Pokémon trenéry.

Fork vychází z verze **1.1.3** (tag `v1.1.3`, 30. 10. 2026) a přidává jen změny popsané níže. Informace
o samotném módu (formát datapacku, příkazy, Battle Phone) najdeš
v [původním repozitáři](https://github.com/matheo-1712/cobblemon-trainers) a ve složce `docs/`.

## Změny oproti 1.1.3

### Trenéra, který už bojuje, nejde vyzvat

**Problém:** Verze 1.1.3 nekontroluje, jestli trenér už s někým bojuje, a Cobblemon to nekontroluje taky.
Druhý hráč proto mohl kliknout na trenéra, který zrovna bojoval (typicky na trenéra přivolaného přes Battle
Phone), a začít s ním vlastní bitvu. Obě bitvy pak používaly stejný tým trenéra a bitva prvního hráče se
rozbila a skončila.

**Oprava:** `TrainerBattleInteraction.isBusy` kontroluje, jestli je trenér zaneprázdněný někým jiným. To
znamená, že má v `BattleRegistry` ještě otevřenou bitvu, nebo že jinému hráči běží úvodní obrazovka (versus
screen) bitvy s ním. Kontrola proběhne:

- při otevření dialogu: hráč místo pozdravu uvidí hlášku *„{trenér} is already battling someone else"*;
- znovu ve `startBattle`;
- ještě jednou těsně před začátkem bitvy, když skončí úvodní obrazovka.

Hráč, který je sám v bitvě, dostane jako dřív chybovou hlášku Cobblemonu.

### Přivolaný trenér bojuje jen s tím, kdo ho zavolal

Trenéra přivolaného přes Battle Phone může vyzvat jen hráč, který ho zavolal. Ostatní uvidí v dialogu
hlášku *„{trenér} je tu na zavolání jiného hráče. Vyzvat ho může jen ten, kdo ho zavolal."* Trenéry
umístěné příkazem nebo spawnerem dál může vyzvat kdokoli. Kontrola probíhá na stejných třech místech jako
ta předchozí (`TrainerBattleInteraction.takenRefusal`).

### Přivolaný trenér se objeví tam, kde ho hráč vidí

Trenér přivolaný přes Battle Phone se dřív objevil 10 až 20 bloků daleko v náhodném směru, často
za zády hráče nebo za stromem, a hráč ho musel hledat. Teď se objeví **před hráčem**, 6 až 12 bloků
daleko, a jen na místě, na které hráč přímo vidí. Když před hráčem není místo, zkusí se zbytek
přední poloviny a pak celé okolí, pořád jen na viditelných místech; teprve když do 20 bloků nic
viditelného není, nastoupí původní hledání. Trenér navíc po příchodu 10 sekund svítí. Podrobnosti
jsou v `docs/SPAWNING.md`.

### VanTrainers je součástí módu

Bývalý doplněk **VanTrainers** je teď přímo v módu. **Odstraň `vantrainers-*.jar`** ze serveru
i z klienta: kdyby byly nainstalované oba, pravidla by se uplatnila dvakrát.

Soubor trenéra může obsahovat blok `vantrainers`. Má stejný název jako dřív, takže stávající datapacky se
načtou beze změn:

```json
"vantrainers": { "maxLevel": 60, "message": "...", "healPlayer": "after" }
"vantrainers": { "allowedLabels": ["gen1"], "bannedLabels": ["legendary", "mythical"], "healPlayer": "before" }
```

| Pole | Výchozí | Význam |
|---|---|---|
| `maxLevel` | žádný | Trenér odmítne hráče, který má v týmu Pokémona nad tímto levelem (celé číslo, aspoň 1) |
| `message` | vestavěný text | Vlastní první řádek odmítnutí. Překladový klíč nebo prostý text; `%s` se nahradí limitem levelu |
| `healPlayer` | `none` | Vyléčí hráčův tým před bitvou (`before`), po ní (`after`), obojí (`both`), nebo nic (`none`) |
| `allowedLabels` | žádné | Bojovat smí jen Pokémoni, kteří mají aspoň jeden z těchto labelů Cobblemonu, např. `["gen1"]`. Novinka forku |
| `bannedLabels` | žádné | Pokémoni s kterýmkoli z těchto labelů bojovat nesmí, i když je `allowedLabels` pouští. Novinka forku |
| `labelMessage` | vestavěný text | Vlastní první řádek odmítnutí kvůli labelům; `%1$s` se nahradí povolenými labely, `%2$s` zakázanými |

Jak se to chová:

- **Limit levelu:** dialog místo pozdravu ukáže odmítnutí a vypíše Pokémony nad limitem. Pokud by taková
  bitva začala jinou cestou, zruší se s hláškou *„Tvůj tým obsahuje Pokémona nad levelem X."*
- **Povolené labely:** funguje jako limit levelu, ale kontroluje labely Pokémona
  (`CobblemonPokemonLabels`: `gen1` až `gen9`, `legendary`, `mythical`, `ultra_beast`, `paradox`, `baby`, `fossil`, ...).
  Pokémon projde přes `allowedLabels`, pokud má **aspoň jeden** z uvedených labelů, takže
  `["gen1", "gen2"]` povolí Kanto i Johto. Pokémon s **kterýmkoli** labelem z `bannedLabels` je odmítnut
  a zákaz má přednost: s `allowedLabels: ["gen1"]` a `bannedLabels: ["legendary", "mythical"]` neprojde
  Mewtwo ani Mew. Každé z obou polí funguje i samostatně. Labely se berou z formy Pokémona, takže regionální forma se posuzuje podle svých labelů:
  alolský Raichu není `gen1`. Obě pravidla jde kombinovat a dialog pak vypíše obojí.
- **`before`:** tým se vyléčí na začátku bitvy, takže trenér neodmítne hráče s omdlelými Pokémony. Tým
  nad limitem levelu nebo s nepovoleným Pokémonem se nevyléčí.
- **`after`:** tým se vyléčí po skončení bitvy, ať hráč vyhrál, prohrál, nebo byla bitva zastavena.

Skiny `vantrainers:textures/trainers/<jméno>.png` všech 24 vedoucích gymů z Kanta (Brock až Giovanni),
Johta (Falkner až Clair) a Hoennu (Roxanne až Wallace) jsou přibalené v jaru. Od verze `1.1.3+pokeland.3`
tam je i po 8 skinech pro Sinnoh, Unovu, Kalos, Alolu, Galar a Paldeu.

### Převzato z upstreamu

Převzato z upstreamových verzí 2.0.0 až 2.2.1, bez zbytku těch verzí (ligy, automatický level,
Battle Phone jako samostatný mód):

- **Návrat mega formy:** trenér, který vyhrál, si nechal bojovou formu Pokémona (mega evoluci)
  a do další bitvy šel už jako mega, takže znovu mega-evolvovat nemohl. Formy týmu se teď po každé
  bitvě vrátí. Trenéra, který už v mega formě uvízl, spraví respawn (tlačítko **Respawnout** na jeho
  bloku).
- **Blok `entity`:** `invulnerable: true` znamená, že trenéra nezraní hráči, moby ani svět,
  `pushable: false`, že ho entity nestrkají. Nezranitelný trenér může na úder hráče odpovědět
  hláškou `messages.hit`.
- **Odměny v podobě příkazu:** odměna může být místo předmětu `"command": "..."`, spuštěná za
  vítěze (`{player}` se nahradí jeho jménem).
- **`messages.alreadyDefeated`:** vlastní hláška trenéra pro hráče, který ho už porazil a nemá
  nárok na odvetu.

Pole jsou popsaná v `docs/DATAPACK.md`. Opravuje i chybějící překlad hlášky `locked` ukázkového
trenéra Mr. Azertora.

### Další změny

- **Čeština jako výchozí jazyk** (od `1.1.3+pokeland.4`): sestavený jar má české texty i v `en_us.json`, takže je
  mód česky i pro hráče, kteří mají hru v angličtině. Zdrojový `en_us.json` zůstává anglický a anglický jar
  sestaví `./gradlew :fabric:build -Pdefault_language=en_us` (`default_language` v `gradle.properties`).
- Battle Phone ukáže místo namespace datapacku jméno, pokud je v jazykovém souboru klíč
  `cobblemon-trainers.datapack.<namespace>`. Stejně fungují labely v odmítnutí týmu, klíč
  `cobblemon-trainers.label.<label>` (přibalené jsou `gen1` až `gen9`, `legendary`, `mythical`, `ultra_beast` a `paradox`).
- **Obličeje trenérů v Xaero's Minimap a World Map** (od `1.1.3+pokeland.5`): jar má ikonu pro každý přibalený skin,
  takže mapa ukáže místo žluté tečky se jménem obličej. Stačí mít novou verzi na klientovi. Po přidání nebo změně skinu
  spustit `python3 scripts/gen-minimap-icons.py` (Pillow), `--check` soubory porovná.
- Verze je `1.1.3+pokeland.5`, aby šel jar rozeznat od oficiálního vydání.
- Nové překladové klíče `chat.trainer_busy`, `chat.called_by_other`, `chat.level_cap`, `chat.level_cap.pokemon`,
  `chat.level_cap.battle`, `chat.allowed_labels`, `chat.allowed_labels.pokemon`,
  `chat.allowed_labels.battle`, `chat.banned_labels`, `chat.banned_labels.pokemon`
  a `chat.banned_labels.battle` (s prefixem `cobblemon-trainers.`) v `en_us` a `fr_fr` a nový soubor `cs_cz`
  s kompletním českým překladem módu (v tykání).

## Sestavení

Potřebuješ JDK 21.

```bash
./gradlew :fabric:build
```

Jar se vytvoří v `fabric/build/libs/cobblemon-trainers-1.1.3+pokeland.5.jar`. Mód musí být nainstalovaný na
serveru i na klientovi.

## Licence

CC0-1.0, stejně jako originál. Veškeré zásluhy za mód patří jeho autorovi, matheo1712.
