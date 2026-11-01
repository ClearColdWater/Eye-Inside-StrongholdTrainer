package io.github.mjtb49.strongholdtrainer.api;

import io.github.mjtb49.strongholdtrainer.path.StrongholdPath;

public interface MinecraftServerAccessor {
    void refreshRooms();
    StrongholdPath getCurrentPath();
    boolean canResetStronghold();
    void resetCurrentStronghold();
}
