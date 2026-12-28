package io.github.mjtb49.strongholdtrainer;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import io.github.mjtb49.strongholdtrainer.ml.StrongholdMachineLearning;
import io.github.mjtb49.strongholdtrainer.render.*;
import io.github.mjtb49.strongholdtrainer.stats.StrongholdTrainerStats;
import io.github.mjtb49.strongholdtrainer.util.OptionTracker;
import net.fabricmc.api.ModInitializer;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.Locale;

public class StrongholdTrainer implements ModInitializer  {

    public static final String modID = "stronghold-trainer";
    private static final Logger LOGGER = LogManager.getLogger();

    static RendererGroup<Cuboid> cuboidRendererGroup = new RendererGroup<>(1, RendererGroup.RenderOption.RENDER_FRONT);
    static RendererGroup<Cuboid> doorRendererGroup = new RendererGroup<>(6, RendererGroup.RenderOption.RENDER_FRONT);
    static RendererGroup<Line> playerTracerGroup = new RendererGroup<>(20 * 60 * 5, RendererGroup.RenderOption.RENDER_BACK);

    public static boolean ML_DISABLED = true;
    public static boolean IS_REVIEWING = false;

    static public void submitRoom(Cuboid cuboid) {
        cuboidRendererGroup.addRenderer(cuboid);
    }
    static public void submitDoor(Cuboid cuboid) {
        doorRendererGroup.addRenderer(cuboid);
    }
    static public void submitPlayerLine(Line line) {
        playerTracerGroup.addRenderer(line);
    }

    private static void initializeNative() {
        String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String platform = os.startsWith("windows") ? "windows"
                : os.startsWith("linux") ? "linux" : os.startsWith("mac") ? "macosx" : null;
        if (!(arch.equals("x86_64") || arch.equals("amd64")) || platform == null
                || StrongholdTrainer.class.getResource("/org/tensorflow/internal/c_api/"
                        + platform + "-x86_64/" + System.mapLibraryName("jnitensorflow")) == null) {
            LOGGER.info("Native models unavailable for {} {}. Eye Belief remains enabled.", os, arch);
            return;
        }
        try {
            System.setProperty("org.bytedeco.javacpp.maxphysicalbytes", "0");
            System.setProperty("org.bytedeco.javacpp.maxbytes", "0");
            StrongholdMachineLearning.init("models/model2.zip", "models/rnn.zip", "models/rnn_4.zip",
                    "models/rl_rnn_2.2.zip", "models/rl_rnn_2.3.zip", "models/rl_rnn_3.zip");
            ML_DISABLED = false;
        } catch (RuntimeException | LinkageError error) {
            LOGGER.warn("Native models unavailable. Eye Belief remains enabled.", error);
        }
    }

    @Override
    public void onInitialize() {
        OptionTracker.init();
        StrongholdTrainerStats.register();
        initializeNative();

        RenderQueue.get().add("hand", matrixStack -> {
            RenderSystem.pushMatrix();
            RenderSystem.multMatrix(matrixStack.peek().getModel());
            GlStateManager.disableTexture();
            GlStateManager.disableDepthTest();
            RenderSystem.defaultBlendFunc();

            if (cuboidRendererGroup != null && (OptionTracker.getBoolean(OptionTracker.Option.HINTS) || IS_REVIEWING)) {
                doorRendererGroup.render();
                cuboidRendererGroup.render();
                GlStateManager.enableBlend();
                if (OptionTracker.getBoolean(OptionTracker.Option.TRACE))
                    playerTracerGroup.render();
                GlStateManager.disableBlend();
                TextRenderer.render();
            }

            RenderSystem.popMatrix();

        });
    }

    public static void clearAll() {
        cuboidRendererGroup.clear();
        playerTracerGroup.clear();
        doorRendererGroup.clear();
        TextRenderer.clear();
    }

    public static void clearDoors() {
        doorRendererGroup.clear();
    }

}
