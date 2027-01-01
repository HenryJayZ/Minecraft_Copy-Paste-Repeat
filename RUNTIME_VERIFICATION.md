# Runtime Verification — Copy&Paste&Repeat 1.21.11

Environment: Linux, OpenJDK 21.0.13.1, Fabric Loom 1.15.5, Gradle wrapper 9.2.0,
Minecraft 1.21.11, Yarn `1.21.11+build.6`, Fabric Loader 0.20.1, Fabric API `0.141.7+1.21.11`.

## 1. Dedicated server smoke test

Command: `./gradlew runServer --console=plain` with a fresh flat test world (`online-mode=false`,
`spawn-protection=0`), then console commands:

```
cpr config allowBedrock false
cpr config allowBedrock true
cpr config
stop
```

Observed log excerpts:

```
- copy_paste_repeat 1.0.0
(copy_paste_repeat) Copy&Paste&Repeat initialized (wand=copy_paste_repeat:copy_paste_wand, config payload limit=200000 bytes)
(Minecraft) Loaded 1471 recipes
(Minecraft) Loaded 1585 advancements
(Minecraft) Done (6.456s)! For help, type "help"
(Minecraft) Set allowBedrock = false
(Minecraft) Set allowBedrock = true
(Minecraft) Config: allowBedrock=true, allowSpawners=true, allowEntities=true, allowBosses=false, allowContainers=true, preserveFacing=true, maxPayloadBytes=200000, cooldownTicks=3, maxEntitiesPerChunk=64, consumeItemsInSurvival=false, allowOverwriteBlocks=false, allowSelfEmbedding=false
(Minecraft) Config keys: allowBedrock, allowSpawners, allowEntities, allowBosses, allowContainers, preserveFacing, maxPayloadBytes, cooldownTicks, maxEntitiesPerChunk, consumeItemsInSurvival, allowOverwriteBlocks, allowSelfEmbedding
(Minecraft) Stopping server
BUILD SUCCESSFUL
```

No mod errors, recipe parse errors or advancement errors. `run/config/copy_paste_repeat.json` was
written with defaults.

## 2. In-world runtime self-test (temporary harness, removed before final jar)

A temporary `SelfTest` class was registered at `SERVER_STARTED` only when `CPR_SELFTEST=true`.
It used Fabric's `FakePlayer` and called the real `CopyPasteService` handlers against the live
overworld, then called the real `AbstractFurnaceBlockEntity.tick(...)`. The harness was removed before
the final build; the production jar contains no self-test class or environment hook.

Command: `CPR_SELFTEST=true ./gradlew runServer --console=plain`

Observed log excerpts:

```
(copy_paste_repeat_selftest) SELFTEST furnace: PASS (summary=LIT, 4x Raw Iron, 1x Coal, output=1 minecraft:iron_ingot, after105={Items:[{Slot:0b,count:3,id:"minecraft:raw_iron"},{Slot:1b,count:1,id:"minecraft:coal"},{Slot:2b,count:1,id:"minecraft:iron_ingot"}],RecipesUsed:{"minecraft:iron_ingot_from_smelting_raw_iron":1},components:{},cooking_time_spent:5s,cooking_total_time:200s,id:"minecraft:furnace",lit_time_remaining:95s,lit_total_time:200s,x:0,y:151,z:0})
(copy_paste_repeat_selftest) SELFTEST double-chest: PASS (stored=Block{minecraft:chest}[facing=north,type=single,waterlogged=false], pasted=Block{minecraft:chest}[facing=north,type=single,waterlogged=false], items=3 minecraft:diamond)
(copy_paste_repeat_selftest) SELFTEST door: PASS (lower=Block{minecraft:oak_door}[facing=west,half=lower,hinge=right,open=true,powered=false], upper=Block{minecraft:oak_door}[facing=west,half=upper,hinge=right,open=true,powered=false])
(copy_paste_repeat_selftest) SELFTEST bed: PASS (foot=Block{minecraft:red_bed}[facing=east,occupied=false,part=foot], head=Block{minecraft:red_bed}[facing=east,occupied=false,part=head])
(copy_paste_repeat_selftest) SELFTEST entity: PASS (summary=Unemployed, Lv 2, + 1 passenger, cloneUuid=f906d87f-7e2d-4b11-adf7-ae70cdf0a828, passengerUuid=08ab6057-31ab-454d-860c-c80a34284858, clonePos=BlockPos{x=16, y=151, z=15})
(copy_paste_repeat_selftest) SELFTEST player-blocklist: PASS
(copy_paste_repeat_selftest) SELFTEST clear: PASS
(copy_paste_repeat_selftest) CPR_SELFTEST: PASS
```

What was asserted at runtime:

1. **Furnace copy/paste**
   - Source: furnace at `(0,150,0)`, `facing=north, lit=true`, 4× Raw Iron (slot 0), 1× Coal (slot 1),
     `lit_time_remaining=200`, `lit_total_time=200`, `cooking_time_spent=100`, `cooking_total_time=200`.
   - Copy via `handleUseBlock` with a sneaking FakePlayer; mode became `PASTE_BLOCK`, custom model data
     became `"paste_block"`, summary was `LIT, 4x Raw Iron, 1x Coal`, old `x` was stripped from stored BE NBT.
   - Paste onto the top face of the source furnace (target `(0,151,0)`); target state is furnace with
     `lit=true`, `facing=north`; BE values restored (lit 200, total 200, cook 100, cook total 200, RecipesUsed present),
     inventory preserved.
   - After 5 real `AbstractFurnaceBlockEntity.tick(...)` calls: lit=195, cook=105, still `lit=true`.
   - After 100 more ticks: output slot = 1× `minecraft:iron_ingot`, `RecipesUsed` contains
     `minecraft:iron_ingot_from_smelting_raw_iron=1`, blockstate still `lit=true`.
   - Wand remained in `PASTE_BLOCK` mode with payload intact (Repeat works).

2. **Double chest conversion**
   - Test double chest state `type=left` with 3× Diamond in the clicked half.
   - Copy stored state decoded as `facing=north, type=single` and set the `doubleChest` flag.
   - Paste produced a valid single chest with 3× Diamond in slot 0.

3. **Door**
   - Copied lower oak door with `facing=west, hinge=right, open=true`.
   - Paste placed `lower` at target and `upper` at target.up() with matching facing/hinge/open.

4. **Bed**
   - Copied the `HEAD` half of a red bed (`facing=east`).
   - Paste placed `FOOT` at target and `HEAD` at target.east(), both `minecraft:red_bed`, `facing=east`.

5. **Entity + passenger**
   - Source: custom-named villager "Test Villager" (level 2) with a ridden chicken passenger.
   - Copy produced mode `PASTE_ENTITY`, model `"paste_entity"`, displayName `Test Villager`,
     summary `Unemployed, Lv 2, + 1 passenger`, stored entity NBT with no UUID at root or passenger.
   - Paste spawned a villager clone at `(16,151,15)` with a new UUID, preserved custom name and level 2,
     and one ridden chicken passenger with its own new UUID (different from the original chicken),
     actually riding the clone.
   - Wand remained in `PASTE_ENTITY` mode with payload intact.

6. **Player blocklist**
   - Sneaking and calling the entity-copy path on a PlayerEntity did not change wand state/mode.

7. **Clear**
   - Shift+Right-Click air (handleUseAir with sneaking FakePlayer) switched to `COPY`, removed both
     payloads and the custom data component, and reset model string to `"copy"`.

## 3. Build verification

`./gradlew build` and `python3 scripts/verify_build.py` results are recorded in the final report.
The verification script checks jar integrity, required entries, JSON formats, PNG integrity/hashes,
and scans every compiled common class for `net/minecraft/client` / `com/mojang/blaze3d` references
(zero found).
