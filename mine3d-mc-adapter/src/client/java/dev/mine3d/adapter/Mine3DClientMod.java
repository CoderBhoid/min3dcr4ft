package dev.mine3d.adapter;

import net.fabricmc.api.ClientModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class Mine3DClientMod implements ClientModInitializer {
    private static final Logger LOGGER = LoggerFactory.getLogger(Mine3DMod.MOD_ID + "-client");
    private final Mine3DClientRuntime runtime = new Mine3DClientRuntime();

    @Override
    public void onInitializeClient() {
        runtime.start();
        LOGGER.info("Initialized {} client adapter", Mine3DMod.MOD_ID);
    }
}
