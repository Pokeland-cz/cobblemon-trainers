# Cobblemon Trainers – Pokeland fork

**English** · [Česky](#česky)

This is the [Pokeland](https://github.com/Pokeland-cz) fork of
[matheo-1712/cobblemon-trainers](https://github.com/matheo-1712/cobblemon-trainers), a Fabric and NeoForge
mod for Minecraft 1.21.1 and Cobblemon 1.8 that adds configurable Pokémon trainers.

The fork is based on upstream release **1.1.3** (tag `v1.1.3`, 30 October 2026) and adds only the fixes
listed below. For the mod itself (datapack format, commands, Battle Phone), see the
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

The signatures of `refusal`, `partyRefusal` and `startBattle` haven't changed, so mods that hook into them
with mixins keep working.

### Other changes

- The version is `1.1.3+pokeland.1`, so the jar can be told apart from the official release.
- New translation key `cobblemon-trainers.chat.trainer_busy` (`en_us`, `fr_fr`).

## Building

Requires JDK 21.

```bash
./gradlew :fabric:build
```

The jar is written to `fabric/build/libs/cobblemon-trainers-1.1.3+pokeland.1.jar`. The mod is needed on both
the server and the client.

## License

CC0-1.0, the same as upstream. All credit for the mod goes to its author, matheo1712.

---

## Česky

Tohle je fork projektu [matheo-1712/cobblemon-trainers](https://github.com/matheo-1712/cobblemon-trainers)
pro server [Pokeland](https://github.com/Pokeland-cz). Jde o mód pro Fabric a NeoForge (Minecraft 1.21.1,
Cobblemon 1.8), který přidává nastavitelné Pokémon trenéry.

Fork vychází z verze **1.1.3** (tag `v1.1.3`, 30. 10. 2026) a přidává jen opravy popsané níže. Informace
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

Signatury metod `refusal`, `partyRefusal` a `startBattle` se nezměnily, takže módy, které se do nich
napojují mixiny, fungují dál.

### Další změny

- Verze je `1.1.3+pokeland.1`, aby šel jar rozeznat od oficiálního vydání.
- Nový překladový klíč `cobblemon-trainers.chat.trainer_busy` (`en_us`, `fr_fr`).

## Sestavení

Potřebuješ JDK 21.

```bash
./gradlew :fabric:build
```

Jar se vytvoří v `fabric/build/libs/cobblemon-trainers-1.1.3+pokeland.1.jar`. Mód musí být nainstalovaný na
serveru i na klientovi.

## Licence

CC0-1.0, stejně jako originál. Veškeré zásluhy za mód patří jeho autorovi, matheo1712.
