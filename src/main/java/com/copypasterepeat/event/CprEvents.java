package com.copypasterepeat.event;

import com.copypasterepeat.item.ModItems;
import com.copypasterepeat.wand.CopyPasteService;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.item.ItemStack;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.ActionResult;

/**
 * Early interaction hooks. On the client every handler returns PASS so the vanilla interaction packet
 * is sent; on the server the handler runs before vanilla block/entity/item use and cancels it by
 * returning SUCCESS. This is what makes Shift+Right-Click on villagers/chests/horses copy instead of
 * opening their GUI.
 */
public final class CprEvents {
    private CprEvents() {
    }

    public static void register() {
        UseBlockCallback.EVENT.register((player, world, hand, hitResult) -> {
            if (world.isClient() || !(player instanceof ServerPlayerEntity serverPlayer) || !(world instanceof ServerWorld)) {
                return ActionResult.PASS;
            }
            ItemStack stack = serverPlayer.getStackInHand(hand);
            if (!ModItems.isWand(stack)) {
                return ActionResult.PASS;
            }
            return CopyPasteService.handleUseBlock(serverPlayer, hand, stack, hitResult);
        });

        UseEntityCallback.EVENT.register((player, world, hand, entity, hitResult) -> {
            if (world.isClient() || !(player instanceof ServerPlayerEntity serverPlayer) || !(world instanceof ServerWorld)) {
                return ActionResult.PASS;
            }
            ItemStack stack = serverPlayer.getStackInHand(hand);
            if (!ModItems.isWand(stack)) {
                return ActionResult.PASS;
            }
            return CopyPasteService.handleUseEntity(serverPlayer, hand, stack, entity);
        });

        UseItemCallback.EVENT.register((player, world, hand) -> {
            if (world.isClient() || !(player instanceof ServerPlayerEntity serverPlayer) || !(world instanceof ServerWorld)) {
                return ActionResult.PASS;
            }
            ItemStack stack = serverPlayer.getStackInHand(hand);
            if (!ModItems.isWand(stack)) {
                return ActionResult.PASS;
            }
            return CopyPasteService.handleUseAir(serverPlayer, hand, stack);
        });
    }
}
