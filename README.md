# Havoc 1.1.5

Paper 1.21.1 plugin, Java 21, Maven.

## Commands
- `/havoc` or `/hvc`: open the Havoc menu.
- `/havoc reload` or `/hvc reload`: reload `config.yml` and `message.yml`.
- `/havoc event mending start|stop`: start/stop Mending boost.
- `/havoc event totem start|stop`: start/stop Totem boost.
- `/havoc roleplay`: start Roleplay without opening a GUI.
- `/havoc shop start`: start the Barter Shop event.
- `/havoc tpall <x> <y> <z>`: teleport all online players to coordinates (world of command sender; console uses `teleport.world`).
- `/havoc tpall <player>`: teleport all online players to the online target player's location.
- `/havoc tpall here`: teleport all online players to the command sender's location (player command only).
- `/shop`: open the villager-style shop while the event is active.
- `/shop edit`: edit barter offers (admin).
- `/shop stop`: stop the shop event (admin).

## Messages and GUI
All displayed text, including chat messages, announcements, GUI titles, item names/lore, Title, Subtitle, ActionBar, BossBar, and error messages is configured in `message.yml`. Numeric values, durations, chance, effects, and sound settings are in `config.yml`.

## Sounds
Each trigger has its own Bukkit Sound enum name, volume, and pitch under `sounds` in `config.yml`: `mending`, `totem`, `roleplay`, `shop`, and `shop-open`. Empty sound values are intentionally left silent until the sound in the supplied reference video can be identified; no guessed sound is presented as an exact match.

## Havoc Teleport
All online players receive configured Darkness and Levitation effects. Each ActionBar message is typed character by character in sequence. Teleport happens only after the complete sequence and the configured minimum delay; completion Title and Subtitle appear after teleport.

## Event controls
Mending and Totem boosts can be stopped by command or from their Stop buttons in the Event menu. Stopping cancels the timer and removes its BossBar.

## Build
Run `mvn clean package` with Java 21, or use the included GitHub Actions workflow.
