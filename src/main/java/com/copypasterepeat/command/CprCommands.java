package com.copypasterepeat.command;

import com.copypasterepeat.config.CprConfig;
import com.copypasterepeat.item.ModItems;
import com.copypasterepeat.wand.CopyPasteService;
import com.copypasterepeat.wand.WandData;
import com.copypasterepeat.wand.WandMode;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.command.CommandRegistryAccess;
import net.minecraft.command.argument.EntityArgumentType;
import net.minecraft.entity.ItemEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;

public final class CprCommands {
    private CprCommands() {
    }

    public static void register(CommandDispatcher<ServerCommandSource> dispatcher, CommandRegistryAccess registryAccess,
                                CommandManager.RegistrationEnvironment environment) {
        dispatcher.register(CommandManager.literal("cpr")
                .then(CommandManager.literal("give")
                        .requires(CommandManager.requirePermissionLevel(CommandManager.GAMEMASTERS_CHECK))
                        .executes(context -> give(context.getSource(), context.getSource().getPlayerOrThrow()))
                        .then(CommandManager.argument("player", EntityArgumentType.player())
                                .executes(context -> give(context.getSource(), EntityArgumentType.getPlayer(context, "player")))))
                .then(CommandManager.literal("clear")
                        .executes(context -> clear(context.getSource())))
                .then(CommandManager.literal("status")
                        .executes(context -> status(context.getSource())))
                .then(CommandManager.literal("mode")
                        .then(CommandManager.literal("copy").executes(context -> mode(context.getSource(), WandMode.COPY)))
                        .then(CommandManager.literal("paste_block").executes(context -> mode(context.getSource(), WandMode.PASTE_BLOCK)))
                        .then(CommandManager.literal("paste_entity").executes(context -> mode(context.getSource(), WandMode.PASTE_ENTITY))))
                .then(CommandManager.literal("config")
                        .requires(CommandManager.requirePermissionLevel(CommandManager.GAMEMASTERS_CHECK))
                        .executes(context -> configList(context.getSource()))
                        .then(CommandManager.argument("key", StringArgumentType.word())
                                .suggests((context, builder) -> {
                                    for (String key : CprConfig.KEYS) {
                                        builder.suggest(key);
                                    }
                                    return builder.buildFuture();
                                })
                                .then(CommandManager.argument("value", StringArgumentType.word())
                                        .suggests((context, builder) -> {
                                            String key = StringArgumentType.getString(context, "key");
                                            CprConfig config = CprConfig.get();
                                            if (config.isBooleanKey(key)) {
                                                builder.suggest("true");
                                                builder.suggest("false");
                                            } else if (CprConfig.KEYS.contains(key)) {
                                                builder.suggest(config.describeValue(key));
                                            }
                                            return builder.buildFuture();
                                        })
                                        .executes(context -> configSet(context.getSource(),
                                                StringArgumentType.getString(context, "key"),
                                                StringArgumentType.getString(context, "value")))))));
    }

    private static int give(ServerCommandSource source, ServerPlayerEntity target) {
        ItemStack stack = new ItemStack(ModItems.WAND);
        WandData.ensureModel(stack);
        if (!target.getInventory().insertStack(stack) || !stack.isEmpty()) {
            ItemEntity drop = target.dropItem(stack, false);
            if (drop != null) {
                drop.resetPickupDelay();
                drop.setOwner(target.getUuid());
            }
        }
        boolean self = target == source.getPlayer();
        if (!self) {
            target.sendMessage(Text.translatable("command.copy_paste_repeat.give.self"), false);
        }
        source.sendFeedback(() -> Text.translatable(self ? "command.copy_paste_repeat.give.self" : "command.copy_paste_repeat.give.other",
                target.getDisplayName()), true);
        return 1;
    }

    private static int clear(ServerCommandSource source) {
        ServerPlayerEntity player = source.getPlayer();
        if (player == null) {
            source.sendError(Text.translatable("command.copy_paste_repeat.players_only"));
            return 0;
        }
        ItemStack wand = CopyPasteService.findWand(player);
        if (wand.isEmpty()) {
            source.sendError(Text.translatable("command.copy_paste_repeat.clear.none", player.getDisplayName()));
            return 0;
        }
        CopyPasteService.clearWandWithFeedback(player, wand);
        source.sendFeedback(() -> Text.translatable("command.copy_paste_repeat.clear.done", player.getDisplayName()), false);
        return 1;
    }

    private static int status(ServerCommandSource source) {
        ServerPlayerEntity player = source.getPlayer();
        if (player == null) {
            source.sendError(Text.translatable("command.copy_paste_repeat.players_only"));
            return 0;
        }
        ItemStack wand = CopyPasteService.findWand(player);
        WandMode mode = wand.isEmpty() ? WandMode.COPY : WandData.getMode(wand);
        String stored = wand.isEmpty() ? null : CopyPasteService.describeStored(wand);
        CprConfig config = CprConfig.get();
        source.sendFeedback(() -> Text.translatable("command.copy_paste_repeat.status.header"), false);
        source.sendFeedback(() -> Text.translatable("command.copy_paste_repeat.status.mode", Text.translatable(mode.tooltipKey())), false);
        if (stored == null) {
            source.sendFeedback(() -> Text.translatable("command.copy_paste_repeat.status.empty"), false);
        } else {
            source.sendFeedback(() -> Text.translatable("command.copy_paste_repeat.status.stored", stored), false);
        }
        source.sendFeedback(() -> Text.translatable("command.copy_paste_repeat.status.config", config.describeAll()), false);
        source.sendFeedback(() -> Text.translatable("command.copy_paste_repeat.status.keys", String.join(", ", CprConfig.KEYS)), false);
        return 1;
    }

    private static int mode(ServerCommandSource source, WandMode mode) {
        ServerPlayerEntity player = source.getPlayer();
        if (player == null) {
            source.sendError(Text.translatable("command.copy_paste_repeat.players_only"));
            return 0;
        }
        ItemStack wand = CopyPasteService.findWand(player);
        if (wand.isEmpty()) {
            source.sendError(Text.translatable("command.copy_paste_repeat.no_wand"));
            return 0;
        }
        if (mode == WandMode.COPY) {
            WandData.clearWand(wand);
            source.sendFeedback(() -> Text.translatable("command.copy_paste_repeat.mode.set", Text.translatable(mode.tooltipKey())), false);
            return 1;
        }
        if (!WandData.setMode(wand, mode)) {
            source.sendError(Text.translatable(mode == WandMode.PASTE_BLOCK
                    ? "command.copy_paste_repeat.mode.missing_block"
                    : "command.copy_paste_repeat.mode.missing_entity"));
            return 0;
        }
        source.sendFeedback(() -> Text.translatable("command.copy_paste_repeat.mode.set", Text.translatable(mode.tooltipKey())), false);
        return 1;
    }

    private static int configList(ServerCommandSource source) {
        CprConfig config = CprConfig.get();
        source.sendFeedback(() -> Text.translatable("command.copy_paste_repeat.status.config", config.describeAll()), false);
        source.sendFeedback(() -> Text.translatable("command.copy_paste_repeat.status.keys", String.join(", ", CprConfig.KEYS)), false);
        return 1;
    }

    private static int configSet(ServerCommandSource source, String key, String value) {
        CprConfig.UpdateResult result = CprConfig.get().setValue(key, value);
        switch (result.status()) {
            case OK -> {
                source.sendFeedback(() -> Text.translatable("command.copy_paste_repeat.config.updated", key, result.message()), true);
                return 1;
            }
            case UNKNOWN_KEY -> {
                source.sendError(Text.translatable("command.copy_paste_repeat.config.unknown", key)
                        .append(Text.literal(" "))
                        .append(Text.translatable("command.copy_paste_repeat.status.keys", String.join(", ", CprConfig.KEYS))));
                return 0;
            }
            default -> {
                source.sendError(Text.translatable("command.copy_paste_repeat.config.invalid", key, result.message()));
                return 0;
            }
        }
    }
}
