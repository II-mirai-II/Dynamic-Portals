# Dynamic Portals 3.1.0 Changelog

Version 3.1.0 makes portal progress readable by other systems, with no new dependency.

## Highlights

- Portal progress is now mirrored as vanilla **player tags**, so quest mods, datapacks and commands can follow it.
- Works out of the box with **FTB Quests** stage tasks: FTB Library reads player tags when no stage mod is installed.

## Player Tags

Every id has its `:` replaced by `.`:

| Tag | Meaning |
|---|---|
| `dp.<dimension>.unlocked` | The player may travel to the dimension (same rule as the portal check, bypass included). |
| `dp.<dimension>.kill.<entity>` | That kill requirement is complete. |
| `dp.<dimension>.item.<item>` | That item requirement is complete. |
| `dp.<dimension>.adv.<advancement>` | That advancement requirement is complete. |

Examples: `dp.minecraft.the_nether.unlocked`, `dp.minecraft.the_nether.kill.mowziesmobs.frostmaw`.

- Party members get the tags of the party progress, exactly like the portal check.
- Tags are recomputed from the stored progress, never accumulated: resets, party changes and config edits remove the stale ones.
- Only tags added by Dynamic Portals are ever removed.
- Sync points: login, respawn, every counted kill/item/advancement (for the whole online party), debug complete/reset, config reload, plus a safety sync every 5 seconds.
- Progress made before updating appears as tags on the next login.

See `DOCUMENTATION.md`, section "Integration via Player Tags".
