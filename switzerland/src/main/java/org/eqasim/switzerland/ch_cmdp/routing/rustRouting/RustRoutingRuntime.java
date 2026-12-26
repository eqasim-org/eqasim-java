// Owns asynchronous native timetable preparation and releases it after the controller finishes.
package org.eqasim.switzerland.ch_cmdp.routing.rustRouting;

import org.apache.logging.log4j.*;
import org.matsim.api.core.v01.Scenario;
import org.matsim.api.core.v01.events.Event;
import org.matsim.core.controler.events.ShutdownEvent;
import org.matsim.core.controler.events.StartupEvent;
import org.matsim.core.controler.events.IterationEndsEvent;
import org.matsim.core.controler.listener.IterationEndsListener;
import org.matsim.core.controler.listener.ShutdownListener;
import org.matsim.core.controler.listener.StartupListener;
import org.matsim.core.events.handler.BasicEventHandler;
import org.matsim.pt.router.TransitScheduleChangedEvent;

import org.eqasim.switzerland.ch_cmdp.routing.adaptive_schedule.AdaptiveScheduleState;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Function;
import java.nio.file.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

public final class RustRoutingRuntime
        implements AutoCloseable, StartupListener, ShutdownListener, IterationEndsListener, BasicEventHandler {
    private static final Logger LOG = LogManager.getLogger(RustRoutingRuntime.class);

    record Prepared(long handle, RustTimetableSnapshot snapshot, long version, long generation) {
        boolean matches(long version, long generation) {
            return this.version == version && this.generation == generation;
        }
    }

    // Protected by the write lock. Drop the completed future after ownership transfers to current.
    private CompletableFuture<Prepared> preparation;
    private final AdaptiveScheduleState adaptive;
    private final ReentrantReadWriteLock timetableLock = new ReentrantReadWriteLock();
    private volatile Prepared current;
    private final AtomicLong generation = new AtomicLong();
    private final AtomicBoolean closed = new AtomicBoolean();
    final RustRoutingConfigGroup settings;
    private final RustTimetableSnapshot.Inputs inputs;
    private final org.matsim.core.config.Config installationConfig;
    // Striped counters avoid serializing MATSim's concurrent routing workers.
    private final LongAdder nativeQueries = new LongAdder();
    private final LongAdder nativeNanos = new LongAdder();
    private final LongAdder noPaths = new LongAdder();
    private final LongAdder expansions = new LongAdder();
    private final LongAdder budgetLimited = new LongAdder();
    record CoordinateResult(double[] data, int offset, boolean truncated) {}

    /** Start after scenario/network adaptations; the worker overlaps controller construction. */
    public RustRoutingRuntime(Scenario scenario, RustRoutingConfigGroup settings) {
        RustRoutingModule.validate(scenario.getConfig(), settings);
        adaptive = AdaptiveScheduleState.get(scenario);
        var initial = adaptive.snapshot();
        // Raptor parameter creation traverses scoring lists that controller initialization mutates.
        // Only this lightweight configuration capture runs synchronously; timetable export and
        // native preprocessing still overlap controller construction.
        inputs = RustTimetableSnapshot.Inputs.capture(scenario);
        this.settings = new RustRoutingConfigGroup();
        settings.getParams().forEach(this.settings::addParam);
        installationConfig = org.matsim.core.config.ConfigUtils.createConfig();
        installationConfig.setContext(scenario.getConfig().getContext());
        var executor = Executors.newSingleThreadExecutor(r -> {
            var thread = new Thread(r, "rust-pt-preprocessing"); thread.setDaemon(true); return thread;
        });
        preparation = CompletableFuture.supplyAsync(() -> prepare(initial, 0, null), executor);
        executor.shutdown();
    }

    /** Only adaptive offset updates preserve the stop index and physical transfer graph. */
    private Prepared prepare(AdaptiveScheduleState.Snapshot timetable, long revision, Prepared previous) {
        Scenario scenario = adaptive.routingScenario(timetable);
        Path file = null; long started = System.nanoTime();
        try {
            NativePtRouter.load(installationConfig, settings);
            var reusable = previous != null && previous.generation() == revision ? previous.snapshot() : null;
            var snapshot = new RustTimetableSnapshot(scenario, reusable, adaptive.isActive(), inputs);
            file = Files.createTempFile("eqasim-rust-timetable-", ".bin"); snapshot.write(file);
            var costs = snapshot.costsJson();
            // Replacements hold the write lock through export and open. All readers have
            // finished conversion, so the two large native search indexes need never coexist.
            if (previous != null) releaseCurrent();
            long handle = NativePtRouter.open(file.toString(), costs);
            LOG.info("Rust PT timetable ready: {} stops, {} departures, {} seconds", snapshot.stops.length,
                    snapshot.trips.size(), (System.nanoTime() - started) / 1e9);
            return new Prepared(handle, snapshot, timetable.version(), revision);
        } catch (Exception e) {
            throw new IllegalStateException("Cannot initialize Rust PT timetable", e);
        } finally {
            if (file != null) try { Files.deleteIfExists(file); }
            catch (Exception e) { LOG.warn("Cannot delete temporary timetable {}", file, e); }
        }
    }

    /** Eager readiness barrier for long-lived tools that do not create a simulation controller. */
    public void awaitReady() { prepared(); }

    /** Fresh adapter per worker; all adapters share this runtime's immutable timetable. */
    public org.matsim.pt.router.TransitRouter createTransitRouter() {
        var adapter = new RustPtRoutingModule(this, null);
        return adapter::transitLegs;
    }

    Prepared prepared() {
        if (closed.get()) throw new IllegalStateException("Rust PT router is closed");
        var ready = current;
        if (ready != null && ready.matches(adaptive.snapshot().version(), generation.get())) return ready;
        timetableLock.writeLock().lock();
        try {
            if (closed.get()) throw new IllegalStateException("Rust PT router is closed");
            if (preparation != null) {
                current = preparation.join();
                preparation = null;
            }
            var snapshot = adaptive.snapshot();
            long revision = generation.get();
            // A failed native open leaves current null. A retry builds a fresh version.
            if (current == null || !current.matches(snapshot.version(), revision))
                current = prepare(snapshot, revision, current);
            return current;
        } finally { timetableLock.writeLock().unlock(); }
    }

    private void releaseCurrent() {
        var previous = current;
        current = null;
        if (previous != null) NativePtRouter.close(previous.handle());
    }

    /** Protect native queries AND conversion against replacement/close of the timetable they reference. */
    <T> T withTimetable(Function<Prepared, T> query) {
        while (true) {
            var ready = prepared();
            timetableLock.readLock().lock();
            try {
                if (closed.get()) throw new IllegalStateException("Rust PT router is closed");
                if (ready == current) return query.apply(ready);
            } finally { timetableLock.readLock().unlock(); }
        }
    }

    /** Measures only the native call; aggregate time is parallel worker time, not elapsed time. */
    double[] routeNative(long handle, long departure, int boardings, long duration,
            int[] access, int[] egress) {
        long started = System.nanoTime();
        try {
            double[] result = NativePtRouter.route(handle, departure, boardings, duration, access, egress);
            if (result.length == 0) noPaths.increment();
            return result;
        } finally {
            nativeQueries.increment();
            nativeNanos.add(System.nanoTime() - started);
        }
    }

    /** Coordinate searches and retries run in Rust on the calling MATSim worker. */
    double[] routeCoordinates(long handle, org.matsim.core.router.RoutingRequest request) {
        // Compatibility for callers that explicitly request the bare payload.
        var result = routeCoordinatesResult(handle, request);
        return result.offset() == 0 ? result.data()
                : java.util.Arrays.copyOfRange(result.data(), result.offset(), result.data().length);
    }
    CoordinateResult routeCoordinatesResult(long handle, org.matsim.core.router.RoutingRequest request) {
        if (!NativePtRouter.hasCoordinates)
            return new CoordinateResult(LegacyRustEndpoints.route(current.snapshot(), this, handle, request), 0, false);
        var from = request.getFromFacility().getCoord();
        var to = request.getToFacility().getCoord();
        long started = System.nanoTime();
        try {
            boolean detailed = NativePtRouter.hasCoordinatePolicy;
            double[] data = detailed ? NativePtRouter.routeCoordinatesDetailed(handle,
                    NativePtRouter.millis(request.getDepartureTime()), settings.maxBoardings,
                    NativePtRouter.millis(settings.maxDurationSeconds), from.getX(), from.getY(), to.getX(), to.getY())
                    : NativePtRouter.routeCoordinates(handle,
                    NativePtRouter.millis(request.getDepartureTime()), settings.maxBoardings,
                    NativePtRouter.millis(settings.maxDurationSeconds), from.getX(), from.getY(), to.getX(), to.getY());
            int header = detailed ? 2 : 1;
            boolean limited = detailed && data[1] != 0;
            expansions.add((long) data[0] - 1);
            if (limited) budgetLimited.increment();
            if (data.length == header) noPaths.increment();
            return new CoordinateResult(data, header, limited);
        } finally {
            nativeQueries.increment();
            nativeNanos.add(System.nanoTime() - started);
        }
    }

    void recordExpansion() { expansions.increment(); }

    @Override
    public void notifyIterationEnds(IterationEndsEvent event) {
        long queries = nativeQueries.sumThenReset();
        long nanos = nativeNanos.sumThenReset();
        LOG.info("Rust PT iteration {}: {} native queries, {} empty results, {} expanded searches; "
                        + "mean native call {} ms, summed parallel worker time {} s, budget-limited results {}",
                event.getIteration(), queries, noPaths.sumThenReset(), expansions.sumThenReset(),
                queries == 0 ? 0.0 : nanos / (queries * 1e6), nanos / 1e9, budgetLimited.sumThenReset());
    }

    @Override
    public void handleEvent(Event event) {
        if (event instanceof TransitScheduleChangedEvent) generation.incrementAndGet();
    }

    @Override
    public void notifyShutdown(ShutdownEvent event) {
        close();
    }

    @Override
    public void notifyStartup(StartupEvent event) {
        prepared();
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) return;
        timetableLock.writeLock().lock();
        try {
            if (preparation != null) {
                preparation.thenAccept(ready -> NativePtRouter.close(ready.handle()));
                preparation = null;
            }
            releaseCurrent();
        } finally { timetableLock.writeLock().unlock(); }
    }
}
