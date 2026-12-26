package dev.mine3d.adapter;

import net.fabricmc.api.ModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class Mine3DMod implements ModInitializer {
    public static final String MOD_ID = "mine3d";
    private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    @Override
    public void onInitialize() {
        LOGGER.info("Initialized {} common adapter", MOD_ID);
    }
}
