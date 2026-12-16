package org.eqasim.switzerland.ch_cmdp.routing.precomputed;

import java.util.Arrays;
import org.matsim.api.core.v01.Id;
import org.matsim.api.core.v01.population.Person;

/** Immutable rows grouped by MATSim person index. Sequential trip IDs need no per-row key. */
final class TripTable {
    private final int[] offsets;
    private final String[] keys;
    private final long[] endpoints;
    private final float[] distances;
    private final float[] times;

    private TripTable(int[] offsets, String[] keys, long[] endpoints, float[] distances, float[] times) {
        this.offsets = offsets;
        this.keys = keys;
        this.endpoints = endpoints;
        this.distances = distances;
        this.times = times;
    }

    int size() { return times.length; }
    float distance(int row) { return distances[row]; }
    float time(int row) { return times[row]; }

    int find(int person, String trip, int origin, int destination) {
        if (person < 0 || person >= offsets.length - 1) return -1;
        int start = offsets[person], end = offsets[person + 1];
        if (start == end) return -1;
        int number = ordinal(trip);
        int row;
        if (number >= 0 && number < end - start && (keys == null || keys[start + number] == null)) {
            row = start + number;
        } else {
            if (keys == null) return -1;
            row = start;
            while (row < end && !trip.equals(keys[row])) row++;
            if (row == end) return -1;
        }
        return endpoints[row] == pair(origin, destination) ? row : -1;
    }

    // Preserve exact string semantics for IDs such as "01", negative and very large IDs.
    private static int ordinal(String value) {
        int length = value.length();
        if (length == 0 || length > 9 || length > 1 && value.charAt(0) == '0') return -1;
        int result = 0;
        for (int i = 0; i < length; i++) {
            int digit = value.charAt(i) - '0';
            if (digit < 0 || digit > 9) return -1;
            result = result * 10 + digit;
        }
        return result;
    }

    private static long pair(int from, int to) {
        return ((long) from << 32) | (to & 0xffffffffL);
    }

    /** Temporary reverse lists accept unsorted files without per-person maps or a second gzip pass. */
    static final class Builder {
        private static final String[] COMMON_IDS = new String[128];
        static {
            Arrays.setAll(COMMON_IDS, Integer::toString);
        }

        // One-based row references reserve zero for the end of a list.
        private int[] heads = new int[16];
        private int[] next = new int[1024];
        private String[] ids = new String[next.length];
        private long[] facilities = new long[next.length];
        private float[] distance = new float[next.length];
        private float[] time = new float[next.length];
        private int size;
        private int people;

        void add(int person, String id, int from, int to, float meters, float seconds) {
            if (person >= heads.length) heads = Arrays.copyOf(heads, Math.max(person + 1, heads.length * 2));
            people = Math.max(people, person + 1);
            if (size == next.length) grow();
            for (int ref = heads[person]; ref != 0; ref = next[ref - 1]) {
                if (id.equals(ids[ref - 1])) throw new IllegalArgumentException("Duplicate person_id/trip_id: "
                        + Id.get(person, Person.class) + "/" + id);
            }
            next[size] = heads[person];
            heads[person] = size + 1;
            int number = ordinal(id);
            ids[size] = number >= 0 && number < COMMON_IDS.length ? COMMON_IDS[number] : id;
            facilities[size] = pair(from, to);
            distance[size] = meters;
            time[size] = seconds;
            size++;
        }

        private void grow() {
            int capacity = size + size / 2;
            next = Arrays.copyOf(next, capacity);
            ids = Arrays.copyOf(ids, capacity);
            facilities = Arrays.copyOf(facilities, capacity);
            distance = Arrays.copyOf(distance, capacity);
            time = Arrays.copyOf(time, capacity);
        }

        TripTable build(TripTable shared) {
            int[] offsets = new int[people + 1];
            long[] endpoints = new long[size];
            float[] distances = new float[size], times = new float[size];
            String[] keys = null;
            int end = 0;
            for (int person = 0; person < people; person++) {
                int start = end;
                for (int ref = heads[person]; ref != 0; ref = next[ref - 1]) end++;
                offsets[person + 1] = end;
                // Dense IDs map directly to slots regardless of CSV ordering. Otherwise keep exact keys.
                boolean dense = true;
                for (int ref = heads[person]; ref != 0; ref = next[ref - 1]) {
                    int number = ordinal(ids[ref - 1]);
                    if (number < 0 || number >= end - start) {
                        dense = false;
                        if (keys == null) keys = new String[size];
                        break;
                    }
                }
                int cursor = end;
                for (int ref = heads[person]; ref != 0; ref = next[ref - 1]) {
                    int source = ref - 1;
                    int row = dense ? start + ordinal(ids[source]) : --cursor;
                    if (!dense) keys[row] = ids[source];
                    endpoints[row] = facilities[source];
                    distances[row] = distance[source];
                    times[row] = time[source];
                }
            }
            if (shared != null) {
                if (Arrays.equals(offsets, shared.offsets)) offsets = shared.offsets;
                if (Arrays.equals(keys, shared.keys)) keys = shared.keys;
                if (Arrays.equals(endpoints, shared.endpoints)) endpoints = shared.endpoints;
            }
            return new TripTable(offsets, keys, endpoints, distances, times);
        }
    }
}
