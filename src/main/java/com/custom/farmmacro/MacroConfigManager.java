package com.custom.farmmacro;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Persistence:
 * <ul>
 *   <li>config/farm_macro.json  - the ACTIVE steps, loop flag and fail-safe settings (same file v1 used)</li>
 *   <li>config/farmmacro/*.json - one file per named preset (kept in memory by MacroEngine as well)</li>
 * </ul>
 * v1 config files (only loopEnabled + steps) still load: the missing sections keep their defaults.
 */
public final class MacroConfigManager {

    private static final Logger LOGGER = LoggerFactory.getLogger("farmmacro");
    private static final String FILE_NAME = "farm_macro.json";
    private static final String PRESET_DIR_NAME = "farmmacro";
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private MacroConfigManager() {
    }

    /** On-disk shape of config/farm_macro.json. */
    private static final class ConfigData {
        boolean loopEnabled = false;
        List<MacroStep> steps = new ArrayList<>();
        MacroEngine.FailSafeSettings failSafe = new MacroEngine.FailSafeSettings();
        /** v2.2. Missing in older files: the defaults (auto-eat OFF) are kept. */
        MacroEngine.AutoEatSettings autoEat = new MacroEngine.AutoEatSettings();
    }

    /** On-disk shape of one preset file. */
    private static final class PresetFile {
        String name = "";
        boolean loopEnabled = false;
        List<MacroStep> steps = new ArrayList<>();
    }

    public static Path getPath() {
        return FabricLoader.getInstance().getConfigDir().resolve(FILE_NAME);
    }

    public static Path getPresetDir() {
        return FabricLoader.getInstance().getConfigDir().resolve(PRESET_DIR_NAME);
    }

    public static List<MacroStep> defaultSteps() {
        List<MacroStep> list = new ArrayList<>();
        list.add(new MacroStep(MacroStep.ActionType.WALK_FORWARD, 500L));
        list.add(new MacroStep(MacroStep.ActionType.RIGHT_CLICK_WORLD, 500L));
        list.add(new MacroStep(MacroStep.ActionType.WAIT, 2_700_000L)); // 45 minutes
        return list;
    }

    // =====================================================================================
    // Active config
    // =====================================================================================

    /** Startup load: active config + presets. Creates the active file with defaults on first launch. */
    public static void load(MacroEngine engine) {
        Path path = getPath();

        if (!Files.exists(path)) {
            engine.setSteps(defaultSteps());
            engine.setLoopEnabled(false);
            save(engine);
        } else {
            String error = readActiveConfig(engine);
            if (error != null) {
                // Do NOT overwrite the user's (possibly hand-edited) file here; just fall back in memory.
                LOGGER.warn("Could not read {} ({}), using defaults for this session", path, error);
                engine.setSteps(defaultSteps());
                engine.setLoopEnabled(false);
            }
        }
        loadPresetsFromDisk(engine);
    }

    /**
     * Manual reload (the GUI's Load button): re-reads the active config AND all preset files.
     * The caller is responsible for stopping the engine first. If the active file is missing or
     * unreadable, memory is left untouched.
     *
     * @return null on success, otherwise a short human-readable error
     */
    public static String loadFromDisk(MacroEngine engine) {
        String error = readActiveConfig(engine);
        if (error != null) {
            return error;
        }
        loadPresetsFromDisk(engine);
        return null;
    }

    private static String readActiveConfig(MacroEngine engine) {
        Path path = getPath();
        if (!Files.exists(path)) {
            return "config file not found";
        }

        try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            ConfigData data = GSON.fromJson(reader, ConfigData.class);
            if (data == null) {
                return "config file is empty";
            }

            List<MacroStep> loaded = new ArrayList<>();
            if (data.steps != null) {
                for (MacroStep step : data.steps) {
                    if (step != null && step.sanitize()) {
                        loaded.add(step);
                    }
                }
            }

            engine.setSteps(loaded);
            engine.setLoopEnabled(data.loopEnabled);
            if (data.failSafe != null) {
                engine.setFailSafe(data.failSafe);
            } else {
                engine.setFailSafe(new MacroEngine.FailSafeSettings());
            }
            if (data.autoEat != null) {
                engine.setAutoEat(data.autoEat);
            } else {
                engine.setAutoEat(new MacroEngine.AutoEatSettings());
            }
            return null;
        } catch (IOException | JsonParseException e) {
            LOGGER.warn("Failed to read {}", path, e);
            String msg = e.getMessage();
            return msg == null || msg.isEmpty() ? e.getClass().getSimpleName() : msg;
        }
    }

    public static boolean save(MacroEngine engine) {
        ConfigData data = new ConfigData();
        data.loopEnabled = engine.isLoopEnabled();
        data.steps = new ArrayList<>(engine.getSteps());
        data.failSafe = engine.getFailSafe();
        data.autoEat = engine.getAutoEat();
        return writeJson(getPath(), GSON.toJson(data));
    }

    // =====================================================================================
    // Presets: memory (MacroEngine) + disk (config/farmmacro/*.json)
    // =====================================================================================

    /** Saves the current active steps as a named preset, in memory and on disk. */
    public static boolean savePreset(MacroEngine engine, String rawName) {
        String name = MacroEngine.cleanPresetName(rawName);
        if (name.isEmpty() || !engine.savePreset(name)) {
            return false;
        }
        MacroEngine.Preset preset = engine.getPreset(name);
        if (preset == null) {
            return false;
        }
        PresetFile file = new PresetFile();
        file.name = name;
        file.loopEnabled = preset.loopEnabled;
        file.steps = new ArrayList<>(preset.steps);
        return writeJson(getPresetDir().resolve(presetFileName(name)), GSON.toJson(file));
    }

    /** Deletes a preset from memory and from disk. */
    public static boolean deletePreset(MacroEngine engine, String rawName) {
        String name = MacroEngine.cleanPresetName(rawName);
        boolean existed = engine.deletePreset(name);
        try {
            Files.deleteIfExists(getPresetDir().resolve(presetFileName(name)));
        } catch (IOException e) {
            LOGGER.warn("Could not delete preset file for \"{}\"", name, e);
        }
        return existed;
    }

    /** Names of the presets currently stored on disk (sorted, case-insensitive). */
    public static List<String> listPresetNamesOnDisk() {
        return new ArrayList<>(readPresetFiles().keySet());
    }

    /** Replaces the presets in memory with whatever is on disk. */
    public static void loadPresetsFromDisk(MacroEngine engine) {
        engine.setPresets(new LinkedHashMap<>(readPresetFiles()));
    }

    private static Map<String, MacroEngine.Preset> readPresetFiles() {
        Map<String, MacroEngine.Preset> result = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        Path dir = getPresetDir();
        if (!Files.isDirectory(dir)) {
            return result;
        }

        try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir, "*.json")) {
            for (Path p : stream) {
                try (Reader reader = Files.newBufferedReader(p, StandardCharsets.UTF_8)) {
                    PresetFile file = GSON.fromJson(reader, PresetFile.class);
                    if (file == null) {
                        continue;
                    }
                    String name = MacroEngine.cleanPresetName(file.name);
                    if (name.isEmpty()) {
                        String stem = p.getFileName().toString();
                        name = MacroEngine.cleanPresetName(stem.substring(0, stem.length() - ".json".length()));
                    }
                    if (name.isEmpty()) {
                        continue;
                    }
                    MacroEngine.Preset preset = new MacroEngine.Preset();
                    preset.loopEnabled = file.loopEnabled;
                    if (file.steps != null) {
                        for (MacroStep s : file.steps) {
                            if (s != null && s.sanitize()) {
                                preset.steps.add(s);
                            }
                        }
                    }
                    result.put(name, preset);
                } catch (IOException | JsonParseException e) {
                    LOGGER.warn("Skipping unreadable preset file {}", p, e);
                }
            }
        } catch (IOException e) {
            LOGGER.warn("Could not list presets in {}", dir, e);
        }
        return result;
    }

    /**
     * Filesystem-safe, case-insensitive-safe file name for a preset name.
     * "Wheat Farm" -> "wheat farm-1a2b.json" (the exact name is stored inside the file).
     */
    static String presetFileName(String name) {
        String base = name.replaceAll("[^A-Za-z0-9._ -]", "_").trim();
        while (base.endsWith(".") || base.endsWith(" ")) {
            base = base.substring(0, base.length() - 1);
        }
        if (base.isEmpty()) {
            base = "preset";
        }
        String lower = base.toLowerCase(Locale.ROOT);
        if (!lower.equals(name)) {
            lower = lower + "-" + String.format(Locale.ROOT, "%04x", name.hashCode() & 0xFFFF);
        }
        return lower + ".json";
    }

    // =====================================================================================
    // IO helper
    // =====================================================================================

    private static boolean writeJson(Path path, String json) {
        Path tmp = path.resolveSibling(path.getFileName().toString() + ".tmp");
        try {
            Files.createDirectories(path.getParent());
            Files.writeString(tmp, json, StandardCharsets.UTF_8);
            try {
                Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING);
            }
            return true;
        } catch (IOException e) {
            LOGGER.error("Failed to write {}", path, e);
            return false;
        }
    }
}
