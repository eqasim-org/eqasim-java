package org.eqasim.switzerland.ch_cmdp.routing.precomputed;

import com.google.inject.Inject;
import com.opencsv.CSVReader;
import com.opencsv.exceptions.CsvValidationException;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.HashMap;
import java.util.Map;
import org.apache.logging.log4j.LogManager;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.Identifiable;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.population.Person;
import org.matsim.core.config.ConfigGroup;
import org.eqasim.switzerland.ch_cmdp.routing.walk.WalkConfigGroup;
import org.eqasim.switzerland.ch_cmdp.routing.bike.BikeConfigGroup;
import org.matsim.core.config.ConfigUtils;
import org.matsim.core.router.RoutingRequest;
import org.matsim.core.router.LinkWrapperFacilityI;
import org.matsim.core.router.TripStructureUtils;
import org.matsim.core.utils.io.IOUtils;
import org.matsim.facilities.ActivityFacility;

/** Loaded once, then read concurrently. IDs are interned by MATSim; numeric metrics use floats. */
public final class PrecomputedRoutes {
    public static final String TRIP_ID = "trip_id";
    public static final String PRECOMPUTED = "precomputedRouting";
    private static final String[] COLUMNS = {"person_id", "trip_id", "origin_facility_id",
            "destination_facility_id", "distance_m", "travel_time_s"};
    private final Table walk;
    private final Table bike;

    // Identity equality keeps lazy path caches separate for different persons/trips with identical metrics.
    static final class Entry {
        final Id<ActivityFacility> origin, destination;
        final float distance, time;
        Entry(Id<ActivityFacility> origin, Id<ActivityFacility> destination, float distance, float time) {
            this.origin = origin; this.destination = destination; this.distance = distance; this.time = time;
        }
    }

    @Inject public PrecomputedRoutes(Scenario scenario) {
        var config = scenario.getConfig();
        boolean walking = PrecomputedDataModule.usesWalkFile(config), cycling = BikeConfigGroup.usesFile(config);
        walk = walking ? read(scenario, ConfigUtils.addOrGetModule(config, WalkConfigGroup.class).getPrecomputed().getFile()) : new Table();
        bike = cycling ? read(scenario, ConfigUtils.addOrGetModule(config, BikeConfigGroup.class).getPrecomputed().getFile()) : new Table();
        if (walking || cycling) initializeTripIds(scenario);
    }

    Entry find(String mode, RoutingRequest request) {
        // Access/egress link wrappers have no activity-facility ID; some throw from getId().
        if (request.getFromFacility() instanceof LinkWrapperFacilityI
                || request.getToFacility() instanceof LinkWrapperFacilityI) return null;
        if (request.getPerson() == null || request.getAttributes() == null
                || !(request.getFromFacility() instanceof Identifiable<?> from)
                || !(request.getToFacility() instanceof Identifiable<?> to)
                || from.getId() == null || to.getId() == null) return null;
        Object tripId = request.getAttributes().getAttribute(TRIP_ID);
        if (tripId == null) return null;
        var trips = (mode.equals("walk") ? walk : bike).persons.get(request.getPerson().getId());
        Entry entry = trips == null ? null : trips.get(tripId.toString());
        // Access/egress requests share trip attributes but have different endpoints; never use full-trip metrics there.
        return entry != null && entry.origin.equals(from.getId())
                && entry.destination.equals(to.getId()) ? entry : null;
    }

    private static void initializeTripIds(Scenario scenario) {
        var indices = new java.util.ArrayList<String>();
        for (var person : scenario.getPopulation().getPersons().values()) for (var plan : person.getPlans()) {
            var trips = TripStructureUtils.getTrips(plan);
            for (int index = 0; index < trips.size(); index++) {
                var attributes = trips.get(index).getTripAttributes();
                if (attributes.getAttribute(TRIP_ID) == null) {
                    // Reuse the small set of ordinal strings instead of allocating one string per trip nationwide.
                    while (indices.size() <= index) indices.add(Integer.toString(indices.size()));
                    attributes.putAttribute(TRIP_ID, indices.get(index));
                }
            }
        }
    }

    private static Table read(Scenario scenario, String file) {
        var table = new Table();
        var tripIds = new HashMap<String, String>();
        long line = 1, count = 0;
        try (var reader = new CSVReader(IOUtils.getBufferedReader(
                ConfigGroup.getInputFileURL(scenario.getConfig().getContext(), file)))) {
            String[] header = reader.readNext();
            if (header == null) throw new IllegalArgumentException("Missing CSV header");
            header[0] = header[0].replace("\uFEFF", "");
            Map<String, Integer> columns = new HashMap<>();
            for (int i = 0; i < header.length; i++) {
                if (columns.put(header[i], i) != null) throw new IllegalArgumentException("Duplicate column " + header[i]);
            }
            for (String column : COLUMNS) if (!columns.containsKey(column))
                throw new IllegalArgumentException("Missing column " + column);
            String[] row;
            while ((row = reader.readNext()) != null) {
                line++;
                if (row.length == 1 && row[0].isBlank()) continue;
                if (row.length != header.length) throw new IllegalArgumentException("Column count differs from header");
                String person = value(row, columns, "person_id");
                String trip = tripIds.computeIfAbsent(value(row, columns, "trip_id"), id -> id);
                var entry = new Entry(Id.create(value(row, columns, "origin_facility_id"), ActivityFacility.class),
                        Id.create(value(row, columns, "destination_facility_id"), ActivityFacility.class),
                        metric(row, columns, "distance_m"), metric(row, columns, "travel_time_s"));
                var trips = table.persons.computeIfAbsent(Id.createPersonId(person), ignored -> new Object2ObjectOpenHashMap<>());
                if (trips.putIfAbsent(trip, entry) != null)
                    throw new IllegalArgumentException("Duplicate person_id/trip_id: " + person + "/" + trip);
                count++;
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read precomputed routes " + file + " at line " + line, e);
        } catch (CsvValidationException | IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid precomputed routes " + file + " at line " + line + ": " + e.getMessage(), e);
        }
        LogManager.getLogger(PrecomputedRoutes.class).info("Loaded {} precomputed trips from {}", count, file);
        return table;
    }

    private static String value(String[] row, Map<String, Integer> columns, String name) {
        String value = row[columns.get(name)];
        if (value.isBlank()) throw new IllegalArgumentException("Empty " + name);
        return value;
    }

    private static float metric(String[] row, Map<String, Integer> columns, String name) {
        double value = Double.parseDouble(value(row, columns, name));
        float compact = (float) value;
        if (!Double.isFinite(value) || value < 0 || !Float.isFinite(compact))
            throw new IllegalArgumentException(name + " must be finite, nonnegative and representable as a float");
        return compact;
    }

    private static final class Table {
        final Object2ObjectOpenHashMap<Id<Person>, Object2ObjectOpenHashMap<String, Entry>> persons = new Object2ObjectOpenHashMap<>();
    }
}
