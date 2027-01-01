package com.copypasterepeat.wand;

import com.copypasterepeat.config.CprConfig;
import com.copypasterepeat.entity.EntitySanitizer;
import com.copypasterepeat.item.ModItems;
import com.copypasterepeat.util.CompanionOffsets;
import com.copypasterepeat.util.NbtSize;
import com.copypasterepeat.util.PrettyNames;
import com.copypasterepeat.util.UuidRewrite;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.block.BedBlock;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.ChestBlock;
import net.minecraft.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.BlockEntityType;
import net.minecraft.block.enums.BedPart;
import net.minecraft.block.enums.ChestType;
import net.minecraft.block.enums.DoubleBlockHalf;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.Leashable;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.SpawnReason;
import net.minecraft.entity.boss.WitherEntity;
import net.minecraft.entity.boss.dragon.EnderDragonEntity;
import net.minecraft.entity.boss.dragon.EnderDragonPart;
import net.minecraft.entity.mob.WardenEntity;
import net.minecraft.entity.passive.VillagerEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.inventory.Inventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.ItemUsageContext;
import net.minecraft.item.Items;
import net.minecraft.item.SpawnEggItem;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtOps;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.Registries;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvent;
import net.minecraft.sound.SoundEvents;
import net.minecraft.state.property.Properties;
import net.minecraft.storage.NbtReadView;
import net.minecraft.storage.NbtWriteView;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.ErrorReporter;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.world.World;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * All server-authoritative Copy&Paste&Repeat wand logic. Runs on the ServerWorld main thread.
 * No client-only classes are referenced, so this class is dedicated-server safe.
 */
public final class CopyPasteService {
    private static final Logger LOGGER = LoggerFactory.getLogger("copy_paste_repeat");
    private static final Map<UUID, Long> LAST_ACTION_TICK = new HashMap<>();

    private static final String PREFIX_MSG = "message.copy_paste_repeat.";
    private static final String PREFIX_ERR = "message.copy_paste_repeat.error.";

    private CopyPasteService() {
    }

    // ------------------------------------------------------------------
    // Entry points (Fabric events + Item fallbacks)
    // ------------------------------------------------------------------

    public static ActionResult handleUseBlock(ServerPlayerEntity player, Hand hand, ItemStack stack, net.minecraft.util.hit.BlockHitResult hit) {
        ServerWorld world = player.getEntityWorld();
        if (player.isSpectator() || !ModItems.isWand(stack)) {
            return ActionResult.PASS;
        }
        CprConfig cfg = CprConfig.get();
        if (isCoolingDown(player, world, cfg)) {
            return ActionResult.SUCCESS;
        }
        WandData.ensureModel(stack);
        if (player.isSneaking()) {
            copyBlock(player, world, stack, hit.getBlockPos(), cfg);
        } else {
            WandMode mode = WandData.getMode(stack);
            BlockPos target = hit.getBlockPos().offset(hit.getSide());
            switch (mode) {
                case PASTE_BLOCK -> pasteBlock(player, world, stack, hit.getBlockPos(), hit.getSide(), target, cfg);
                case PASTE_ENTITY -> pasteEntity(player, world, stack, hit.getBlockPos(), hit.getSide(), target, cfg);
                case COPY -> actionBar(player, Text.translatable(PREFIX_MSG + "hint.copy_mode"));
            }
        }
        markUsed(player, world, stack, cfg);
        return ActionResult.SUCCESS;
    }

    public static ActionResult handleUseEntity(ServerPlayerEntity player, Hand hand, ItemStack stack, Entity entity) {
        ServerWorld world = player.getEntityWorld();
        if (player.isSpectator() || !ModItems.isWand(stack)) {
            return ActionResult.PASS;
        }
        CprConfig cfg = CprConfig.get();
        if (isCoolingDown(player, world, cfg)) {
            return ActionResult.SUCCESS;
        }
        WandData.ensureModel(stack);
        if (player.isSneaking()) {
            copyEntity(player, world, stack, entity, cfg);
        } else {
            actionBar(player, Text.translatable(PREFIX_MSG + "hint.sneak_entity"));
        }
        markUsed(player, world, stack, cfg);
        return ActionResult.SUCCESS;
    }

    public static ActionResult handleUseAir(ServerPlayerEntity player, Hand hand, ItemStack stack) {
        ServerWorld world = player.getEntityWorld();
        if (player.isSpectator() || !ModItems.isWand(stack)) {
            return ActionResult.PASS;
        }
        CprConfig cfg = CprConfig.get();
        if (isCoolingDown(player, world, cfg)) {
            return ActionResult.SUCCESS;
        }
        WandData.ensureModel(stack);
        if (player.isSneaking()) {
            clearWandInternal(player, world, stack, cfg, true);
        } else if (WandData.getMode(stack) == WandMode.COPY) {
            actionBar(player, Text.translatable(PREFIX_MSG + "hint.copy_mode"));
        } else {
            actionBar(player, Text.translatable(PREFIX_MSG + "hint.aim_block"));
        }
        markUsed(player, world, stack, cfg);
        return ActionResult.SUCCESS;
    }

    public static ActionResult handleFallbackUseOnBlock(ItemUsageContext context) {
        if (context.getWorld().isClient() || !(context.getWorld() instanceof ServerWorld)
                || !(context.getPlayer() instanceof ServerPlayerEntity player)) {
            return ActionResult.PASS;
        }
        ItemStack stack = context.getStack();
        if (!ModItems.isWand(stack)) {
            return ActionResult.PASS;
        }
        net.minecraft.util.hit.BlockHitResult hit = new net.minecraft.util.hit.BlockHitResult(
                context.getHitPos(), context.getSide(), context.getBlockPos(), context.hitsInsideBlock());
        return handleUseBlock(player, context.getHand(), stack, hit);
    }

    public static ActionResult handleFallbackUseOnEntity(ItemStack stack, PlayerEntity user, LivingEntity entity, Hand hand) {
        if (user.getEntityWorld().isClient() || !(user instanceof ServerPlayerEntity player)
                || !(user.getEntityWorld() instanceof ServerWorld)) {
            return ActionResult.PASS;
        }
        if (!ModItems.isWand(stack)) {
            return ActionResult.PASS;
        }
        return handleUseEntity(player, hand, stack, entity);
    }

    public static ActionResult handleFallbackUseAir(ItemStack stack, World world, PlayerEntity user, Hand hand) {
        if (world.isClient() || !(user instanceof ServerPlayerEntity player) || !(world instanceof ServerWorld)) {
            return ActionResult.PASS;
        }
        if (!ModItems.isWand(stack)) {
            return ActionResult.PASS;
        }
        return handleUseAir(player, hand, stack);
    }

    // ------------------------------------------------------------------
    // Command helpers
    // ------------------------------------------------------------------

    public static ItemStack findWand(ServerPlayerEntity player) {
        ItemStack main = player.getStackInHand(Hand.MAIN_HAND);
        if (ModItems.isWand(main)) {
            return main;
        }
        ItemStack off = player.getStackInHand(Hand.OFF_HAND);
        if (ModItems.isWand(off)) {
            return off;
        }
        PlayerInventory inventory = player.getInventory();
        for (int i = 0; i < inventory.size(); i++) {
            ItemStack stack = inventory.getStack(i);
            if (ModItems.isWand(stack)) {
                return stack;
            }
        }
        return ItemStack.EMPTY;
    }

    public static String describeStored(ItemStack stack) {
        NbtCompound payload = WandData.getActivePayload(stack);
        if (payload == null) {
            return null;
        }
        String name = payload.getString(WandData.DISPLAY_NAME, "?");
        String summary = payload.getString(WandData.SUMMARY, "");
        return summary.isBlank() ? name : name + " (" + summary + ")";
    }

    /** Clears a wand with action-bar/sound/particle feedback. Returns false if it was already empty. */
    public static boolean clearWandWithFeedback(ServerPlayerEntity player, ItemStack stack) {
        return clearWandInternal(player, player.getEntityWorld(), stack, CprConfig.get(), false);
    }

    // ------------------------------------------------------------------
    // Cooldown / feedback helpers
    // ------------------------------------------------------------------

    private static boolean isCoolingDown(ServerPlayerEntity player, ServerWorld world, CprConfig cfg) {
        if (cfg.cooldownTicks <= 0) {
            return false;
        }
        Long last = LAST_ACTION_TICK.get(player.getUuid());
        if (last == null) {
            return false;
        }
        long delta = currentTick(world) - last;
        return delta >= 0 && delta < cfg.cooldownTicks;
    }

    private static void markUsed(ServerPlayerEntity player, ServerWorld world, ItemStack stack, CprConfig cfg) {
        LAST_ACTION_TICK.put(player.getUuid(), currentTick(world));
        if (cfg.cooldownTicks > 0) {
            player.getItemCooldownManager().set(stack, cfg.cooldownTicks);
        }
        if (LAST_ACTION_TICK.size() > 4096) {
            LAST_ACTION_TICK.clear();
        }
    }

    private static long currentTick(ServerWorld world) {
        return world.getServer() == null ? world.getTime() : world.getServer().getTicks();
    }

    private static void actionBar(ServerPlayerEntity player, Text text) {
        player.sendMessage(text, true);
    }

    private static void actionBarKey(ServerPlayerEntity player, String key, Object... args) {
        player.sendMessage(Text.translatable(key, args), true);
    }

    private static void error(ServerPlayerEntity player, String key, Object... args) {
        player.sendMessage(Text.translatable(PREFIX_ERR + key, args), true);
    }

    private static void playSound(ServerWorld world, double x, double y, double z, SoundEvent sound, float volume, float pitch) {
        world.playSound(null, x, y, z, sound, SoundCategory.PLAYERS, volume, pitch);
    }

    // ------------------------------------------------------------------
    // BLOCK COPY
    // ------------------------------------------------------------------

    private static boolean copyBlock(ServerPlayerEntity player, ServerWorld world, ItemStack stack, BlockPos pos, CprConfig cfg) {
        if (!world.isPosLoaded(pos)) {
            error(player, "chunk_unloaded");
            return false;
        }
        BlockState original = world.getBlockState(pos);
        if (original.isAir()) {
            error(player, "copy_failed", "air");
            return false;
        }
        if (original.isOf(Blocks.MOVING_PISTON)) {
            error(player, "technical_block");
            return false;
        }
        if (original.isOf(Blocks.BEDROCK) && !cfg.allowBedrock) {
            error(player, "bedrock_disabled");
            return false;
        }
        if (isSpawnerBlock(original) && !cfg.allowSpawners) {
            error(player, "spawner_disabled");
            return false;
        }

        BlockEntity blockEntity = world.getBlockEntity(pos);
        if (blockEntity != null && blockEntity instanceof Inventory && !cfg.allowContainers) {
            error(player, "container_disabled");
            return false;
        }

        boolean convertedDoubleChest = isDoubleChest(original);
        BlockState storedState = normalizeForCopy(original);

        NbtCompound blockEntityNbt = null;
        if (blockEntity != null) {
            try {
                blockEntityNbt = blockEntity.createNbtWithIdentifyingData(world.getRegistryManager());
            } catch (Throwable t) {
                LOGGER.warn("Failed to copy block entity at {}: {}", pos, t.toString(), t);
                error(player, "copy_failed", "block entity");
                return false;
            }
            if (blockEntityNbt == null) {
                error(player, "copy_failed", "block entity");
                return false;
            }
            // Stored payload must never carry stale coordinates; target x/y/z are rewritten on paste.
            blockEntityNbt.remove("x");
            blockEntityNbt.remove("y");
            blockEntityNbt.remove("z");
            if (blockEntity instanceof AbstractFurnaceBlockEntity && !FurnaceKeys.hasAllCoreKeys(blockEntityNbt)) {
                LOGGER.warn("Copied furnace at {} is missing expected NBT keys: {}", pos, FurnaceKeys.missingCoreKeys(blockEntityNbt));
            }
        }

        DynamicOps<NbtElement> ops = world.getRegistryManager().getOps(NbtOps.INSTANCE);
        DataResult<NbtElement> encoded = BlockState.CODEC.encodeStart(ops, storedState);
        NbtElement stateElement = encoded.result().orElse(null);
        if (stateElement == null) {
            LOGGER.warn("Could not encode block state {} at {}", storedState, pos);
            error(player, "copy_failed", "block state");
            return false;
        }

        Identifier blockId = Registries.BLOCK.getId(storedState.getBlock());
        String displayName = PrettyNames.pretty(blockId);
        NbtCompound payload = new NbtCompound();
        payload.put(WandData.BLOCK_STATE, stateElement);
        payload.putString(WandData.BLOCK_ID, blockId.toString());
        if (blockEntityNbt != null) {
            payload.put(WandData.BLOCK_ENTITY, blockEntityNbt);
        }
        payload.putString(WandData.DISPLAY_NAME, displayName);
        payload.putString(WandData.SUMMARY, buildBlockSummary(storedState, blockEntity, convertedDoubleChest));
        if (convertedDoubleChest) {
            payload.putBoolean(WandData.BLOCK_DOUBLE_CHEST, true);
        }
        payload.putInt(WandData.SIZE_BYTES, 0);
        long size = NbtSize.measure(payload, cfg.maxPayloadBytes);
        if (size > cfg.maxPayloadBytes) {
            error(player, "too_large", size, cfg.maxPayloadBytes);
            return false;
        }
        payload.putInt(WandData.SIZE_BYTES, (int) Math.min(Integer.MAX_VALUE, size));

        WandData.setBlockPayload(stack, payload);
        actionBarKey(player, PREFIX_MSG + (convertedDoubleChest ? "copied_block.double_chest" : "copied_block"), displayName);
        double cx = pos.getX() + 0.5;
        double cy = pos.getY() + 0.65;
        double cz = pos.getZ() + 0.5;
        playSound(world, cx, cy, cz, SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, 0.65F, 1.45F);
        world.spawnParticles(ParticleTypes.ENCHANT, cx, cy, cz, 14, 0.35, 0.35, 0.35, 0.05);
        return true;
    }

    private static boolean isSpawnerBlock(BlockState state) {
        return state.isOf(Blocks.SPAWNER) || state.isOf(Blocks.TRIAL_SPAWNER) || state.isOf(Blocks.VAULT);
    }

    private static boolean isDoubleChest(BlockState state) {
        return state.getBlock() instanceof ChestBlock
                && state.contains(ChestBlock.CHEST_TYPE)
                && state.get(ChestBlock.CHEST_TYPE) != ChestType.SINGLE;
    }

    private static BlockState normalizeForCopy(BlockState state) {
        if (state.getBlock() instanceof ChestBlock && state.contains(ChestBlock.CHEST_TYPE)) {
            // Copy the clicked half as a self-contained single chest so it never points at a missing neighbor.
            state = state.with(ChestBlock.CHEST_TYPE, ChestType.SINGLE);
        }
        if (state.getBlock() instanceof BedBlock && state.contains(BedBlock.OCCUPIED)) {
            state = state.with(BedBlock.OCCUPIED, false);
        }
        return state;
    }

    private static String buildBlockSummary(BlockState state, BlockEntity blockEntity, boolean convertedDoubleChest) {
        List<String> parts = new ArrayList<>();
        if (convertedDoubleChest) {
            parts.add("single chest (from double)");
        }
        if (state.contains(Properties.LIT) && Boolean.TRUE.equals(state.get(Properties.LIT))) {
            parts.add("LIT");
        }
        if (state.contains(Properties.EYE) && Boolean.TRUE.equals(state.get(Properties.EYE))) {
            parts.add("Eye");
        }
        if (state.contains(Properties.WATERLOGGED) && Boolean.TRUE.equals(state.get(Properties.WATERLOGGED))) {
            parts.add("Waterlogged");
        }
        if (state.contains(Properties.OPEN) && Boolean.TRUE.equals(state.get(Properties.OPEN))) {
            parts.add("Open");
        }
        if (state.contains(Properties.POWERED) && Boolean.TRUE.equals(state.get(Properties.POWERED))) {
            parts.add("Powered");
        }
        if (blockEntity instanceof Inventory inventory) {
            Map<Item, Integer> counts = new LinkedHashMap<>();
            for (int i = 0; i < inventory.size(); i++) {
                ItemStack stack = inventory.getStack(i);
                if (!stack.isEmpty()) {
                    counts.merge(stack.getItem(), stack.getCount(), Integer::sum);
                }
            }
            int shown = 0;
            int more = 0;
            for (Map.Entry<Item, Integer> entry : counts.entrySet()) {
                if (shown < 4) {
                    Identifier id = Registries.ITEM.getId(entry.getKey());
                    parts.add(entry.getValue() + "x " + PrettyNames.pretty(id));
                    shown++;
                } else {
                    more++;
                }
            }
            if (more > 0) {
                parts.add("+" + more + " more");
            }
        }
        return String.join(", ", parts);
    }

    // ------------------------------------------------------------------
    // BLOCK PASTE
    // ------------------------------------------------------------------

    private record Placement(BlockPos pos, BlockState oldState, BlockState newState, boolean replaceable, NbtCompound oldBeNbt) {
    }

    private static boolean pasteBlock(ServerPlayerEntity player, ServerWorld world, ItemStack stack,
                                      BlockPos clicked, Direction side, BlockPos target, CprConfig cfg) {
        NbtCompound payload = WandData.getBlockPayload(stack);
        if (payload == null) {
            error(player, "no_block_payload");
            return false;
        }
        if (NbtSize.measure(payload, cfg.maxPayloadBytes) > cfg.maxPayloadBytes) {
            error(player, "too_large_wand", cfg.maxPayloadBytes);
            return false;
        }

        RegistryWrapper.WrapperLookup registries = world.getRegistryManager();
        DynamicOps<NbtElement> ops = registries.getOps(NbtOps.INSTANCE);
        NbtElement stateElement = payload.get(WandData.BLOCK_STATE);
        if (stateElement == null) {
            error(player, "invalid_payload");
            return false;
        }
        BlockState parsed = BlockState.CODEC.parse(ops, stateElement).result().orElse(null);
        if (parsed == null || parsed.isAir()) {
            error(player, "invalid_payload");
            return false;
        }

        if (parsed.isOf(Blocks.BEDROCK) && !cfg.allowBedrock) {
            error(player, "bedrock_disabled");
            return false;
        }
        if (isSpawnerBlock(parsed) && !cfg.allowSpawners) {
            error(player, "spawner_disabled");
            return false;
        }

        NbtCompound blockEntityNbt = payload.getCompound(WandData.BLOCK_ENTITY)
                .filter(c -> !c.isEmpty())
                .map(NbtCompound::copy)
                .orElse(null);
        if (blockEntityNbt != null && !cfg.allowContainers && isContainerBeNbt(blockEntityNbt)) {
            error(player, "container_disabled");
            return false;
        }

        BlockState mainState = normalizeForPaste(parsed);
        if (!cfg.preserveFacing) {
            mainState = rotateTowardPlayer(mainState, player);
        }

        CompanionOffsets.Kind kind = CompanionOffsets.Kind.NONE;
        Direction facing = Direction.NORTH;
        BlockState partnerState = null;
        if (mainState.getBlock() instanceof BedBlock) {
            kind = CompanionOffsets.Kind.BED;
            facing = mainState.get(BedBlock.FACING);
            mainState = mainState.with(BedBlock.FACING, facing).with(BedBlock.PART, BedPart.FOOT);
            if (mainState.contains(BedBlock.OCCUPIED)) {
                mainState = mainState.with(BedBlock.OCCUPIED, false);
            }
            partnerState = mainState.with(BedBlock.PART, BedPart.HEAD);
        } else if (mainState.contains(Properties.DOUBLE_BLOCK_HALF)) {
            kind = CompanionOffsets.Kind.DOUBLE_HALF;
            mainState = mainState.with(Properties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.LOWER);
            partnerState = mainState.with(Properties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER);
        }

        BlockPos partnerPos = null;
        if (kind != CompanionOffsets.Kind.NONE) {
            partnerPos = target.add(CompanionOffsets.offset(kind, facing));
            if (partnerState == null || partnerPos.equals(target)) {
                error(player, "paste_failed", "bad companion offset");
                return false;
            }
        }

        List<BlockPos> positions = new ArrayList<>(2);
        List<BlockState> newStates = new ArrayList<>(2);
        positions.add(target);
        newStates.add(mainState);
        if (partnerPos != null) {
            positions.add(partnerPos);
            newStates.add(partnerState);
        }

        // Validate every target position before mutating anything.
        for (int i = 0; i < positions.size(); i++) {
            BlockPos pos = positions.get(i);
            BlockState newState = newStates.get(i);
            if (!world.isInBuildLimit(pos) || !world.getWorldBorder().contains(pos)) {
                error(player, "out_of_bounds");
                return false;
            }
            if (!world.isPosLoaded(pos)) {
                error(player, "chunk_unloaded");
                return false;
            }
            if (!world.canEntityModifyAt(player, pos)) {
                error(player, "protected");
                return false;
            }
            BlockState oldState = world.getBlockState(pos);
            if (!oldState.isReplaceable() && !cfg.allowOverwriteBlocks) {
                error(player, "occupied");
                return false;
            }
            if (!cfg.allowSelfEmbedding && collidesWithPlayer(world, pos, newState, player)) {
                error(player, "self_embed");
                return false;
            }
            if (i == 0 && blockEntityNbt != null && !newState.hasBlockEntity()) {
                error(player, "invalid_payload");
                return false;
            }
        }

        if (blockEntityNbt != null && !validateBlockEntityData(world, target, mainState, blockEntityNbt, registries)) {
            error(player, "invalid_payload");
            return false;
        }

        // Optional survival material cost (block item form, when one exists).
        Item costItem = null;
        if (cfg.consumeItemsInSurvival && !player.isInCreativeMode()) {
            Item item = mainState.getBlock().asItem();
            if (item != Items.AIR) {
                if (countItem(player, item) < 1) {
                    error(player, "insufficient_item", 1, PrettyNames.pretty(Registries.ITEM.getId(item)));
                    return false;
                }
                costItem = item;
            }
        }

        // Capture snapshots for rollback.
        List<Placement> placements = new ArrayList<>(positions.size());
        for (int i = 0; i < positions.size(); i++) {
            BlockPos pos = positions.get(i);
            BlockState oldState = world.getBlockState(pos);
            NbtCompound oldBeNbt = null;
            if (oldState.hasBlockEntity()) {
                BlockEntity oldBe = world.getBlockEntity(pos);
                if (oldBe != null) {
                    try {
                        oldBeNbt = oldBe.createNbtWithIdentifyingData(registries);
                    } catch (Throwable t) {
                        LOGGER.warn("Could not snapshot old block entity at {} before overwrite: {}", pos, t.toString());
                    }
                }
            }
            placements.add(new Placement(pos, oldState, newStates.get(i), oldState.isReplaceable(), oldBeNbt));
        }

        List<Placement> attempted = new ArrayList<>(placements.size());
        boolean placedOk = true;
        for (Placement placement : placements) {
            attempted.add(placement);
            if (!placement.replaceable()) {
                world.breakBlock(placement.pos(), true, player, 512);
            }
            if (!world.setBlockState(placement.pos(), placement.newState(), net.minecraft.block.Block.NOTIFY_ALL)) {
                placedOk = false;
                break;
            }
        }
        if (!placedOk) {
            rollback(world, attempted);
            error(player, "paste_failed", "world rejected block");
            return false;
        }

        if (blockEntityNbt != null) {
            boolean beOk = false;
            BlockEntity be = world.getBlockEntity(target);
            Identifier expectedId = Identifier.tryParse(blockEntityNbt.getString("id", ""));
            BlockEntityType<?> expectedType = expectedId == null ? null : Registries.BLOCK_ENTITY_TYPE.get(expectedId);
            if (be != null && expectedType != null && be.getType() == expectedType) {
                NbtCompound withPos = blockEntityNbt.copy();
                withPos.putInt("x", target.getX());
                withPos.putInt("y", target.getY());
                withPos.putInt("z", target.getZ());
                try (ErrorReporter.Logging logging = new ErrorReporter.Logging(LOGGER)) {
                    be.read(NbtReadView.create(logging, registries, withPos));
                    be.markDirty();
                    world.getChunkManager().markForUpdate(target);
                    beOk = true;
                } catch (Throwable t) {
                    LOGGER.warn("Failed to load pasted block entity at {}: {}", target, t.toString(), t);
                }
            }
            if (!beOk) {
                rollback(world, attempted);
                error(player, "be_failed");
                return false;
            }
        }

        if (costItem != null) {
            consumeItem(player, costItem, 1);
        }

        String displayName = payload.getString(WandData.DISPLAY_NAME, PrettyNames.pretty(Registries.BLOCK.getId(mainState.getBlock())));
        actionBarKey(player, PREFIX_MSG + "pasted_block", displayName);
        double cx = target.getX() + 0.5;
        double cy = target.getY() + 0.6;
        double cz = target.getZ() + 0.5;
        playSound(world, cx, cy, cz, SoundEvents.BLOCK_STONE_PLACE, 0.8F, 1.15F);
        world.spawnParticles(ParticleTypes.HAPPY_VILLAGER, cx, cy, cz, 10, 0.35, 0.35, 0.35, 0.04);
        if (partnerPos != null) {
            world.spawnParticles(ParticleTypes.HAPPY_VILLAGER, partnerPos.getX() + 0.5, partnerPos.getY() + 0.5, partnerPos.getZ() + 0.5,
                    6, 0.25, 0.25, 0.25, 0.03);
        }
        WandData.ensureModel(stack);
        return true;
    }

    private static BlockState normalizeForPaste(BlockState state) {
        if (state.getBlock() instanceof ChestBlock && state.contains(ChestBlock.CHEST_TYPE)
                && state.get(ChestBlock.CHEST_TYPE) != ChestType.SINGLE) {
            state = state.with(ChestBlock.CHEST_TYPE, ChestType.SINGLE);
        }
        return state;
    }

    private static BlockState rotateTowardPlayer(BlockState state, ServerPlayerEntity player) {
        if (state.contains(Properties.HORIZONTAL_FACING)) {
            Direction facing = player.getHorizontalFacing().getOpposite();
            return state.with(Properties.HORIZONTAL_FACING, facing);
        }
        return state;
    }

    private static boolean collidesWithPlayer(ServerWorld world, BlockPos pos, BlockState state, ServerPlayerEntity player) {
        VoxelShape shape = state.getCollisionShape(world, pos);
        if (shape.isEmpty()) {
            return false;
        }
        Box box = shape.getBoundingBox().offset(pos);
        return box.intersects(player.getBoundingBox());
    }

    private static boolean validateBlockEntityData(ServerWorld world, BlockPos target, BlockState state,
                                                   NbtCompound blockEntityNbt, RegistryWrapper.WrapperLookup registries) {
        String idString = blockEntityNbt.getString("id", "");
        Identifier beId = Identifier.tryParse(idString);
        BlockEntityType<?> type = beId == null ? null : Registries.BLOCK_ENTITY_TYPE.get(beId);
        if (type == null || !type.supports(state)) {
            return false;
        }
        if (FurnaceKeys.isFurnaceBlockEntityId(idString) && !FurnaceKeys.hasAllCoreKeys(blockEntityNbt)) {
            LOGGER.warn("Rejected furnace payload at {}: missing NBT keys {}", target, FurnaceKeys.missingCoreKeys(blockEntityNbt));
            return false;
        }
        NbtCompound atTarget = blockEntityNbt.copy();
        atTarget.putInt("x", target.getX());
        atTarget.putInt("y", target.getY());
        atTarget.putInt("z", target.getZ());
        try {
            BlockEntity check = BlockEntity.createFromNbt(target, state, atTarget, registries);
            return check != null;
        } catch (Throwable t) {
            LOGGER.warn("Rejected invalid block entity payload {} at {}: {}", idString, target, t.toString());
            return false;
        }
    }

    private static void rollback(ServerWorld world, List<Placement> placements) {
        for (int i = placements.size() - 1; i >= 0; i--) {
            Placement placement = placements.get(i);
            try {
                world.setBlockState(placement.pos(), placement.oldState(), net.minecraft.block.Block.NOTIFY_ALL);
                if (placement.oldBeNbt() != null) {
                    BlockEntity be = world.getBlockEntity(placement.pos());
                    if (be != null) {
                        try (ErrorReporter.Logging logging = new ErrorReporter.Logging(LOGGER)) {
                            be.read(NbtReadView.create(logging, world.getRegistryManager(), placement.oldBeNbt()));
                            be.markDirty();
                        }
                        world.getChunkManager().markForUpdate(placement.pos());
                    }
                }
            } catch (Throwable t) {
                LOGGER.warn("Rollback failed at {}: {}", placement.pos(), t.toString());
            }
        }
    }

    private static boolean isContainerBeNbt(NbtCompound nbt) {
        String id = nbt.getString("id", "");
        if (id.endsWith("chest") || id.endsWith("shulker_box")) {
            return true;
        }
        return switch (id) {
            case "minecraft:barrel", "minecraft:hopper", "minecraft:dispenser", "minecraft:dropper",
                 "minecraft:furnace", "minecraft:blast_furnace", "minecraft:smoker",
                 "minecraft:brewing_stand", "minecraft:crafter", "minecraft:chiseled_bookshelf",
                 "minecraft:decorated_pot" -> true;
            default -> false;
        };
    }

    // ------------------------------------------------------------------
    // ENTITY COPY
    // ------------------------------------------------------------------

    private static boolean copyEntity(ServerPlayerEntity player, ServerWorld world, ItemStack stack, Entity rawEntity, CprConfig cfg) {
        if (!cfg.allowEntities) {
            error(player, "entity_disabled");
            return false;
        }
        Entity entity = rawEntity;
        if (entity instanceof EnderDragonPart part) {
            entity = part.owner;
        }
        if (entity instanceof PlayerEntity) {
            error(player, "players");
            return false;
        }
        if (!entity.isAlive()) {
            error(player, "entity_unavailable");
            return false;
        }
        if (!cfg.allowBosses && isBossEntity(entity)) {
            error(player, "boss_disabled");
            return false;
        }
        Identifier typeId = EntityType.getId(entity.getType());
        if (typeId == null || entity.getType() == EntityType.PLAYER) {
            error(player, "entity_unavailable");
            return false;
        }

        NbtCompound rawSaved;
        try (ErrorReporter.Logging logging = new ErrorReporter.Logging(LOGGER)) {
            NbtWriteView view = NbtWriteView.create(logging, world.getRegistryManager());
            if (!entity.saveSelfData(view)) {
                error(player, "entity_unavailable");
                return false;
            }
            rawSaved = view.getNbt().copy();
        } catch (Throwable t) {
            LOGGER.warn("Failed to serialize entity {} at {}: {}", typeId, entity.getBlockPos(), t.toString(), t);
            error(player, "entity_unavailable");
            return false;
        }
        if (rawSaved == null || rawSaved.getString("id", "").isEmpty()) {
            error(player, "entity_unavailable");
            return false;
        }

        NbtCompound saved = EntitySanitizer.sanitizeForStorage(rawSaved);
        Identifier playerTypeId = EntityType.getId(EntityType.PLAYER);
        if (playerTypeId != null && EntitySanitizer.containsEntityType(saved, playerTypeId)) {
            error(player, "passenger_forbidden");
            return false;
        }
        if (!cfg.allowBosses && EntitySanitizer.containsBoss(saved)) {
            error(player, "boss_disabled");
            return false;
        }

        String customName = entity.getCustomName() != null ? entity.getCustomName().getString() : null;
        String baseName = PrettyNames.pretty(typeId);
        boolean baby = entity instanceof LivingEntity living && living.isBaby();
        String displayName = (customName != null && !customName.isBlank())
                ? customName
                : (baby ? "Baby " + baseName : baseName);

        List<String> details = new ArrayList<>();
        if (entity instanceof VillagerEntity villager) {
            Identifier professionId = Registries.VILLAGER_PROFESSION.getId(villager.getVillagerData().profession().value());
            if (professionId != null) {
                details.add(PrettyNames.pretty(professionId));
            }
            details.add("Lv " + villager.getVillagerData().level());
        }
        int passengerCount = Math.max(0, EntitySanitizer.countEntities(saved) - 1);
        if (passengerCount > 0) {
            details.add("+ " + passengerCount + (passengerCount == 1 ? " passenger" : " passengers"));
        }

        float width = sanitizeDimension(entity.getWidth(), 0.6F, 0.1F, 32.0F);
        float height = sanitizeDimension(entity.getHeight(), 1.8F, 0.1F, 64.0F);

        NbtCompound payload = new NbtCompound();
        payload.putString(WandData.ENTITY_TYPE, typeId.toString());
        payload.put(WandData.ENTITY_NBT, saved);
        payload.putString(WandData.DISPLAY_NAME, displayName);
        payload.putString(WandData.SUMMARY, String.join(", ", details));
        payload.putFloat(WandData.ENTITY_WIDTH, width);
        payload.putFloat(WandData.ENTITY_HEIGHT, height);
        payload.putInt(WandData.ENTITY_PASSENGER_COUNT, passengerCount);
        payload.putInt(WandData.SIZE_BYTES, 0);
        long size = NbtSize.measure(payload, cfg.maxPayloadBytes);
        if (size > cfg.maxPayloadBytes) {
            error(player, "too_large", size, cfg.maxPayloadBytes);
            return false;
        }
        payload.putInt(WandData.SIZE_BYTES, (int) Math.min(Integer.MAX_VALUE, size));

        WandData.setEntityPayload(stack, payload);
        actionBarKey(player, PREFIX_MSG + "copied_entity", displayName);
        double cx = entity.getX();
        double cy = entity.getY() + Math.max(0.2, height * 0.5);
        double cz = entity.getZ();
        playSound(world, cx, cy, cz, SoundEvents.BLOCK_AMETHYST_BLOCK_CHIME, 0.65F, 1.25F);
        world.spawnParticles(ParticleTypes.ENCHANT, cx, cy, cz, 16, 0.4, 0.4, 0.4, 0.05);
        return true;
    }

    private static float sanitizeDimension(float value, float fallback, float min, float max) {
        if (!Float.isFinite(value) || value <= 0.0F) {
            return fallback;
        }
        return Math.max(min, Math.min(max, value));
    }

    private static boolean isBossEntity(Entity entity) {
        return entity instanceof EnderDragonEntity
                || entity instanceof WitherEntity
                || entity instanceof WardenEntity
                || entity instanceof EnderDragonPart;
    }

    // ------------------------------------------------------------------
    // ENTITY PASTE
    // ------------------------------------------------------------------

    private static boolean pasteEntity(ServerPlayerEntity player, ServerWorld world, ItemStack stack,
                                       BlockPos clicked, Direction side, BlockPos target, CprConfig cfg) {
        NbtCompound payload = WandData.getEntityPayload(stack);
        if (payload == null) {
            error(player, "no_entity_payload");
            return false;
        }
        if (!cfg.allowEntities) {
            error(player, "entity_disabled");
            return false;
        }
        if (NbtSize.measure(payload, cfg.maxPayloadBytes) > cfg.maxPayloadBytes) {
            error(player, "too_large_wand", cfg.maxPayloadBytes);
            return false;
        }

        String typeString = payload.getString(WandData.ENTITY_TYPE, "");
        Identifier typeId = Identifier.tryParse(typeString);
        EntityType<?> declaredType = typeId == null ? null : Registries.ENTITY_TYPE.get(typeId);
        if (declaredType == null) {
            error(player, "invalid_payload");
            return false;
        }

        NbtCompound nbt = payload.getCompound(WandData.ENTITY_NBT).filter(c -> !c.isEmpty()).map(NbtCompound::copy).orElse(null);
        if (nbt == null) {
            error(player, "invalid_payload");
            return false;
        }
        Identifier rootNbtId = Identifier.tryParse(nbt.getString("id", ""));
        EntityType<?> rootType = rootNbtId == null ? null : Registries.ENTITY_TYPE.get(rootNbtId);
        if (rootType == null || rootType != declaredType) {
            error(player, "invalid_payload");
            return false;
        }

        Identifier playerTypeId = EntityType.getId(EntityType.PLAYER);
        if (declaredType == EntityType.PLAYER || (playerTypeId != null && EntitySanitizer.containsEntityType(nbt, playerTypeId))) {
            error(player, "players");
            return false;
        }
        nbt = EntitySanitizer.sanitizeForStorage(nbt);
        Identifier resolvedRootId = EntityType.getId(declaredType);
        if (resolvedRootId == null) {
            error(player, "invalid_payload");
            return false;
        }
        if (!cfg.allowBosses && (EntitySanitizer.isBossId(resolvedRootId.toString()) || EntitySanitizer.containsBoss(nbt))) {
            error(player, "boss_disabled");
            return false;
        }

        int totalEntities = EntitySanitizer.countEntities(nbt);
        if (totalEntities <= 0) {
            error(player, "invalid_payload");
            return false;
        }

        String displayName = payload.getString(WandData.DISPLAY_NAME, PrettyNames.pretty(resolvedRootId));
        if (!world.isInBuildLimit(target) || !world.getWorldBorder().contains(target)) {
            error(player, "out_of_bounds");
            return false;
        }
        if (!world.isPosLoaded(target)) {
            error(player, "chunk_unloaded");
            return false;
        }
        if (!world.canEntityModifyAt(player, target)) {
            error(player, "protected");
            return false;
        }

        float width = sanitizeDimension(payload.getFloat(WandData.ENTITY_WIDTH, declaredType.getWidth()), declaredType.getWidth(), 0.1F, 32.0F);
        float height = sanitizeDimension(payload.getFloat(WandData.ENTITY_HEIGHT, declaredType.getHeight()), declaredType.getHeight(), 0.1F, 64.0F);
        Vec3d spawnPos = findEntitySpawnPos(world, clicked, side, target, width, height);
        if (spawnPos == null) {
            error(player, "no_space", displayName);
            return false;
        }

        BlockPos spawnBlockPos = BlockPos.ofFloored(spawnPos.x, spawnPos.y, spawnPos.z);
        if (!world.isPosLoaded(spawnBlockPos)) {
            error(player, "chunk_unloaded");
            return false;
        }
        if (!world.canEntityModifyAt(player, spawnBlockPos)) {
            error(player, "protected");
            return false;
        }
        ChunkPos chunkPos = new ChunkPos(spawnBlockPos);
        int existing = countEntitiesInChunk(world, chunkPos);
        if (existing + totalEntities > cfg.maxEntitiesPerChunk) {
            error(player, "entity_limit", cfg.maxEntitiesPerChunk);
            return false;
        }

        Item eggItem = null;
        if (cfg.consumeItemsInSurvival && !player.isInCreativeMode()) {
            SpawnEggItem egg = SpawnEggItem.forEntity(declaredType);
            if (egg != null) {
                if (countItem(player, egg) < 1) {
                    error(player, "insufficient_item", 1, PrettyNames.pretty(Registries.ITEM.getId(egg)));
                    return false;
                }
                eggItem = egg;
            }
        }

        Entity loaded;
        try {
            loaded = EntityType.loadEntityWithPassengers(nbt, world, SpawnReason.SPAWN_ITEM_USE, entity -> {
                if (entity instanceof PlayerEntity) {
                    return null;
                }
                if (!cfg.allowBosses && isBossEntity(entity)) {
                    return null;
                }
                entity.setUuid(UuidRewrite.freshUuid());
                EntitySanitizer.postLoad(entity);
                if (entity instanceof Leashable leashable && leashable.isLeashed()) {
                    leashable.detachLeashWithoutDrop();
                }
                return entity;
            });
        } catch (Throwable t) {
            LOGGER.warn("Failed to deserialize pasted entity {}: {}", resolvedRootId, t.toString(), t);
            loaded = null;
        }
        if (loaded == null) {
            error(player, "spawn_failed", displayName);
            return false;
        }
        if (loaded instanceof PlayerEntity || loaded.getType() != declaredType) {
            loaded.discard();
            error(player, "spawn_failed", displayName);
            return false;
        }

        float yaw = loaded.getYaw();
        float pitch = loaded.getPitch();
        loaded.refreshPositionAndAngles(spawnPos.x, spawnPos.y, spawnPos.z, yaw, pitch);
        if (!world.spawnNewEntityAndPassengers(loaded)) {
            loaded.discard();
            error(player, "spawn_failed", displayName);
            return false;
        }

        if (eggItem != null) {
            consumeItem(player, eggItem, 1);
        }

        actionBarKey(player, PREFIX_MSG + "pasted_entity", displayName);
        playSound(world, spawnPos.x, spawnPos.y + Math.max(0.3, height * 0.5), spawnPos.z,
                SoundEvents.ENTITY_EXPERIENCE_ORB_PICKUP, 0.65F, 1.1F);
        world.spawnParticles(ParticleTypes.HAPPY_VILLAGER, spawnPos.x, spawnPos.y + height * 0.5, spawnPos.z,
                12, Math.max(0.25, width * 0.35), Math.max(0.25, height * 0.3), Math.max(0.25, width * 0.35), 0.04);
        WandData.ensureModel(stack);
        return true;
    }

    private static Vec3d findEntitySpawnPos(ServerWorld world, BlockPos clicked, Direction side, BlockPos target, float width, float height) {
        // Face center of the clicked block, then offset horizontally into the adjacent target cell by the
        // copied entity's half-width when it is wider than one block, so it never clips into the clicked wall.
        double x = target.getX() + 0.5;
        double z = target.getZ() + 0.5;
        if (side.getOffsetY() == 0 && width > 1.0F) {
            double push = width / 2.0 - 0.5 + 0.05;
            x += side.getOffsetX() * push;
            z += side.getOffsetZ() * push;
        }
        double halfWidth = width / 2.0;
        double baseY = target.getY();
        for (int attempt = 0; attempt <= 8; attempt++) {
            double feetY = baseY + attempt * 0.5;
            Box box = new Box(x - halfWidth, feetY, z - halfWidth, x + halfWidth, feetY + height, z + halfWidth);
            if (box.minY < world.getBottomY() || box.maxY > world.getTopYInclusive() + 1.0) {
                continue;
            }
            if (!world.isSpaceEmpty(box)) {
                continue;
            }
            return new Vec3d(x, feetY, z);
        }
        return null;
    }

    private static int countEntitiesInChunk(ServerWorld world, ChunkPos chunk) {
        Box box = new Box(chunk.getStartX(), world.getBottomY(), chunk.getStartZ(),
                chunk.getStartX() + 16.0, world.getTopYInclusive() + 1.0, chunk.getStartZ() + 16.0);
        List<Entity> entities = world.getEntitiesByClass(Entity.class, box, entity -> entity.getChunkPos().equals(chunk));
        return entities.size();
    }

    // ------------------------------------------------------------------
    // CLEAR
    // ------------------------------------------------------------------

    private static boolean clearWandInternal(ServerPlayerEntity player, ServerWorld world, ItemStack stack, CprConfig cfg, boolean complainIfEmpty) {
        boolean hasAnything = WandData.getMode(stack) != WandMode.COPY
                || WandData.hasBlockPayload(stack)
                || WandData.hasEntityPayload(stack);
        if (!hasAnything) {
            if (complainIfEmpty) {
                error(player, "nothing_to_clear");
            }
            return false;
        }
        WandData.clearWand(stack);
        actionBarKey(player, PREFIX_MSG + "cleared");
        double x = player.getX();
        double y = player.getY() + 1.0;
        double z = player.getZ();
        playSound(world, x, y, z, SoundEvents.UI_BUTTON_CLICK.value(), 0.5F, 0.8F);
        world.spawnParticles(ParticleTypes.CLOUD, x, y, z, 8, 0.3, 0.3, 0.3, 0.02);
        return true;
    }

    // ------------------------------------------------------------------
    // Survival item cost helpers
    // ------------------------------------------------------------------

    private static int countItem(ServerPlayerEntity player, Item item) {
        PlayerInventory inventory = player.getInventory();
        int count = 0;
        for (int i = 0; i < inventory.size(); i++) {
            ItemStack stack = inventory.getStack(i);
            if (!stack.isEmpty() && stack.isOf(item)) {
                count += stack.getCount();
            }
        }
        return count;
    }

    private static boolean consumeItem(ServerPlayerEntity player, Item item, int amount) {
        PlayerInventory inventory = player.getInventory();
        int remaining = amount;
        for (int i = 0; i < inventory.size() && remaining > 0; i++) {
            ItemStack stack = inventory.getStack(i);
            if (!stack.isEmpty() && stack.isOf(item)) {
                int take = Math.min(remaining, stack.getCount());
                inventory.removeStack(i, take);
                remaining -= take;
            }
        }
        return remaining == 0;
    }
}
