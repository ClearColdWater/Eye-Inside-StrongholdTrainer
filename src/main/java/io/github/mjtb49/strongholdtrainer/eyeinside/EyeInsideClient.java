package io.github.mjtb49.strongholdtrainer.eyeinside;

import io.github.mjtb49.strongholdtrainer.util.OptionTracker;
import net.fabricmc.api.ClientModInitializer;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

public class EyeInsideClient implements ClientModInitializer {
    private static final Logger LOGGER = LogManager.getLogger();

    @Override
    public void onInitializeClient() {
        OptionTracker.init();
        EyeInsideRuntime.get().initialize();
        LOGGER.info("Eye Inside Next runtime directory {}",
                EyeInsideRuntime.get().getRoot());
    }
}
