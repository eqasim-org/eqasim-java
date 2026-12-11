package org.eqasim.switzerland.ch_cmdp.routing;

import java.nio.file.Path;
import org.eqasim.switzerland.ch_cmdp.routing.bike.BikeConfigGroup;
import org.eqasim.switzerland.ch_cmdp.routing.walk.WalkConfigGroup;
import org.matsim.core.config.Config;
import org.matsim.core.config.ConfigGroup;
import org.matsim.core.config.ConfigUtils;

/** Preserve resolved CSV locations when a scenario adapter or final writer relocates the configuration. */
public final class RoutingFilePaths {
    private RoutingFilePaths() { }

    public static String relativeTo(String file, Config source, Path outputConfig) {
        if (file.isBlank()) return file;
        try {
            var resolved = ConfigGroup.getInputFileURL(source.getContext(), file);
            if (!"file".equals(resolved.getProtocol())) return resolved.toString();
            var input = Path.of(resolved.toURI()).toAbsolutePath().normalize();
            var output = outputConfig.toAbsolutePath().normalize().getParent();
            try { return output.relativize(input).toString().replace('\\', '/'); }
            catch (IllegalArgumentException differentDrive) { return input.toString(); }
        } catch (java.net.URISyntaxException e) { throw new IllegalArgumentException("Invalid routing file path: " + file, e); }
    }

    /** Mutate only the export copy; live tables and their original config context remain untouched. */
    public static void relocate(Config exported, Path outputConfig) {
        if (exported.getModules().containsKey(WalkConfigGroup.GROUP_NAME)) {
            var file = ConfigUtils.addOrGetModule(exported, WalkConfigGroup.class).getPrecomputed();
            file.setFile(relativeTo(file.getFile(), exported, outputConfig));
        }
        if (exported.getModules().containsKey(BikeConfigGroup.GROUP_NAME)) {
            var file = ConfigUtils.addOrGetModule(exported, BikeConfigGroup.class).getPrecomputed();
            file.setFile(relativeTo(file.getFile(), exported, outputConfig));
        }
        try { exported.setContext(outputConfig.toAbsolutePath().normalize().toUri().toURL()); }
        catch (java.net.MalformedURLException e) { throw new IllegalArgumentException("Invalid output config path: " + outputConfig, e); }
    }
}
