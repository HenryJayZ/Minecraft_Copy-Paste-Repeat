package com.copypasterepeat;

import com.copypasterepeat.command.CprCommands;
import com.copypasterepeat.config.CprConfig;
import com.copypasterepeat.event.CprEvents;
import com.copypasterepeat.item.ModItems;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class CopyPasteRepeatMod implements ModInitializer {
    public static final String MOD_ID = "copy_paste_repeat";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    @Override
    public void onInitialize() {
        CprConfig.load();
        ModItems.register();
        CprEvents.register();
        CommandRegistrationCallback.EVENT.register(CprCommands::register);
        LOGGER.info("Copy&Paste&Repeat initialized (wand={}, config payload limit={} bytes)",
                ModItems.WAND_ID, CprConfig.get().maxPayloadBytes);
    }
}
