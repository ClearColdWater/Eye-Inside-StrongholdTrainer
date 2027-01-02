package io.github.mjtb49.strongholdtrainer.eyeinside;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Locale;

/** One immutable sampling snapshot, ready to use at any visited room. */
public final class BeliefDigest {
    public static final class Estimate {
        public final double probability;
        public final Double standardError;
        public final Double ess;

        private Estimate(double probability, Double standardError, Double ess) {
            this.probability = probability;
            this.standardError = standardError;
            this.ess = ess;
        }
    }

    private final Map<Long, Estimate> forward;
    private final Map<Long, Estimate> backtrack;
    // Only internal, unentered observations. A missing key is not a zero estimate.
    private final Map<Long, Double> sides;
    public final String error;
    public final long runs;
    public final boolean repeated;
    public final boolean paused;
    public final Double evidenceEss;
    public final String coreName;
    public final double budget;
    public final int observedNodes;
    public final long threads;
    public final String seed;
    public final List<Long> rounds;
    public final long population;
    public final long uniqueAncestors;

    private BeliefDigest(JsonObject digest) {
        error = digest.has("error") ? digest.get("error").getAsString() : null;
        runs = count(digest.get("runs"));
        repeated = !"single".equals(digest.get("repetition_mode").getAsString());
        paused = digest.get("paused").getAsBoolean();
        evidenceEss = number(digest.get("evidence_ess"));
        coreName = digest.get("core_name").getAsString();
        budget = digest.get("max_mean_seconds").getAsDouble();
        observedNodes = Math.toIntExact(count(digest.get("observed_nodes")));
        threads = count(digest.get("threads"));
        seed = digest.get("seed").getAsString();
        population = count(digest.get("population"));
        uniqueAncestors = count(digest.get("unique_ancestors"));
        List<Long> particles = new ArrayList<>();
        for (JsonElement round : digest.getAsJsonArray("rounds")) {
            particles.add(count(round));
        }
        rounds = Collections.unmodifiableList(particles);
        forward = estimates(digest, "subtree_portal_prob", "standard_error", "door_ess");
        backtrack = estimates(digest, "backtrack_prob", "backtrack_standard_error", "backtrack_ess");
        Map<Long, Double> remaining = new HashMap<>();
        if (digest.has("side_branch_prob")) {
            for (var entry : digest.getAsJsonObject("side_branch_prob").entrySet()) {
                long id = Long.parseUnsignedLong(entry.getKey());
                Double side = number(entry.getValue());
                if (side == null || !forward.containsKey(id) || side > forward.get(id).probability)
                    throw new IllegalArgumentException("Invalid side branch probability");
                remaining.put(id, side);
            }
        }
        sides = Map.copyOf(remaining);
    }

    public static BeliefDigest fromJson(JsonObject digest) throws BackendException {
        try {
            return new BeliefDigest(digest);
        } catch (RuntimeException ex) {
            throw new BackendException(BackendError.IO_ERROR, "Invalid belief_digest", ex);
        }
    }

    private static long count(JsonElement value) {
        long n = value.getAsBigDecimal().longValueExact();
        if (n < 0) {
            throw new IllegalArgumentException("Negative count");
        }
        return n;
    }

    private static Double number(JsonElement value) {
        if (value == null || value.isJsonNull()) {
            return null;
        }
        double n = value.getAsDouble();
        if (!value.getAsJsonPrimitive().isNumber() || !Double.isFinite(n) || n < 0) {
            throw new IllegalArgumentException("Invalid estimate");
        }
        return n;
    }

    private static Map<Long, Estimate> estimates(JsonObject digest, String probabilities,
                                                  String errors, String ess) {
        JsonObject standardErrors = digest.getAsJsonObject(errors);
        JsonObject effectiveSizes = digest.getAsJsonObject(ess);
        Map<Long, Estimate> values = new HashMap<>();
        for (Map.Entry<String, JsonElement> entry : digest.getAsJsonObject(probabilities).entrySet()) {
            String key = entry.getKey();
            long hash = Long.parseUnsignedLong(key);
            Double probability = number(entry.getValue());
            if (probability == null) {
                continue;
            }
            if (probability > 1) {
                throw new IllegalArgumentException("Probability exceeds one");
            }
            values.put(hash, new Estimate(probability,
                    number(standardErrors.get(key)), number(effectiveSizes.get(key))));
        }
        return values;
    }

    public static String percent(double value) {
        if (value > 0 && value < .0005) return "<0.1%";
        if (value < 1 - 1e-12 && value >= .9995) return ">99.9%";
        return String.format(Locale.ROOT, "%.1f%%", value * 100);
    }

    public record Partition(double leaves, double sides) {}

    public Partition partition(java.util.Set<Long> frontiers) {
        if (error != null || frontiers.isEmpty()) return null;
        double leaves = 0, rest = 0;
        for (long hash : frontiers) {
            Estimate leaf = forward(hash);
            if (leaf == null || sides.containsKey(hash)) return null;
            leaves += leaf.probability;
        }
        for (double p : sides.values()) rest += p;
        // Suppress incomplete or inconsistent snapshots, never rescale the displayed values.
        if (Math.abs(leaves + rest - 1) > 1e-9) return null;
        return new Partition(Math.min(1, leaves), Math.min(1, rest));
    }

    public Double sideBranch(long id) {
        return error == null ? sides.get(id) : null;
    }

    public Estimate forward(long childHash) {
        return error == null ? forward.get(childHash) : null;
    }

    public Estimate backtrack(long currentHash) {
        return error == null ? backtrack.get(currentHash) : null;
    }
}
