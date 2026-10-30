package io.github.mjtb49.strongholdtrainer.eyeinside;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

public final class BeliefDigest {
    private final Map<Long, Double> subtreePortalProb;

    public BeliefDigest(Map<Long, Double> subtreePortalProb) {
        this.subtreePortalProb = Collections.unmodifiableMap(
                new LinkedHashMap<>(subtreePortalProb));
    }

    public Set<Long> actionFrontiers() {
        return subtreePortalProb.keySet();
    }

    public double subtreePortalProb(long actionFrontier) {
        Double value = subtreePortalProb.get(actionFrontier);
        return value == null ? 0.0 : value;
    }
}
