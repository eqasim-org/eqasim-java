package org.eqasim.switzerland.ch_cmdp.utils.pt;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.eqasim.switzerland.ch_cmdp.utils.pt.PtAnalysisConfigGroup.OutputIterations;
import org.matsim.core.controler.events.IterationEndsEvent;
import org.matsim.core.controler.events.IterationStartsEvent;
import org.matsim.core.controler.listener.IterationEndsListener;
import org.matsim.core.controler.listener.IterationStartsListener;
import org.matsim.core.events.handler.EventHandler;

/**
 * Listens to the events of the iterations of an output only (PtAnalysisConfigGroup): the handler is added at the start
 * of such an iteration, removed and written at its end, then cleared. The last iteration writes to the output
 * directory, the others to their iteration directory.
 */
public abstract class PtOutputAnalyser implements IterationStartsListener, IterationEndsListener {
    private static final Logger logger = LogManager.getLogger(PtOutputAnalyser.class);

    /** A handler of the events of an iteration that writes what it counted. */
    public interface Output extends EventHandler {
        void writeCSV(String path) throws IOException;
    }

    private final Output handler;
    private final String fileName;
    private final OutputIterations iterations;
    private boolean analysisActive = false;

    protected PtOutputAnalyser(Output handler, String fileName, OutputIterations iterations) {
        this.handler = handler;
        this.fileName = fileName;
        this.iterations = iterations;
    }

    @Override
    public void notifyIterationStarts(IterationStartsEvent event) {
        int lastIteration = event.getServices().getConfig().controller().getLastIteration();
        if (iterations.isActive(event.getIteration(), lastIteration)) {
            // The handler is detached between analysis iterations, so reset it explicitly.
            handler.reset(event.getIteration());
            event.getServices().getEvents().addHandler(handler);
            analysisActive = true;
        }
    }

    @SuppressWarnings("deprecation")
    @Override
    public void notifyIterationEnds(IterationEndsEvent event) {
        if (!analysisActive) {
            return;
        }
        analysisActive = false;
        event.getServices().getEvents().removeHandler(handler);
        var output = event.getServices().getControlerIO();
        String fullPath = event.getIteration() == event.getServices().getConfig().controller().getLastIteration()
                ? output.getOutputFilename(fileName)
                : output.getIterationFilename(event.getIteration(), fileName);
        try {
            Files.createDirectories(Path.of(fullPath).toAbsolutePath().getParent());
            handler.writeCSV(fullPath);
            logger.info("{} of iteration {} written to: {}", fileName, event.getIteration(), fullPath);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to write " + fileName + " to " + fullPath, e);
        } finally {
            // Release the data now rather than keeping it until the next analysed iteration.
            handler.reset(event.getIteration());
        }
    }
}
