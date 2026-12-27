# RoyalRegen

Blocks in defined zones can be harvested and come back on a timer.

Built for hub farms — a map full of crops that players should be able to work but not dismantle — though
nothing about it is farming-specific. A zone is a cuboid and a list of blocks, so the same thing serves a
mine, a quarry, or a resource island.

Part of the Royal plugin suite, but standalone: no dependencies, no shared data.

---

## How it works with a protected world

Most maps like this run with a protection plugin denying build outright, which stops harvesting as well
as griefing. Inside a zone RoyalRegen takes over: it allows exactly the blocks you list and denies
everything else itself — breaking, placing, buckets, armour stands, item frames, trampling.

The block list *is* the permission. A player can break the wheat and nothing else, including the fence
beside it.

There are two ways to run it alongside a protection plugin, chosen by `override-protection`:

- **`false` (default):** open your protection for each zone's area (for example a WorldGuard region
  allowing `block-break`) and let RoyalRegen do the denying there. Harvests are never cancelled, so every
  plugin sees them, and anything another plugin cancels stays cancelled.
- **`true`:** leave protection denying everywhere. RoyalRegen un-cancels a break of a listed block after
  protection cancels it. It can't tell which plugin cancelled, so players can also break listed blocks
  that other plugins protect, such as island crops, claims and minion fields. A break an anti-cheat
  cancelled goes through as well, some jobs/skills setups may miss harvests (they skip cancelled breaks),
  and the protection plugin may still show its "can't break" message. This only applies to zones with
  `min` and `max`: whole-world zones ignore it, and RoyalRegen logs a warning naming each one on start-up
  and reload.

When a listed block is broken:

1. The break goes through as a normal break, so jobs, skills, collections and quests all see it
2. Vanilla drops are given, or your own `drops:` list. Both reach telekinesis and drop multipliers
3. Crops reset to a bare stem; other blocks become air. A cane, cactus or bamboo cut low has the whole
   stack above it recorded too
4. The original block is restored after `regen-seconds`, or another one from its [mix](#mines-that-change)

---

## Configuration

The shipped config contains two examples — a farm and a mine — both **disabled**, because a cuboid only
means something on the map it was measured on. Read your own corners off the F3 screen (or a WorldEdit
selection), set them, then enable the zone.

```yaml
zones:
  village-fields:
    enabled: true
    world: hub
    display-name: "&aVillage Fields"

    # Opposite corners, inclusive. Order does not matter — they are sorted on load.
    # Leave both out and the zone covers the whole world.
    min: {x: 0,   y: 60,  z: 0}
    max: {x: 100, y: 120, z: 100}

    regen-seconds: 45

    blocks:
      minecraft:wheat: {}
      minecraft:carrots: {}
      minecraft:sugar_cane:
        regen-seconds: 90
```

Block names work with or without the `minecraft:` namespace. Per-block options:

| Option | Meaning |
|---|---|
| `require-mature` | Refuse a crop that hasn't finished growing. On by default for crops, off for everything else — sugar cane, cactus and bamboo have an age, but it isn't ripeness. |
| `regen-seconds` | This block's own timer instead of the zone's. Decimals are fine. |
| `drops` | Your own drops, with chances, amounts, EcoItems, commands and XP. See [Drops](#drops). |
| `require` | A tool, permission or level players need. See [Requirements](#requirements). |
| `require-leaves` | Logs: refuse one that isn't part of a living tree, so trees are harvestable and a wall of the same log isn't. |
| `fell` | Logs: breaking one brings the connected tree down, a few logs per tick, within the zone. Needs `royalregen.fell` (configurable under `felling:`). |
| `placeholder` | What stands in the block's place until it comes back, e.g. `bedrock` in a mine. Can also be set once per zone; `none` turns it off for one block. Crops ignore it and regrow from a seedling. The placeholder can't be broken. |
| `brush` | Suspicious sand and gravel: what a finished brush pays out — see [Archaeology](#archaeology). |

Each zone can also announce itself when a player walks, rides or teleports in — a title on the first
visit, the display name after that. Set `discovery.enabled: false` to turn that off. A zone without its own
`display-name`, `discovery.title` or `discovery.subtitle` uses `zone-defaults` in `messages.yml`. What players have discovered is kept in a local file or in MySQL, see
[Storage](#storage).

Zone-level options besides the block list:

| Option | Meaning |
|---|---|
| `explosions` | `protect` (default) or `harvest`; overrides the top-level `explosions:` for this zone. See below. |
| `require` | As the block option, for every block in the zone. |
| `mixes` | Blocks that come back as a random pick from a list. See [Mines that change](#mines-that-change). |
| `return-effect` | A particle and a sound when a block returns: `{particle: happy_villager, count: 6, sound: block.amethyst_block.chime, volume: 0.6, pitch: 1.2}`. Leave out either one. Only particles that need no extra settings work. When many blocks return at once, the sound plays once per chunk. |
| `deny-message` | This zone's own text for breaking an unlisted block, instead of `not-harvestable` in `messages.yml`. `%zone%` is the display name; `""` says nothing. |

Give zones a generous vertical range if the terrain is uneven; fields terraced down a hillside will
otherwise lose their lower rows.

Nothing here is farming-specific. Swap the block list for ores and a longer `regen-seconds` and the same
zone is a public mine.

## Drops

Without `drops:`, a block gives its vanilla drops. With it, only what you list:

```yaml
blocks:
  minecraft:wheat:
    drops: [WHEAT:1, WHEAT_SEEDS:1-3]       # short form: ITEM:amount
  minecraft:diamond_ore:
    drops:
      - vanilla                             # keep the normal drops too
      - item: minecraft:emerald
        amount: 1-3
        chance: 25                          # percent, default 100
        fortune: true                       # multiplied by Fortune, as ores are
      - item: ecoitems:ruby
        chance: 2
        commands: ["say %player% found a ruby"]
      - xp: 2-5
```

- Each entry is rolled on its own, so one harvest can pay several or none. `[]` gives nothing.
- An entry needs an `item`, `xp` or `commands`. Commands run as the console with `%player% %uuid% %x% %y%
  %z% %above_y% %world% %tool%`.
- `ecoitems:<id>` needs EcoItems. The console names any id it can't find.
- The items go through the same event as normal block drops, so telekinesis, drop multipliers and sacks
  work on them. Ores still give their normal XP, and `xp` adds to it. Fortune only touches entries with `fortune: true`.
- `chance`, `xp` and `commands` also work for berries picked by hand.

## Requirements

`require:` on a block, or on a zone for all of its blocks, refuses players who lack something:

```yaml
zones:
  deep-mine:
    require:
      permission: mine.deep
      message: "&cYou need access to the deep mine."
    blocks:
      minecraft:diamond_ore:
        require:
          - tool: [iron_pickaxe, diamond_pickaxe, "ecoitems:drill"]
            message: "&cYou need an iron pickaxe or better."
          - condition: "%ecoskills_mining% >= 10"
            message: "&cYou need Mining 10."
```

- One entry, or a list where each has its own `message`. All of them have to hold, the zone's first.
- `tool` takes items, EcoItems ids, item tags (`"#minecraft:pickaxes"`) or a type: `pickaxe`, `axe`,
  `shovel`, `hoe`, `sword`. Any one of the list will do.
- `condition` compares a [PlaceholderAPI](https://modrinth.com/plugin/placeholderapi) placeholder with
  `>= <= > < = !=`.
- Without a `message` the player sees `requirement` from `messages.yml`; `""` says nothing.
- It also covers picking berries and brushing. An entry with a mistake in it refuses everyone and is
  named in the console.

## Mines that change

Blocks in a mix take each other's place. Harvest any of them and one is picked by weight to come back:

```yaml
zones:
  mine:
    mixes:
      rock:
        minecraft:stone: 90
        minecraft:coal_ore: 8
        minecraft:diamond_ore: 2
    blocks:
      minecraft:stone: {}
      minecraft:coal_ore: {}
      minecraft:diamond_ore: {}
```

Weights don't have to add up to 100. Every block in a mix must also be under `blocks:`, and can be in one mix
per zone. The timer is that of the block that was harvested.

## Archaeology

Brushing a suspicious block isn't a break, so it needs its own section. When a player finishes brushing a
listed block, RoyalRegen rolls the block's `drops`, runs their console commands, stands the placeholder
where the block was, and brings the original back after `regen-seconds`.

```yaml
blocks:
  minecraft:suspicious_gravel:
    regen-seconds: 300
    brush:
      enabled: true
      replace-vanilla-loot: true       # drop any vanilla item the brush would pop out (default true)
      tools:                           # percentage points added to every `bonus: true` drop
        minecraft:brush: 0
        ecoitems:archaeologists_brush: 1
      drops:                           # each rolled on its own
        - chance: 4                    # percent
          bonus: true
          commands: ["ecoitems give %player% fossil_fragment 1"]
      rare-event:                      # rolled once per finished brush
        chance: 0.2
        commands: ["ecomobs spawn buried_sentinel %x% %above_y% %z% %world%"]
```

- **Chance and bonus.** A drop's chance is `chance`, plus the held tool's bonus when the drop says
  `bonus: true`, capped at 100. A tool that isn't listed adds nothing.
- **Tool ids.** An EcoItem is `ecoitems:<id>`, read from EcoItems' own `ecoitems:item` tag; anything else
  is the item's key, such as `minecraft:brush`. Other plugins also tag vanilla items, so only EcoItems'
  tag counts.
- **Placeholders** in commands: `%player% %uuid% %x% %y% %z% %above_y% %world% %tool%`. The coordinates are
  the brushed block, which turns into the placeholder — spawn a mob at `%above_y%`, not `%y%`.
- **Regenerated blocks have no loot table**, so a brush gives nothing on its own; the table is the whole
  reward. `replace-vanilla-loot` only matters for blocks generated with one.
- Creative players and `royalregen.bypass` holders brush normally and trigger nothing, as with breaking.
- Suspicious sand and gravel work the same way. In a zone, a suspicious block that isn't listed or has no
  `brush:` can't be brushed, and one with `brush:` can only be brushed, not dug out with a shovel.

Brushing is **not** revived past protection the way a harvest is. It needs `override-protection: false`
and the zone's area opened up: with WorldGuard, give the region `block-break`, `block-place` and
`interact` set to `allow`. Every brush stroke swaps the block for its next dust stage, which WorldGuard
checks as a break plus a place, and starting to brush is a right-click on the block.

## Storage

RoyalRegen remembers which zones each player has discovered. `storage.type` in `config.yml` says where:

| Type | Where |
|---|---|
| `local` | The default: `discovered.db` in `plugins/RoyalRegen/`. Nothing to set up. |
| `mysql` | A MySQL or MariaDB database, which several servers can share. Fill in `storage.mysql`; the database must exist, the table is made for you. |

- Changing it needs a restart, not just `/royalregen reload`. On the first start with `mysql`, what this server had in
  `discovered.db` is added to the database and the file is renamed to `discovered.db.imported`. Going back to `local` starts
  with an empty file; what is in the database stays there.
- On a shared database, zones with the same id count as one zone. Give different zones on different servers different ids.
- The `discovered.yml` of older versions is taken over at the first start and renamed to `discovered.yml.imported`. If you
  ever go back to an older version, rename it back first.
- If the database can't be reached, zones regenerate and stay protected as always. Nobody discovers a zone until it is back;
  they get the title of an ordinary visit, and their first visit still counts later.
- Blocks waiting to return are always kept on the server they are on, in `pending.yml`.

### With RoyalSkyblock

With RoyalSkyblock installed, every profile discovers zones for itself. There is nothing to set up. Without RoyalSkyblock,
discoveries belong to the player.

- What a player discovered before you added RoyalSkyblock is copied to their oldest profile of their own. If that couldn't
  happen by itself, `/royalregen old-data` lists the players and `/royalregen old-data <player>` does it. With MySQL,
  nothing is copied in the first five minutes after RoyalRegen first uses the database (this version or a newer one);
  until then those players discover nothing.
- A new profile sees every first visit again. If something of yours rewards a first visit, it does so once per profile.
- If RoyalSkyblock is missing at a start, nobody discovers zones until it is back. If you removed it for good, run
  `/royalregen skyblock-removed confirm` and restart: discoveries belong to the player again. Only confirm when no server
  on that database runs RoyalSkyblock any more. `/royalregen hand-back <player>`
  lists the profiles a player discovered zones on, and with a profile id added it gives them those zones.

## Commands

```text
/royalregen status                        Zones loaded and blocks waiting to return
/royalregen reload                        Re-read zones and messages
/royalregen wand                          A blaze rod that sets the corners: left-click for 1, right-click for 2
/royalregen pos1 | pos2                   Set a corner on the block you look at (or where you stand)
/royalregen create <id> [regen-seconds]   Write a zone from the corners, seeded with the block you're looking at
/royalregen redefine <zone>               Move a zone to your two corners
/royalregen addblock <zone> [seconds]     Make the block you look at harvestable there, with its own timer if given
/royalregen removeblock <zone>            Stop the block you look at being harvestable there
/royalregen info [zone]                   Corners, size, timer, blocks and how many are waiting
/royalregen show [zone]                   Outline a zone in particles only you see, for 30 seconds
/royalregen restore <zone>                Put a zone's waiting blocks back now
/royalregen clear <zone>                  Forget a zone's waiting blocks, keeping what is there now
/royalregen delete <zone> confirm         Remove a zone from config.yml
/royalregen bypass                        Be treated as a player, to test your own zones. Again to edit
/royalregen old-data [player]             After adding RoyalSkyblock: who has discoveries on no profile, or copy them
/royalregen skyblock-removed confirm      After removing RoyalSkyblock for good
/royalregen hand-back <player> [profile]  After that: give a player what one of their profiles discovered
```

Aliases: `/rregen`, `/regen`.

## Placeholders

With [PlaceholderAPI](https://modrinth.com/plugin/placeholderapi) installed:

| Placeholder | Shows |
|---|---|
| `%royalregen_zone%` | The id of the zone the player is in, empty outside one |
| `%royalregen_zone_name%` | Its display name |
| `%royalregen_discovered%` | How many zones the player has discovered, on their current profile with RoyalSkyblock |
| `%royalregen_zones_total%` | How many there are to discover |

Any plugin that can check a placeholder can use the zone, for example to give more skill XP in one mine
than in another.

## For developers

In `com.mystipixel.royalregen.api`: `RegenHarvestEvent` (a harvest that is certain, so safe to reward),
`RegenRestoreEvent`, `ZoneEnterEvent` (its `isFirstVisit()` is per profile with RoyalSkyblock), and `RoyalRegenApi.zoneIdAt(block)` and `isWaiting(block)`.

## Permissions

```text
royalregen.admin    default: op      Every /royalregen command
royalregen.bypass   default: op      Edit a zone's blocks without switching to creative
royalregen.fell     default: false   Fell whole trees on logs with fell: true
```

---

## Behaviour worth knowing

**Soil and leaves stay put inside zones.** Trampling (by players or mobs), farmland drying out, and leaf
decay are all cancelled. None of them is a block break, so no amount of regeneration would bring back a
field or a tree canopy they had destroyed.

**The world can't take a zone apart either.** None of these is a player's break, so whatever they took
would never be queued to come back:

- *Explosions* (TNT, creepers, end crystals, beds, respawn anchors, withers, the dragon) skip every zone
  block. With `explosions: harvest` (top level or per zone) a blast instead harvests the listed blocks it
  reaches, with **no drops** so TNT isn't a farm, and they return on their timer. Unripe crops, logs failing
  `require-leaves`, waiting blocks, suspicious blocks, stacked plants, two-block plants (tall flowers, tall
  grass, pitcher plants), doors, beds and unlisted blocks are still spared. Wind charges only shield: they
  never harvest, since they don't break blocks outside a zone either. Blocks right next to a zone are
  spared too, so a blast outside can't pop a flower or door by breaking the block it stands on.
- *Pistons* won't push or pull anything in, into or out of a zone. A piston is blocked whenever its head or
  any block it moves touches a zone, in front of or behind it along the push, so pistons built against a
  zone's edge stop working too, even when they push away from it.
- *Water and lava* don't flow into a zone from outside. Inside one they only spread to open air, never
  over a block or into a harvested spot waiting for its block.
- *Fire* doesn't burn or ignite inside a zone; grass, mycelium and sculk don't take over its blocks.
- *Mobs and falling blocks* (endermen, withers, ravagers, villagers, sheep, projectiles, sand and gravel)
  don't change zone blocks.
- *Bone meal* can't ripen a crop that is still waiting to return, or spread plants over a zone.
- *End crystals, TNT minecarts and armour stands* can't be placed in a zone; dispensers can't pour
  liquid, light fire or place blocks into one. Any dropper or dispenser *facing* into a zone is blocked
  for those items, wherever it stands.
- *Forming blocks* (lava meeting water, ice, concrete) don't change zone blocks or fill a waiting spot;
  snow may still settle on open air.
- *Trees and huge mushrooms* don't grow into a zone, unless the sapling is itself a listed block of that
  zone, and even then never over a waiting spot. *Sponges* don't soak up a zone's water.

A **whole-world zone** (no `min`/`max`) makes all of this apply to the entire world: no fire spreads or
burns, no portal can be lit (except by players in creative or with
`royalregen.bypass`), endermen, sheep, villagers and falling blocks change nothing, and so on,
everywhere in that world.

**Whole plants come back whole.** A sugar cane, cactus, bamboo or kelp column returns from the bottom up,
never floating over a gap. Breaking either half of a tall flower records both, and cutting a weeping or
glow-berry vine records the pieces below it.

**Mining a block doesn't strip what is attached to it.** Torches, lanterns, signs and anything else that
isn't listed stay in place until the block behind them returns. Rails and redstone parts are lifted off
without a drop and return with it. A listed plant such as ripe cocoa on a felled log drops as usual and
returns with the log.

**Berries picked by hand regrow too.** Right-clicking a listed sweet berry bush or glow-berry vine is a
harvest: it comes back ripe on its timer. Unlisted ones can't be picked in a zone.

**Decorations stay.** Item frames, paintings and armour stands in a zone can't be broken, emptied, filled
or turned except by editors. Tools can't change a zone's blocks either: no stripping, tilling, path making,
waxing or carving pumpkins.

**Admins' edits stick.** When a creative or `royalregen.bypass` player breaks or places a block on a spot
that is waiting to return, that restore is dropped, so it can't overwrite the new build. To deal with a
whole zone at once, `/royalregen restore <zone>` puts its waiting blocks back now and
`/royalregen clear <zone>` forgets them.

**A broken config.yml doesn't open the zones.** A reload keeps the zones that are loaded. If the server
starts with one, the plugin runs on `config.last-good.yml`, a copy it keeps of the last config that worked,
and tells admins when they join. Without that copy it closes the worlds named in the file to building until
the config is fixed.

**An update adds its new settings to config.yml** at startup, with their comments. Your own lines are not changed,
nothing is added to `zones`, and the file from before is kept as `config.yml.bak-<date>`.

**A block doesn't return on top of a player.** It waits until nobody stands in the spot.

**Pending blocks are restored on shutdown** where their chunk is loaded, so a restart never leaves a field
full of bare stems; the rest return when their chunk next loads. They are also saved every few seconds, so
a crash doesn't lose them either.

**An unloaded chunk or world defers a restore rather than losing it.** The block comes back once the
chunk (or a world loaded later by another plugin) is there, instead of staying broken forever.

**Creative-mode breaks are ignored** — that's building, not farming. `royalregen.bypass` does the same
without the gamemode switch.

**A block already waiting to return can't be harvested again**, so a crop can't be farmed twice in one
regen cycle.

**Crops don't need `randomTickSpeed`.** Regrowth is the plugin's timer, not the world's — which means a
decorative map can stay frozen (`randomTickSpeed 0`) and still have working farms.

---

## A note on economy

A regen zone is an **infinite source**: every block comes back. If a shop buys what it produces at a
fixed minimum price, players have unlimited income at that price, and no amount of dynamic pricing fixes
it — the floor is the floor.

The throttle is `regen-seconds` (how fast it returns). Set it against what the item actually sells for.

A `drops:` list ignores Fortune unless an entry says `fortune: true`; other plugins' drop multipliers do
apply to it. A large zone is not itself the problem either: a field regenerating
faster than anyone can harvest is capped by clicking speed, not size.

---

## Metrics

Reports anonymous usage to [bStats](https://bstats.org/plugin/bukkit/RoyalRegen/33889). Turn it off for
the whole server in `plugins/bStats/config.yml`.

---

## Building

```bash
mvn clean package     # target/RoyalRegen.jar
```

Requires Paper 26.2 or newer to run, and JDK 25 to build (paper-api 26.2 ships Java 25 bytecode).
