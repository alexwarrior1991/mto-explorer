package com.alejandro.mtoexplorer.jobs;

import com.alejandro.mtoexplorer.config.ExplorerConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** El predicado que salta el vigilante. Sin Quarkus: la configuración es un mock. */
class DataDirMissingTest {

    @TempDir
    Path dir;

    @Test
    void skipsWithoutDataDir() {
        assertTrue(predicate(Optional.empty()).test(null));
        assertTrue(predicate(Optional.of(dir.resolve("no-existe"))).test(null));
    }

    @Test
    void runsWhenTheDataDirExists() {
        assertFalse(predicate(Optional.of(dir)).test(null));
    }

    private static DataDirMissing predicate(Optional<Path> dataDir) {
        ExplorerConfig config = mock(ExplorerConfig.class);
        when(config.dataDir()).thenReturn(dataDir);
        return new DataDirMissing(config);
    }
}
