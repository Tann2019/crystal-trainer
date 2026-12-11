# CrystalTrainer

Turns a spare [Paper](https://papermc.io) server into a crystal and respawn-anchor PvP practice ground.

> [!WARNING]
> Only use this on a server that's just for practice. It replaces every player's inventory when they join and respawn, sends them to spawn, shrinks the world border and changes game rules. It stays off until you set `practice-server: true` in its config.

[![Comparing how much a crystal, an anchor and a sword hurt with three armor builds](docs/film.gif)](https://tann2019.github.io/crystal-trainer/)

**[Try the interactive guide](https://tann2019.github.io/crystal-trainer/)**, with a damage calculator and the default kits.

## Install

1. Download the jar from [Releases](https://github.com/Tann2019/crystal-trainer/releases/latest).
2. Put it in your practice server's `plugins` folder and start the server once. It writes its config and stays off.
3. Set `practice-server: true` in `plugins/CrystalTrainer/config.yml` and restart.

It needs Paper 26.3 and Java 25. Players don't install anything.

## What's in it

- **Kits:** five to start with (crystal, anchor, SMP, sword and mace), handed out on join and respawn. Save your own layout, or build whole kits in the editor.
- **Armor builds:** full Protection, Blast Protection leggings only, or full Blast Protection, so you can feel the difference.
- **Ways to fight:** a 1v1 queue, duels, and party or everyone-online battles, all at random spots in the open world.
- **Training dummies** with endless totems that show your damage, combo and pops.
- **Kill credit** for crystals and anchors, totem pop counts, streaks, a leaderboard, and a shop for restocking mid-fight.

## Commands

| Command | What it does |
| --- | --- |
| `/practice` | Lists every command |
| `/kits`, `/kit <name>` | Pick a kit. `/kit save`, `reset`, `create`, `edit` and `delete` manage your own |
| `/build prot`, `blastlegs` or `blast` | Pick your armor build |
| `/queue [kit]`, `/duel <player> [kit]` | 1v1s |
| `/party invite <player>`, `/battle [all] [kit] [teams]` | Group fights |
| `/dummy [build]` | Puts up a training dummy |
| `/shop`, `/bal` | Restock and check your money |
| `/rtp`, `/spawn`, `/autokit` | Random teleport, back to spawn, kit on respawn on or off |
| `/stats [player]`, `/top` | Kills, pops and streaks |
| `/buildspawn` | Admins: builds a floating spawn island |
| `/eco give` or `set <player> <amount>` | Admins: changes someone's money |

Permissions: `crystaltrainer.admin` and `crystaltrainer.eco` (ops), `crystaltrainer.battle.all` (everyone; take it away to stop players pulling the whole server into a battle).

## Settings

`plugins/CrystalTrainer/config.yml` has the kits, shop prices, world border, spawn size, timers and how far the kit editor lets enchantments go. Restart to apply. Stats, money and custom kits are in `data.yml` next to it.

## Build it yourself

With JDK 25:

```sh
./gradlew build
```

The jar ends up in `build/libs`.

## Credits

Not an official Minecraft product. Not approved by or associated with Mojang or Microsoft.

[MIT licence](LICENSE)
