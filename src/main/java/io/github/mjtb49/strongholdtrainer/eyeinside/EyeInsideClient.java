package io.github.mjtb49.strongholdtrainer.eyeinside;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

public class EyeInsideClient implements ClientModInitializer {
    private static final Logger LOGGER = LogManager.getLogger();

    @Override
    public void onInitializeClient() {
        LOGGER.info("Eye Inside integration skeleton active; root={}",
                FabricLoader.getInstance().getGameDir().resolve(".eye_inside"));
    }
}
