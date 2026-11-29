package com.custom.farmmacro;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/** Loads / saves the step list and loop flag to config/farm_macro.json. */
public final class MacroConfigManager {

    private static final String FILE_NAME = "farm_macro.json";
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private MacroConfigManager() {
    }

    /** On-disk shape. */
    private static final class ConfigData {
        boolean loopEnabled = false;
        List<MacroStep> steps = new ArrayList<>();
    }

    public static Path getPath() {
        return FabricLoader.getInstance().getConfigDir().resolve(FILE_NAME);
    }

    public static List<MacroStep> defaultSteps() {
        List<MacroStep> list = new ArrayList<>();
        list.add(new MacroStep(MacroStep.ActionType.WALK_FORWARD, 500L));
        list.add(new MacroStep(MacroStep.ActionType.RIGHT_CLICK_WORLD, 500L));
        list.add(new MacroStep(MacroStep.ActionType.WAIT, 2_700_000L)); // 45 minutes
        return list;
    }

    public static void load(MacroEngine engine) {
        Path path = getPath();

        if (!Files.exists(path)) {
            engine.setSteps(defaultSteps());
            engine.setLoopEnabled(false);
            save(engine);
            return;
        }

        try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            ConfigData data = GSON.fromJson(reader, ConfigData.class);
            if (data == null) {
                throw new JsonParseException("config file is empty");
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
        } catch (IOException | JsonParseException e) {
            // Do NOT overwrite the user's (possibly hand-edited) file here; just fall back in memory.
            FarmMacroMod.LOGGER.warn("Could not read {}, using defaults for this session", path, e);
            engine.setSteps(defaultSteps());
            engine.setLoopEnabled(false);
        }
    }

    public static boolean save(MacroEngine engine) {
        ConfigData data = new ConfigData();
        data.loopEnabled = engine.isLoopEnabled();
        data.steps = new ArrayList<>(engine.getSteps());

        Path path = getPath();
        Path tmp = path.resolveSibling(FILE_NAME + ".tmp");
        try {
            Files.createDirectories(path.getParent());
            Files.writeString(tmp, GSON.toJson(data), StandardCharsets.UTF_8);
            try {
                Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING);
            }
            return true;
        } catch (IOException e) {
            FarmMacroMod.LOGGER.error("Failed to save {}", path, e);
            return false;
        }
    }
}
