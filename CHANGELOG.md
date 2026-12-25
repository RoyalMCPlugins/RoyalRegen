## 2026.52.1 - 2026-12-25

### Before you update
- Back up `plugins/RoyalRegen/` first.
- Items from a `drops:` list now go through the normal drop event. Telekinesis, sacks and drop multipliers from other plugins now work on them, so your existing lists can give more than before. Check your prices.
- Only editors (creative mode or `royalregen.bypass`) can now use cauldrons, composters, jukeboxes, note blocks, candles, repeaters and similar blocks in a zone. Doors, buttons, levers and chests work as before.
- Missing settings outside `zones` are now added to your `config.yml` at startup, after a backup. Nothing is added to `zones`. The new options below go there, so add the ones you want by hand.

### Features
- Better `drops:` lists: a chance, an amount range, Fortune, EcoItems, commands and XP per drop. `vanilla` in the list keeps the normal drops too.
- Fortune only changes a listed drop that has `fortune: true`.
- `require:` on a block or a whole zone: a tool, a permission or a placeholder condition such as `"%ecoskills_mining% >= 10"`, each with its own message. Conditions need PlaceholderAPI.
- A `require:` with a mistake in it refuses everyone, and the console names it.
- `mixes:` lets a mined block come back as a random one from a list with weights, for example stone 90, coal 8, diamond 2. Every block in a mix must also be under `blocks:`.
- `return-effect:` shows a particle and plays a sound when a block comes back.
- The text for a missing requirement is `requirement` in `messages.yml`. An older file without that line uses the default text.

### Fixes
- Fences, glass panes, bars and walls that were mined in a row come back connected.
- Zones protect more kinds of blocks and decorations, also on Minecraft 26.3.
- Anvils in a zone no longer wear down.

## 2026.52.0 - 2026-12-24

### Before you update
- **`drops: []` now means no drops.** It used to mean the vanilla drops. Remove the `drops` line from a block to keep vanilla drops.
- Only editors (creative mode or `royalregen.bypass`) can change anything in a zone now. Item frames, armor stands, stripping, tilling and waxing are protected too.
- Berries and suspicious blocks that a zone doesn't list can no longer be picked or brushed there. List the ones players should use.

### Features
- Edit zones in game: a wand, `redefine`, `addblock`, `removeblock`, `info`, `show`, `restore`, `clear`, `delete` and `bypass`.
- Placeholders for the zone a player is in and the zones they discovered.
- Sweet berries and glow berries picked by hand count as harvests and grow back.
- Events and an API for other plugins.

### Fixes
- A broken `config.yml` no longer leaves zones open. The plugin runs on a copy of the last config that worked.
- Sugar cane, cactus, bamboo and kelp come back whole, from the bottom up.
- Torches, signs and rails on a mined block stay or return with it.
- A block doesn't return on top of a player.
- Example options you deleted from the config no longer apply.

## 2026.50.0 - 2026-12-10

### Fixes
- keep the loaded zones when config.yml has a YAML error (#15) (`80745e9`)
- re-sort only the discoverer's zones when saving discovered.yml (`fda2663`)
- run the tree check once per log break, and not for felled logs (`f2b6fda`)
- build each pending.yml row once instead of on every save (`163fb63`)

### Other
- Protect zones from explosions, pistons, fluids and other world damage (#14) (`76b7d09`)

## 2026.41.2 - 2026-10-11

### Fixes
- write discovered.yml atomically on the background writer (`08420ba`)
- default override-protection to false and ignore it for whole-world zones (`1916c84`)

## 2026.41.1 - 2026-10-11

### Fixes
- write pending.yml atomically and off the main thread (`62ef4c7`)

## 2026.41.0 - 2026-10-10

### Features
- pay out and regenerate suspicious blocks when a brush finishes (`8744a78`)
- show a placeholder block while a harvest regrows (`e291237`)

### Fixes
- use the ISO week-year for release versions (`7699f15`)

### Refactors
- read all player-facing text from config (`d0fa15e`)

### Documentation
- add AGENTS.md with the suite's development standards (`d37d7a9`)

## 2026.39.1 — 2026-09-24

### ✨ Features
- add override-protection to stop reviving cancelled breaks (`68acd4b`)

### 🐛 Fixes
- refuse /royalregen create while config.yml fails to parse (`87d6486`)
- give every message a built-in fallback and forget corners on quit (`152f703`)
- stop /royalregen create discarding unsaved config edits (`a23e0e7`)
- announce zones on join, teleport and while riding (`0513810`)
- keep tree felling inside the zone (`ca2c76d`)
- guard zones against buckets, mob trampling and drying soil (`9c2b4cf`)
- restore the whole stack when a cane or cactus is cut low (`bffab0e`)
- stop a felled tree's leaves decaying inside zones (`1ec55cb`)
- keep pending restores for worlds that load late (`5e7eec9`)
- default require-mature on for crops only (`dd7fe1e`)

### 📝 Documentation
- bring the README in line with the plugin (`4278914`)
- document every zone and block option in config.yml (`6ff975f`)
- add MIT license (`281f802`)

## 2026.39.0 — 2026-09-23

### 🔧 Other
- paper-api 26.2.build.121-stable -> 26.2.build.123-stable (`c0315fd`)

## 2026.37.0 — 2026-09-13

_Maintenance release._

## 2026.36.1 — 2026-09-06

### 🐛 Fixes
- release at 10:00 Central or later, not exactly 10:00 (`016522e`)

## 2026.36.0 — 2026-09-06

### ✨ Features
- report anonymous usage to bStats (`a9282fe`)
- in-game zone creation (`10e000d`)
- royalregen.bypass permission (`bf200fa`)
- crash-safe pending restores (`1210c73`)

### 🐛 Fixes
- restore blocks with shorter per-block regen times on schedule (`8e6e115`)

### 📝 Documentation
- state the Paper 26.2-or-newer requirement (`c227e93`)
- reattach the tree-heuristic javadoc to partOfTree (`e2c64af`)

## 2026.34.0 — 2026-08-21

### ✨ Features
- deny hanging entities and armour stands inside a zone (`fa2c53d`)
- fell a tree over several ticks, gated on a permission (`b6d16f3`)
- per-block regen-seconds, overriding the zone timer (`10c1c67`)
- world-scoped zones, require-leaves, and harvesting under a build deny (`d0bf166`)

### 🐛 Fixes
- follow a built trunk to its canopy instead of straight up (`065a83c`)

## 2026.32.0 — 2026-08-07

### ✨ Features
- ship all seven farming regions (`23fc2bf`)
- harvestable blocks that regenerate, in defined zones (`584e5f9`)

### 🐛 Fixes
- stop suppressing vanilla drops, so drop perks work in regen zones (`c6ead37`)
- refuse a break before anything can pay out for it (`833b56e`)
- ship example zones instead of one map's coordinates (`433e375`)
- leave the break event intact, and name zones (`f3303e6`)

## 2026.29.0 — 2026-07-19

### ✨ Features
- RoyalRegen — harvestable blocks that regenerate, in defined zones
