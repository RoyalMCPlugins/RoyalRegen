package com.mystipixel.royalregen.discovery;

import com.mystipixel.royalregen.util.DataFiles;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;

/** {@code discovered.yml}, where discoveries were kept up to 2026.52: a list of zones per player. */
final class OldDiscoveries {

    static final String FILE = "discovered.yml";
    /** Added to the name of a file whose contents are in the database now. */
    static final String IMPORTED = ".imported";

    private OldDiscoveries() {
    }

    /** Takes the file over, once. A damaged one is put aside and reported. */
    static void importInto(DiscoveryTable table, File folder, Logger logger) throws SQLException, IOException {
        File file = new File(folder, FILE);
        if (!file.isFile()) {
            return;
        }
        String problem = null;
        try {
            // an old version left an empty file when the server died while it was saving
            if (file.length() == 0) {
                problem = "it is empty";
            } else {
                List<DiscoveryTable.Found> found = read(DataFiles.load(file), logger);
                table.addAll(found);
                logger.info("Took over " + found.size() + " discovered zone(s) from " + FILE + ".");
            }
        } catch (InvalidConfigurationException e) {
            problem = "it could not be read (" + e.getMessage() + ")";
        }
        if (problem == null) {
            putAside(file);
        } else {
            File copy = DataFiles.keepCorruptCopy(file);
            Files.delete(file.toPath());
            logger.severe(FILE + " is damaged: " + problem + ". No discoveries were taken over from it, so players"
                    + " will see the first-visit title again. The damaged file was kept as " + copy.getName() + ".");
        }
    }

    private static List<DiscoveryTable.Found> read(YamlConfiguration yaml, Logger logger) {
        List<DiscoveryTable.Found> found = new ArrayList<>();
        long now = System.currentTimeMillis();
        for (String key : yaml.getKeys(false)) {
            try {
                String player = UUID.fromString(key).toString();
                for (String zone : yaml.getStringList(key)) {
                    found.add(new DiscoveryTable.Found(DiscoveryTable.NO_PROFILE, player, zone, now));
                }
            } catch (IllegalArgumentException notAUuid) {
                logger.warning(FILE + " has an entry that isn't a player id: " + key);
            }
        }
        return found;
    }

    static void putAside(File file) throws IOException {
        Path to = file.toPath().resolveSibling(file.getName() + IMPORTED);
        Files.move(file.toPath(), to, StandardCopyOption.REPLACE_EXISTING);
    }
}
