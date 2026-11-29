package com.argutus.npcs.store;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * §39 (1.5.4, audit MED-8): every store save goes through
 * temp-file + atomic rename — the live file is replaced whole, the
 * temp file never lingers, and a re-save overwrites cleanly.
 */
class AtomicFilesTest {

    @TempDir Path dir;

    @Test void saveWritesLiveFileAndLeavesNoTemp() throws Exception {
        File live = dir.resolve("data.yml").toFile();
        YamlConfiguration y = new YamlConfiguration();
        y.set("answer", 42);
        AtomicFiles.saveYaml(y, live);
        assertTrue(live.exists());
        assertEquals(42, YamlConfiguration.loadConfiguration(live).getInt("answer"));
        assertFalse(dir.resolve("data.yml.tmp").toFile().exists());
    }

    @Test void resaveReplacesContentAtomically() throws Exception {
        File live = dir.resolve("data.yml").toFile();
        YamlConfiguration y1 = new YamlConfiguration();
        y1.set("v", "one");
        AtomicFiles.saveYaml(y1, live);
        YamlConfiguration y2 = new YamlConfiguration();
        y2.set("v", "two");
        AtomicFiles.saveYaml(y2, live);
        assertEquals("two", YamlConfiguration.loadConfiguration(live).getString("v"));
        assertTrue(Files.readString(live.toPath()).contains("two"));
    }

    @Test void saveCreatesMissingParentDirectory() throws Exception {
        File live = dir.resolve("sub/dir/data.yml").toFile();
        YamlConfiguration y = new YamlConfiguration();
        y.set("x", 1);
        AtomicFiles.saveYaml(y, live);
        assertTrue(live.exists());
    }
}
