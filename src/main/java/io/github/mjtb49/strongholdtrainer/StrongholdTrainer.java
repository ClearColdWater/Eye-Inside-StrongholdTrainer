package io.github.mjtb49.strongholdtrainer;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import io.github.mjtb49.strongholdtrainer.map.SightTuner;
import io.github.mjtb49.strongholdtrainer.ml.StrongholdMachineLearning;
import io.github.mjtb49.strongholdtrainer.render.*;
import io.github.mjtb49.strongholdtrainer.stats.StrongholdTrainerStats;
import io.github.mjtb49.strongholdtrainer.util.OptionTracker;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import io.github.mjtb49.strongholdtrainer.ml.NativeCache;
import java.nio.file.Path;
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
    private static String nativeStatus = "Native models are not loaded.";

    public static String nativeStatus() {
        return nativeStatus;
    }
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
            nativeStatus = "This JAR has no Native models for " + os + " " + arch + ".";
            LOGGER.info(nativeStatus + " Eye Belief remains enabled.");
            return;
        }
        Path cache = null;
        try {
            if (platform.equals("windows")) {
                Path home = Path.of(System.getProperty("user.home"));
                cache = NativeCache.select(FabricLoader.getInstance().getGameDir(), home.toFile().getUsableSpace());
                if (cache != null) LOGGER.info("Low disk space in user home. Loading Native libraries from {}", cache);
            }
            System.setProperty("org.bytedeco.javacpp.maxphysicalbytes", "0");
            System.setProperty("org.bytedeco.javacpp.maxbytes", "0");
            StrongholdMachineLearning.init("models/model2.zip", "models/rnn.zip", "models/rnn_4.zip",
                    "models/rl_rnn_2.2.zip", "models/rl_rnn_2.3.zip", "models/rl_rnn_3.zip");
            ML_DISABLED = false;
        } catch (RuntimeException | LinkageError error) {
            nativeStatus = "Native model loading failed. Check disk space and logs/latest.log for details.";
            LOGGER.warn("Native models unavailable. Eye Belief remains enabled.", error);
        } finally {
            NativeCache.restore(cache);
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

            if (!SightTuner.renderMarker() && cuboidRendererGroup != null && (OptionTracker.getBoolean(OptionTracker.Option.HINTS) || IS_REVIEWING)) {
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
