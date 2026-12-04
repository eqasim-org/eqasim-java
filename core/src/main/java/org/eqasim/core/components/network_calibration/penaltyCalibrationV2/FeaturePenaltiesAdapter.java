package org.eqasim.core.components.network_calibration.penaltyCalibrationV2;

import com.google.inject.Provider;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.eqasim.core.components.network_calibration.LinkCategorizer;
import org.eqasim.core.components.network_calibration.NetworkCalibrationConfigGroup;
import org.eqasim.core.components.network_calibration.NetworkCalibrationUtils;
import org.eqasim.core.components.network_calibration.RegionTable;
import org.eqasim.core.components.network_calibration.Processors.CountsProcessor;
import org.eqasim.core.components.network_calibration.Processors.FlowProcessor;
import org.eqasim.core.components.network_calibration.cost_calibration.CostCalibrationConfigGroup;
import org.eqasim.core.components.network_calibration.cost_calibration.LinkPenaltyCalibration;
import org.eqasim.core.components.network_calibration.cost_calibration.PenaltyGroupKey;
import org.eqasim.core.components.network_calibration.cost_calibration.PenaltyKeyManager;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.network.Network;
import org.matsim.core.controler.OutputDirectoryHierarchy;
import org.matsim.core.controler.events.IterationEndsEvent;
import org.matsim.core.controler.events.IterationStartsEvent;
import org.matsim.core.controler.events.ShutdownEvent;
import org.matsim.core.utils.io.IOUtils;

/** V2 lifecycle: prepare features, observe normal iterations, update coefficients, persist link factors. */
public final class FeaturePenaltiesAdapter implements LinkPenaltyCalibration {
    public static final String CITY_CENTER_ATTRIBUTE = "city_center_score";
    private static final Logger logger = LogManager.getLogger(FeaturePenaltiesAdapter.class);
    private final Network network;
    private final CostCalibrationConfigGroup config;
    private final FeaturePenaltyConfigGroup settings;
    private final LinkCategorizer categorizer;
    private final PenaltyKeyManager keys;
    private final OutputDirectoryHierarchy output;
    private final double sampleSize;
    private final boolean active;
    private final boolean calibrating;
    private final boolean attributeReplay;
    private final boolean networkOverrides;
    private final Map<String, Map<String, Double>> savedMetadata;
    private final CountsProcessor counts;
    private final FlowProcessor flows;
    private final FeaturePenaltyModel model;
    private final Map<PenaltyGroupKey, Group> groups = new LinkedHashMap<>();
    private final List<Station> stations = new ArrayList<>();
    private final float[] factors;
    private final byte[] centers;
    private volatile boolean disabled;

    private record Group(PenaltyGroupKey key, double minimum, double maximum,
                         FeaturePenaltyModel.Features[] features) { }
    private static final class Station {
        final Id<Link> id;
        final Group group;
        final int center;
        final double observed;
        final double weight;
        double smoothed = Double.NaN;
        Station(Id<Link> id, Group group, int center, double observed, double weight) {
            this.id = id; this.group = group; this.center = center;
            this.observed = observed; this.weight = weight;
        }
    }

    public FeaturePenaltiesAdapter(Network network, NetworkCalibrationConfigGroup parent, LinkCategorizer categorizer,
            PenaltyKeyManager keys, Provider<CountsProcessor> counts, Provider<FlowProcessor> flows,
            OutputDirectoryHierarchy output, double sampleSize) {
        this.network = network;
        config = parent.getCostCalibrationConfigGroup();
        settings = config.getFeatureConfig();
        this.categorizer = categorizer;
        this.keys = keys;
        this.output = output;
        this.sampleSize = sampleSize;
        active = parent.isLinkPenaltyActivated();
        calibrating = parent.isLinkPenaltyCalibrationActivated();
        networkOverrides = !calibrating && !config.getResetPenaltiesToZeros() && network.getLinks().values().stream()
                .anyMatch(link -> categorizer.isCarLink(link) && !categorizer.isOutsideLink(link) && storedFactor(link).isPresent());
        attributeReplay = !calibrating && !config.getResetPenaltiesToZeros() && (network.getLinks().values().stream()
                .filter(link -> categorizer.getPenaltyGroupKey(link) != null).allMatch(link -> storedFactor(link).isPresent())
                || config.getRegionsFile().isBlank() && settings.getCoefficientsFile().isBlank());
        savedMetadata = active && !attributeReplay && !config.getResetPenaltiesToZeros() ? loadSavedMetadata() : Map.of();
        if (!Double.isFinite(sampleSize) || sampleSize <= 0) throw new IllegalArgumentException("Sample size must be positive");
        if (!Double.isFinite(config.getRobustErrorThreshold()) || config.getRobustErrorThreshold() <= 0
                || !Double.isFinite(config.getRobustErrorEpsilon()) || config.getRobustErrorEpsilon() <= 0) {
            throw new IllegalArgumentException("V2 robustErrorThreshold and robustErrorEpsilon must be finite and positive");
        }
        if (!Double.isFinite(config.getRampFactor()) || config.getRampFactor() < 0
                || !Double.isFinite(config.getTrunkFactor()) || config.getTrunkFactor() < 0) {
            throw new IllegalArgumentException("V2 rampFactor and trunkFactor must be finite and nonnegative");
        }
        model = new FeaturePenaltyModel(config.getRegions().names(), config);
        int size = active && !attributeReplay ? network.getLinks().keySet().stream().mapToInt(Id::index).max().orElse(-1) + 1 : 0;
        factors = new float[size];
        centers = new byte[attributeReplay ? 0 : size];
        this.counts = active && calibrating ? counts.get() : null;
        this.flows = active && calibrating ? flows.get() : null;
        if (active) {
            prepareFeatures();
            if (!attributeReplay) initializeModel();
            if (calibrating) prepareStations();
        }
    }

    private java.util.OptionalDouble storedFactor(Link link) {
        var value = NetworkCalibrationUtils.readDoubleAttribute(link, NetworkCalibrationUtils.PENALTY_ATTRIBUTE);
        if (link.getAttributes().getAttribute(NetworkCalibrationUtils.PENALTY_ATTRIBUTE) != null && value.isEmpty())
            throw new IllegalArgumentException("Invalid penalty on link " + link.getId());
        if (value.isPresent() && (!Double.isFinite(value.getAsDouble()) || value.getAsDouble() < 0))
            throw new IllegalArgumentException("Invalid penalty on link " + link.getId());
        return value;
    }

    private Map<String, Map<String, Double>> loadSavedMetadata() {
        Path path = !settings.getCoefficientsFile().isBlank() ? Path.of(settings.getCoefficientsFile())
                : config.getRegionsFile().isBlank() ? null : PenaltyModelFile.companion(config.getRegionsFile());
        if (path == null || settings.getCoefficientsFile().isBlank() && !Files.exists(path)) return Map.of();
        var file = PenaltyModelFile.read(path);
        if (calibrating && file.purpose().equals("fallback-model")) return Map.of();
        if (!config.getRegions().names().containsAll(file.regionalCorrections().keySet())
                || !config.getRegions().names().containsAll(file.globalFallbacks().keySet()))
            throw new IllegalArgumentException("V2 JSON contains regions absent from regionsFile: " + path);
        return file.metadata();
    }

    private Double metadata(String region, String field) {
        return savedMetadata.isEmpty() ? config.getRegions().metadata(region, field)
                : savedMetadata.getOrDefault(region, Map.of()).get(field);
    }

    /** Classifies once and retains compact numeric scores and shared feature rows. */
    private void prepareFeatures() {
        if (attributeReplay) {
            for (Link link : network.getLinks().values()) {
                if (!categorizer.isCarLink(link) || categorizer.isOutsideLink(link)) continue;
                double factor = NetworkCalibrationUtils.readDoubleAttribute(link, NetworkCalibrationUtils.PENALTY_ATTRIBUTE).orElse(0);
                if (!Double.isFinite(factor) || factor < 0) throw new IllegalArgumentException("V2 requires a finite nonnegative penalty on " + link.getId());
            }
            return;
        }
        int missing = 0;
        for (Link link : network.getLinks().values()) {
            PenaltyGroupKey key = effectiveKey(categorizer.getPenaltyGroupKey(link));
            if (key == null) continue;
            groups.computeIfAbsent(key, this::createGroup);
            if (!attributeReplay) {
                if (networkOverrides && storedFactor(link).isPresent()) continue;
                if (link.getAttributes().getAttribute(CITY_CENTER_ATTRIBUTE) == null) missing++;
                centers[link.getId().index()] = (byte) cityCenterScore(link);
            }
        }
        if (missing > 0) logger.warn("V2: {} eligible links lack {}; using score 0", missing, CITY_CENTER_ATTRIBUTE);
    }

    private Group createGroup(PenaltyGroupKey key) {
        RegionTable table = config.getRegions();
        double minimum = Math.max(0, table.minimum(key.getRegionName(), key.getLinkCategory(), false));
        double maximum = table.maximum(key.getRegionName(), key.getLinkCategory(), false);
        if (maximum < minimum) throw new IllegalArgumentException("V2 requires nonnegative penalty bounds for " + key);
        var features = new FeaturePenaltyModel.Features[4];
        for (int score = 0; score < 4; score++) features[score] = model.features(key.getLinkCategory(), key.getRegionName(), score);
        return new Group(key, minimum, maximum, features);
    }

    public static int cityCenterScore(Link link) {
        Object value = link.getAttributes().getAttribute(CITY_CENTER_ATTRIBUTE);
        if (value == null) return 0;
        try {
            double numeric = value instanceof Number number ? number.doubleValue() : Double.parseDouble(value.toString());
            if (Double.isFinite(numeric) && numeric == Math.rint(numeric) && numeric >= 0 && numeric <= 3) return (int) numeric;
        } catch (NumberFormatException ignored) { }
        throw new IllegalArgumentException("Link " + link.getId() + ": city_center_score must be an integer from 0 to 3, got " + value);
    }

    /** Table metadata restores the exact model; ordinary inputs are projected onto its feature basis once. */
    private void initializeModel() {
        if (!config.getResetPenaltiesToZeros()) {
            double[] saved = readModelMetadata();
            if (saved != null) {
                model.initialize(saved);
                refreshFactors();
                return;
            }
            if (groups.values().stream().allMatch(group -> config.getRegions().initial(
                    group.key.getRegionName(), group.key.getLinkCategory()) != null)) {
                double[] values = model.coefficients();
                var definitions = model.coefficientDefinitions();
                for (int i = 0; i < values.length; i++) {
                    if (i == 5) continue;
                    var definition = definitions.get(i);
                    int road = i < 5 ? i + 1 : (i - 6) % 5 + 1;
                    Double base = config.getRegions().initial("global", road);
                    double global = base == null ? 0 : base;
                    Double regional = config.getRegions().initial(definition.region(), road);
                    if (global < 0 || regional != null && regional < 0)
                        throw new IllegalArgumentException("V2 initial region penalties must be nonnegative");
                    values[i] = i < 5 ? global : regional == null ? 0 : regional - global;
                }
                model.initialize(values);
                refreshFactors();
                return;
            }
            var fit = model.newFit();
            for (Link link : network.getLinks().values()) {
                Group group = group(link);
                if (group == null) continue;
                Double supplied = config.getRegions().initial(group.key.getRegionName(), group.key.getLinkCategory());
                double initial = supplied != null ? supplied : NetworkCalibrationUtils.readDoubleAttribute(link,
                        NetworkCalibrationUtils.PENALTY_ATTRIBUTE).orElse(0);
                if (!Double.isFinite(initial) || initial < 0) throw new IllegalArgumentException("V2 initial penalty must be nonnegative on " + link.getId());
                fit.add(group.features[centers[link.getId().index()]], initial, 1);
            }
            model.initialize(fit);
        }
        refreshFactors();
    }

    private double[] readModelMetadata() {
        List<FeaturePenaltyModel.Coefficient> definitions = model.coefficientDefinitions();
        if (metadata(RegionTable.GLOBAL, "v2_city_center") == null) return null;
        double[] values = new double[definitions.size()];
        for (int i = 0; i < definitions.size(); i++) {
            var definition = definitions.get(i);
            Double value = !savedMetadata.isEmpty() || i < 6 ? metadata(definition.region(), definition.column())
                    : readRegionalCoefficient(config.getRegions(), definition);
            if (value == null) throw new IllegalArgumentException("Incomplete V2 model metadata: "
                    + definition.region() + "." + definition.column());
            values[i] = value;
        }
        return values;
    }

    /** Old V2 tables used one regional offset; expand it only when no per-road offsets are present. */
    static Double readRegionalCoefficient(RegionTable table, FeaturePenaltyModel.Coefficient definition) {
        Double value = table.metadata(definition.region(), definition.column());
        if (value != null) return value;
        for (String road : RegionTable.ROADS) {
            if (table.metadata(definition.region(), "v2_region_offset_" + road) != null) return null;
        }
        return table.metadata(definition.region(), "v2_region_offset");
    }

    private void prepareStations() {
        counts.linkIds().stream().sorted().forEach(id -> {
            Group group = group(network.getLinks().get(id));
            if (group != null) {
                double weight = counts.getWeight(id);
                if (!Double.isFinite(weight) || weight <= 0) weight = 1;
                stations.add(new Station(id, group, centers[id.index()], counts.getLinkCounts(id), weight));
            }
        });
        logger.info("V2 penalty calibration: {} stations, {} coefficients, {} groups", stations.size(), model.coefficientNames().size(), groups.size());
    }

    private Group group(Link link) { return groups.get(effectiveKey(categorizer.getPenaltyGroupKey(link))); }

    private PenaltyGroupKey effectiveKey(PenaltyGroupKey real) {
        if (real == null) return null;
        PenaltyGroupKey key = keys.toCalibrationKey(real);
        if (!calibrating) {
            Double fallback = metadata(real.getRegionName(), "v2_fallback_" + real.getRoadName());
            if (fallback != null) {
                if (fallback != 0 && fallback != 1) throw new IllegalArgumentException("V2 fallback flag must be zero or one for " + real);
                if (fallback == 1) key = new PenaltyGroupKey(real.getLinkCategory(), RegionTable.GLOBAL);
            }
        }
        return key;
    }

    private void refreshFactors() {
        for (Link link : network.getLinks().values()) {
            Group group = group(link);
            if (group != null) factors[link.getId().index()] = (float) bounded(group, model.predict(group.features[centers[link.getId().index()]]));
        }
    }

    private static double bounded(Group group, double factor) {
        return Math.min(group.maximum, Math.max(group.minimum, factor));
    }

    @Override public double computePenalty(Link link) {
        if (!active || disabled) return 0;
        double factor;
        if (attributeReplay || networkOverrides && storedFactor(link).isPresent()) {
            if (!categorizer.isCarLink(link) || categorizer.isOutsideLink(link)) return 0;
            factor = NetworkCalibrationUtils.readDoubleAttribute(link, NetworkCalibrationUtils.PENALTY_ATTRIBUTE).orElse(0);
        } else {
            int index = link.getId().index();
            factor = index < factors.length ? factors[index] : 0;
        }
        if (NetworkCalibrationUtils.isRamp(link)) factor *= config.getRampFactor();
        else if (NetworkCalibrationUtils.isTrunk(link)) factor *= config.getTrunkFactor();
        return link.getLength() / link.getFreespeed() * factor;
    }

    @Override public void disable() { disabled = true; }
    @Override public void enable() { disabled = false; }
    @Override public void notifyIterationStarts(IterationStartsEvent event) {
        if (active && calibrating) flows.resetCounts(event.getIteration());
    }

    /** Every normal iteration improves the count average; only scheduled iterations change coefficients. */
    @Override public void notifyIterationEnds(IterationEndsEvent event) {
        if (active && calibrating && event.getIteration() <= config.getEndIteration()) {
            flows.updateAndSaveCounts(event);
            for (Station station : stations) {
                double current = flows.getTotalLinkFlow(station.id) / sampleSize;
                if (!Double.isFinite(current) || current < 0) continue;
                station.smoothed = Double.isNaN(station.smoothed) ? current
                        : station.smoothed + settings.getSmoothing() * (current - station.smoothed);
            }
            if (config.shouldUpdateAtIteration(event.getIteration())) update(event.getIteration());
        }
        if (active && !attributeReplay && event.isLastIteration()) persistFactors();
    }

    private double error(Station station) {
        return Math.log((station.smoothed + config.getRobustErrorEpsilon())
                / (station.observed + config.getRobustErrorEpsilon())) / config.getRobustErrorThreshold();
    }

    private void update(int iteration) {
        List<FeaturePenaltyModel.Observation> observations = new ArrayList<>(stations.size());
        double loss = 0, weight = 0;
        for (Station station : stations) {
            if (!Double.isFinite(station.smoothed)) continue;
            double residual = error(station);
            double magnitude = Math.abs(residual);
            loss += station.weight * (magnitude + Math.log1p(Math.exp(-2 * magnitude)) - Math.log(2));
            weight += station.weight;
            double feedback = Math.tanh(residual);
            double prediction = model.predict(station.group.features[station.center]);
            // Avoid winding up coefficients when the observed link is already at its bound.
            if (prediction >= station.group.maximum && feedback > 0 || prediction <= station.group.minimum && feedback < 0) continue;
            observations.add(new FeaturePenaltyModel.Observation(station.group.features[station.center], feedback, station.weight));
        }
        if (weight == 0) {
            logger.warn("V2: no usable count observations at iteration {}", iteration);
            return;
        }
        var result = model.update(observations, loss / weight);
        refreshFactors();
        logger.info("V2 penalty update: iteration={}, stations={}, smoothedLoss={}, rollback={}, effectiveRate={}, maximumChange={}",
                iteration, stations.size(), loss / weight, result.rolledBack(), result.learningRate(), result.maximumChange());
        writeCoefficients(output.getIterationFilename(iteration, "penalty_v2_coefficients.csv"));
        writeStations(output.getIterationFilename(iteration, "penalty_v2_stations.csv"));
    }

    private void persistFactors() {
        for (Link link : network.getLinks().values()) {
            if (group(link) != null && !(networkOverrides && storedFactor(link).isPresent())) NetworkCalibrationUtils.writeDoubleAttribute(link,
                    NetworkCalibrationUtils.PENALTY_ATTRIBUTE, factors[link.getId().index()]);
        }
    }

    @Override public void notifyShutdown(ShutdownEvent event) {
        if (!active || attributeReplay) return;
        persistFactors();
        writeCoefficients(output.getOutputFilename("final_penalty_v2_coefficients.csv"));
        if (calibrating) writeStations(output.getOutputFilename("final_penalty_v2_stations.csv"));
        if (config.getRegions().hasFile()) {
            Map<PenaltyGroupKey, double[]> means = new HashMap<>();
            for (Link link : network.getLinks().values()) {
                PenaltyGroupKey key = categorizer.getPenaltyGroupKey(link);
                if (key == null) continue;
                double[] stats = means.computeIfAbsent(key, k -> new double[2]);
                stats[0] += networkOverrides && storedFactor(link).isPresent() ? storedFactor(link).getAsDouble()
                        : factors[link.getId().index()]; stats[1]++;
            }
            config.getRegions().write(output.getOutputFilename("final_penalty_regions" + config.getRegions().extension()),
                    (name, road) -> {
                        var key = new PenaltyGroupKey(road, name);
                        double[] stats = means.get(key);
                        PenaltyGroupKey effective = effectiveKey(key);
                        return stats == null ? bounded(createGroup(effective),
                                model.predict(model.features(road, effective.getRegionName(), 0))) : stats[0] / stats[1];
                    }, false);
        }
        writeModelFile();
    }

    private void writeModelFile() {
        Map<String, Double> roads = new LinkedHashMap<>();
        Map<String, Map<String, Double>> regions = new LinkedHashMap<>();
        Map<String, List<String>> fallbacks = new LinkedHashMap<>();
        var rows = modelMetadata();
        for (String road : RegionTable.ROADS) roads.put(road, rows.get("global").get("v2_road_" + road));
        rows.forEach((region, fields) -> {
            if (region.equals("global")) return;
            Map<String, Double> corrections = new LinkedHashMap<>();
            List<String> global = new ArrayList<>();
            for (String road : RegionTable.ROADS) {
                corrections.put(road, fields.get("v2_region_offset_" + road));
                if (fields.getOrDefault("v2_fallback_" + road, 0.0) == 1) global.add(road);
            }
            regions.put(region, corrections);
            if (!global.isEmpty()) fallbacks.put(region, global);
        });
        Path destination = config.getRegions().hasFile() ? PenaltyModelFile.companion(output.getOutputFilename(
                "final_penalty_regions" + config.getRegions().extension())) : Path.of(output.getOutputFilename("final_penalty_v2_model.json"));
        new PenaltyModelFile(1, networkOverrides ? "fallback-model" : "calibration-model", roads,
                rows.get("global").get("v2_city_center"), regions, fallbacks).write(destination);
    }

    private Map<String, Map<String, Double>> modelMetadata() {
        Map<String, Map<String, Double>> rows = new LinkedHashMap<>();
        double[] values = model.coefficients();
        List<FeaturePenaltyModel.Coefficient> definitions = model.coefficientDefinitions();
        for (int i = 0; i < values.length; i++) {
            var definition = definitions.get(i);
            rows.computeIfAbsent(definition.region(), k -> new LinkedHashMap<>()).put(definition.column(), values[i]);
        }
        for (String region : config.getRegions().names()) {
            for (int road = 1; road <= 5; road++) {
                PenaltyGroupKey real = new PenaltyGroupKey(road, region);
                rows.computeIfAbsent(region, k -> new LinkedHashMap<>()).put("v2_fallback_" + real.getRoadName(),
                        !region.equals(RegionTable.GLOBAL) && effectiveKey(real).getRegionName().equals(RegionTable.GLOBAL) ? 1.0 : 0.0);
            }
        }
        return rows;
    }

    private void writeCoefficients(String filename) {
        try (var writer = IOUtils.getBufferedWriter(filename)) {
            writer.write("coefficient;value\n");
            double[] values = model.coefficients();
            List<String> names = model.coefficientNames();
            for (int i = 0; i < values.length; i++) writer.write(names.get(i) + ";" + values[i] + "\n");
        } catch (IOException e) { throw new UncheckedIOException(e); }
    }

    private void writeStations(String filename) {
        try (var writer = IOUtils.getBufferedWriter(filename)) {
            writer.write("link;road;region;city_center_score;observed;smoothedSimulated;robustError\n");
            for (Station station : stations) writer.write(station.id + ";" + station.group.key.getRoadName() + ";"
                    + station.group.key.getRegionName() + ";" + station.center + ";" + station.observed + ";"
                    + station.smoothed + ";" + Math.tanh(error(station)) + "\n");
        } catch (IOException e) { throw new UncheckedIOException(e); }
    }
}
