# NullTotem (Paper 1.21.11)

This is a separate plugin project. Build with Java 21 and Gradle:

    gradle build

The jar will be in `build/libs/NullTotem-1.0.0.jar`. Copy it to `plugins/` and restart.

## Commands
- `/nulltotem give` — OP only; gives the executing player the custom totem.
- `/nulltotem give <player>` — OP only; gives a named online player the totem.
- `/nulltrusted <player>` — toggles a player as trusted by your own Nulls.

## Important first build
This is a starter implementation, not a tested production release. Compile against your exact Paper 1.21.11 build and test on a backup server first. Some requested mechanics (notably player-like crit/sweep animations, actual golden-apple consumption, persistent cooldowns across restart, and precise per-owner Wither Cannon projectile filtering) still need refinement before live use. Do not put it on your main server until it compiles and passes testing.
