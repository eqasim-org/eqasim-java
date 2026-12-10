package org.eqasim.core.components.network_calibration.penaltyCalibrationV2;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.eqasim.core.components.network_calibration.RegionTable;

/** JSON model payload embedded alongside the geometry table; explicit legacy JSON inputs remain readable. */
public record PenaltyModelFile(int schemaVersion, String purpose, Map<String, Double> roadCoefficients,
        double cityCenterCoefficient, Map<String, Map<String, Double>> regionalCorrections,
        Map<String, List<String>> globalFallbacks) {
    private static final ObjectMapper JSON = new ObjectMapper();
    public static Path companion(String regions) {
        Path path = Path.of(regions);
        String name = path.getFileName().toString();
        return path.resolveSibling(name.substring(0, name.lastIndexOf('.')) + ".v2.json");
    }
    public static PenaltyModelFile read(Path path) {
        try { return parse(java.nio.file.Files.readString(path)); }
        catch (IOException e) { throw new UncheckedIOException("Cannot read V2 coefficients: " + path, e); }
    }
    public static PenaltyModelFile parse(String json) {
        try {
            var model = JSON.readValue(json, PenaltyModelFile.class);
            if (model.schemaVersion != 1 || !List.of("calibration-model", "fallback-model").contains(model.purpose)
                    || model.roadCoefficients == null || model.regionalCorrections == null || model.globalFallbacks == null
                    || !Double.isFinite(model.cityCenterCoefficient)) throw new IllegalArgumentException("Invalid embedded V2 model");
            model.metadata(); // Validate numeric values and road labels, including unused entries.
            return model;
        } catch (IOException e) { throw new UncheckedIOException("Cannot read embedded V2 coefficients", e); }
    }
    public String toJson() {
        try { return JSON.writerWithDefaultPrettyPrinter().writeValueAsString(this); }
        catch (IOException e) { throw new UncheckedIOException(e); }
    }
    public void write(Path path) {
        try { JSON.writerWithDefaultPrettyPrinter().writeValue(path.toFile(), this); }
        catch (IOException e) { throw new UncheckedIOException(e); }
    }
    public Map<String, Map<String, Double>> metadata() {
        Map<String, Map<String, Double>> rows = new LinkedHashMap<>();
        var global = new LinkedHashMap<String, Double>(); rows.put("global", global);
        roadCoefficients.forEach((road, value) -> global.put("v2_road_" + checked(road, value), value));
        global.put("v2_city_center", cityCenterCoefficient);
        regionalCorrections.forEach((region, values) -> {
            if (region.equals("global")) throw new IllegalArgumentException("Global cannot have regional corrections");
            values.forEach((road, value) -> rows.computeIfAbsent(region, k -> new LinkedHashMap<>())
                    .put("v2_region_offset_" + checked(road, value), value));
        });
        globalFallbacks.forEach((region, roads) -> roads.forEach(road -> rows.computeIfAbsent(region, k -> new LinkedHashMap<>())
                .put("v2_fallback_" + checked(road, 1.0), 1.0)));
        return rows;
    }
    private static String checked(String road, Double value) {
        if (!RegionTable.ROADS.contains(road) || value == null || !Double.isFinite(value))
            throw new IllegalArgumentException("Invalid V2 coefficient: " + road + "=" + value);
        return road;
    }
}
