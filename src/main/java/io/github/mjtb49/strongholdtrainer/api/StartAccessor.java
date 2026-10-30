package io.github.mjtb49.strongholdtrainer.api;

import net.minecraft.structure.StrongholdGenerator;

public interface StartAccessor {
    int getYOffset();
    boolean hasBeenRouted();
    void setHasBeenRouted(boolean hasBeenRouted);
    long getWorldSeed();
    int getChunkX();
    int getChunkZ();

    StrongholdGenerator.Start getStart();
}
