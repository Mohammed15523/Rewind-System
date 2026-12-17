# RewindSystem (Paper / Leaf 1.21.11)

Record a session, mark highlights with /cut, then rewind the whole world to any moment.

## Build
Needs JDK 21.
Gradle (Kotlin DSL):
- `gradle build` (or `./gradlew build` if you generated a wrapper with `gradle wrapper`) -> `build/libs/RewindSystem-1.0.0.jar`
- `gradle runServer` starts a local Paper 1.21.11 test server with the plugin loaded.
- IntelliJ: File > Open the folder, it imports as a Gradle project.

Drop the jar into `plugins/` and restart.

## Commands (all default to OP; permissions in plugin.yml)
| Command | What it does |
|---|---|
| `/startrecording [name]` | Starts a new session in `plugins/RewindSystem/sessions/<name>/` |
| `/cut [label]` | Saves + highlights the current moment (title, sound, gold star in the list) |
| `/rewind` | Lists START, every cut and END of the session (click `[Rewind]`) |
| `/rewind go <start\|end\|cutNumber> [session]` | Rewind to a moment |
| `/rewind time <1m30s\|01:30\|90> [session]` | Rewind to ANY time |
| `/rewind sessions` | All saved sessions |
| `/rewind confirm` | Confirm a pending rewind |
| `/rewind delete <session> confirm`, `/rewind reload` | Admin |
| `/stoprecording` | Saves the session; the next `/startrecording` makes a new save |

## What is recorded / restored
- Players: location, health, food, game mode, full inventory (every 10 s and at every cut)
- Blocks: every change (block data), chest/barrel/furnace contents, sign text
- World time + weather
- Entities: position, health, name, dropped items; mobs that died are respawned, mobs that spawned later are removed

You can jump back AND forward between moments of the same session.

## Files
```
plugins/RewindSystem/
  config.yml        everything customizable
  messages.yml      all texts (MiniMessage)
  sessions/<name>/  session.yml (cuts), blocks.dat.gz, players.dat.gz, entities.dat.gz, world.dat.gz
```

## Other plugins, effects and bots
- **Potion effects** are saved with every player sample and restored (remaining time adjusted).
- **WorldEdit / FAWE**: every edit is recorded exactly through a WorldEdit hook (`worldedit-hook`).
- **Other plugins / redstone / physics** (e.g. ApexSMP rituals): chunks around players are compared in the
  background and differences are recorded (`external-changes.scan`). Timing is approximate (seconds).
- **Fake players (bots)**: recorded like players (name, position, inventory, XP, effects, sneak/sprint) plus
  join/leave and the bot commands (`/fpp follow ...`). A rewind despawns bots that did not exist yet, respawns
  bots that had died/despawned (via `fake-players.spawn-command`) and re-runs their last action command.
  Check the command templates in `config.yml` match your plugin.
- Data that lives INSIDE other plugins (their databases, cooldowns, ritual progress, "weapon already crafted")
  cannot be rewound by this plugin.

## Known limits
- Pure redstone/physics changes with no Bukkit event (e.g. a lamp toggling) are not captured unless something nearby was touched.
- Hopper item transfers are not recorded (container contents are saved when a player closes it or when the block changes).
- Respawned mobs get type, position, health and name only (no AI state, equipment, tame owner).
- Item frames, paintings and projectiles are ignored by default (see `ignored-types`).

## Author

Redcoder125

## License

MIT, see [LICENSE](LICENSE).
