package com.copypasterepeat.item;

import com.copypasterepeat.config.CprConfig;
import com.copypasterepeat.wand.CopyPasteService;
import com.copypasterepeat.wand.WandData;
import com.copypasterepeat.wand.WandMode;
import java.util.function.Consumer;
import net.minecraft.component.type.TooltipDisplayComponent;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.ItemUsageContext;
import net.minecraft.item.tooltip.TooltipType;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Formatting;
import net.minecraft.util.Hand;
import net.minecraft.world.World;

/**
 * The Copy & Paste Wand item. All mutation logic lives in {@link CopyPasteService}; the overrides here
 * are server-side fallbacks for direct callers. Normal player interactions are intercepted first by
 * Fabric UseBlockCallback / UseEntityCallback / UseItemCallback so container/villager GUIs never open.
 */
public class CopyPasteWandItem extends Item {
    public CopyPasteWandItem(Item.Settings settings) {
        super(settings);
    }

    @Override
    public ActionResult useOnBlock(ItemUsageContext context) {
        if (context.getWorld().isClient()) {
            return ActionResult.PASS;
        }
        return CopyPasteService.handleFallbackUseOnBlock(context);
    }

    @Override
    public ActionResult useOnEntity(ItemStack stack, PlayerEntity user, LivingEntity entity, Hand hand) {
        if (user.getEntityWorld().isClient()) {
            return ActionResult.PASS;
        }
        return CopyPasteService.handleFallbackUseOnEntity(stack, user, entity, hand);
    }

    @Override
    public ActionResult use(World world, PlayerEntity user, Hand hand) {
        if (world.isClient()) {
            return ActionResult.PASS;
        }
        return CopyPasteService.handleFallbackUseAir(user.getStackInHand(hand), world, user, hand);
    }

    @Override
    public void appendTooltip(ItemStack stack, Item.TooltipContext context, TooltipDisplayComponent displayComponent,
                              Consumer<Text> textConsumer, TooltipType type) {
        WandMode mode = WandData.getMode(stack);
        textConsumer.accept(Text.translatable("tooltip.copy_paste_repeat.mode", Text.translatable(mode.tooltipKey()))
                .formatted(Formatting.AQUA));

        NbtCompound payload = WandData.getActivePayload(stack);
        if (payload == null) {
            textConsumer.accept(Text.translatable("tooltip.copy_paste_repeat.stored.empty").formatted(Formatting.GRAY));
        } else {
            String name = payload.getString(WandData.DISPLAY_NAME, "?");
            String summary = payload.getString(WandData.SUMMARY, "");
            Text detail = summary.isBlank()
                    ? Text.literal(name)
                    : Text.translatable("tooltip.copy_paste_repeat.stored.detail", name, summary);
            textConsumer.accept(Text.translatable("tooltip.copy_paste_repeat.stored", detail).formatted(Formatting.GOLD));
            int size = payload.getInt(WandData.SIZE_BYTES, 0);
            textConsumer.accept(Text.translatable("tooltip.copy_paste_repeat.payload", size, CprConfig.get().maxPayloadBytes)
                    .formatted(Formatting.DARK_GRAY));
        }

        String hintKey = switch (mode) {
            case COPY -> "tooltip.copy_paste_repeat.hint.copy";
            case PASTE_BLOCK -> "tooltip.copy_paste_repeat.hint.paste_block";
            case PASTE_ENTITY -> "tooltip.copy_paste_repeat.hint.paste_entity";
        };
        textConsumer.accept(Text.translatable(hintKey).formatted(Formatting.DARK_GRAY, Formatting.ITALIC));
    }
}
