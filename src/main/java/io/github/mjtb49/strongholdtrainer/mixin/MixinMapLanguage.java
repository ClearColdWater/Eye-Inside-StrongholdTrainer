package io.github.mjtb49.strongholdtrainer.mixin;

import io.github.mjtb49.strongholdtrainer.map.MapControls;
import net.minecraft.client.resource.language.LanguageDefinition;
import net.minecraft.client.resource.language.TranslationStorage;
import net.minecraft.resource.ResourceManager;
import net.minecraft.util.Language;
import org.apache.logging.log4j.LogManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import java.io.IOException;
import java.util.List;
import java.util.Map;

@Mixin(TranslationStorage.class)
public class MixinMapLanguage {
    // Standalone Fabric Loader does not mount mod assets. Seed the vanilla language
    // table before packs load, so pack translations can still override these defaults.
    @ModifyVariable(method = "load(Lnet/minecraft/resource/ResourceManager;Ljava/util/List;)Lnet/minecraft/client/resource/language/TranslationStorage;",
            at = @At("STORE"), ordinal = 0)
    private static Map<String, String> loadMapLanguage(Map<String, String> entries, ResourceManager resources,
                                                       List<LanguageDefinition> languages) {
        for (LanguageDefinition language : languages) {
            String code = language.getCode();
            if (!code.equals("en_us") && !code.equals("zh_cn")) continue;
            String file = "/assets/stronghold-trainer/lang/" + code + ".json";
            try (var stream = MapControls.class.getResourceAsStream(file)) {
                if (stream != null) Language.load(stream, entries::put);
            } catch (IOException e) {
                LogManager.getLogger("StrongholdTrainer").warn("Failed to load {}", file, e);
            }
        }
        return entries;
    }
}
