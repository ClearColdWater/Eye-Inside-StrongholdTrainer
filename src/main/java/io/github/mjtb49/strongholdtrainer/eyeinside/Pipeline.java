package io.github.mjtb49.strongholdtrainer.eyeinside;

import io.github.mjtb49.strongholdtrainer.StrongholdTrainer;
import io.github.mjtb49.strongholdtrainer.util.OptionTracker;

public enum Pipeline {
    NATIVE("native", "StrongholdTrainer Native"),
    EYE_INSIDE("eye_inside", "Eye Inside");

    public final String id;
    public final String displayName;

    Pipeline(String id, String displayName) {
        this.id = id;
        this.displayName = displayName;
    }

    public Pipeline next() {
        return this == NATIVE || StrongholdTrainer.ML_DISABLED ? EYE_INSIDE : NATIVE;
    }

    public static Pipeline current() {
        return fromId(OptionTracker.getString(OptionTracker.Option.PIPELINE));
    }

    public static Pipeline fromId(String id) {
        return NATIVE.id.equals(id) && !StrongholdTrainer.ML_DISABLED ? NATIVE : EYE_INSIDE;
    }
}
