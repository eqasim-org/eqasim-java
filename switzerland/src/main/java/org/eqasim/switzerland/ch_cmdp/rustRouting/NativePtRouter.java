package org.eqasim.switzerland.ch_cmdp.rustRouting;

/**
 * Stable JNI binary entry points used by existing RustRouter libraries.
 * All loading, configuration, and routing logic lives in ch_cmdp.routing.rustRouting.
 * Keep this class name and the native signatures in sync with the upstream exported symbols.
 */
public final class NativePtRouter {
    private NativePtRouter() { }

    public static native long open(String snapshot, String costs);

    public static native int protocolVersion();

    public static native double[] route(
            long handle,
            long departureMillis,
            int maxBoardings,
            long maxDurationMillis,
            int[] accessStopDurationPairs,
            int[] egressStopDurationPairs);

    public static native int coordinateProtocolVersion();

    public static native double[] routeCoordinates(long handle, long departure, int boardings,
            long duration, double originX, double originY, double destinationX, double destinationY);

    public static native int coordinatePolicyVersion();

    public static native double[] routeCoordinatesDetailed(long handle, long departure, int boardings,
            long duration, double originX, double originY, double destinationX, double destinationY);

    public static native void close(long handle);
}
