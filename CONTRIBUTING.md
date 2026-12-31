# Contributing

Bug reports and pull requests are welcome.

1. Install JDK 25 and run `./gradlew build`. The jar lands in `build/libs`.
2. `./gradlew runClient` starts the game with the mod.
3. `./gradlew runClient -Psmoke` starts a world by itself, spawns bots, opens the menu pages and writes
   `run/smoke.txt` and `run/screenshots`. Please run it once before a pull request.

Where things are, all under `src/main/java/org/altarsmp/pbx`:

| Folder | What it does |
|---|---|
| `ai` | Thinking, walking, digging, building |
| `ai/combat` | Mace, melee, explosives, bows, tactics |
| `ai/mission`, `ai/team` | Missions and teamwork |
| `bot`, `core` | The bots themselves and their connection |
| `client` | Menu, themes, HUD |
| `kit`, `practice`, `cmd` | Kits, drills, commands |

By contributing you agree that your work is published under GPL-3.0.
