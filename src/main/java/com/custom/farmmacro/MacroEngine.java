package com.custom.farmmacro;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.client.input.KeyInput;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.option.GameOptions;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.screen.Generic3x3ContainerScreenHandler;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.screen.HopperScreenHandler;
import net.minecraft.screen.PlayerScreenHandler;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.ShulkerBoxScreenHandler;
import net.minecraft.screen.slot.Slot;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.math.MathHelper;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Shared macro controller. Lives independently of any GUI screen and is driven by
 * ClientTickEvents.END_CLIENT_TICK (see FarmMacroMod).
 *
 * Step durations use System.nanoTime() (wall clock), never tick counting, so a 45 minute WAIT stays
 * accurate even when the server's TPS drops. Every step additionally runs for at least one client tick
 * (see stepTicks), so 0.05s / 0.1s steps are never skipped before the game has processed them.
 *
 * No gameplay step uses raw GLFW key codes: movement / click / use go through the player's own
 * KeyBindings, hotbar selection through PlayerInventory, inventory work through SlotActionType clicks.
 */
public final class MacroEngine {

    private static final Logger LOGGER = LoggerFactory.getLogger("farmmacro");
    private static final MacroEngine INSTANCE = new MacroEngine();

    public static MacroEngine get() {
        return INSTANCE;
    }

    public static final int MAX_PRESET_NAME = 32;

    /** CHEST_QUICK_MOVE_ALL: one slot every 3 client ticks. */
    private static final int CHEST_INTERVAL_TICKS = 3;
    /** TAKE_FROM_CONTAINER: one slot per client tick. */
    private static final int TAKE_INTERVAL_TICKS = 1;
    /** PUT_ALL_IN_CONTAINER / PUT_ONE_IN_CONTAINER: one deposit click every 2 client ticks. */
    private static final int PUT_INTERVAL_TICKS = 2;
    /** Container-wait timeouts are never shorter than one client tick (50 ms). */
    private static final long MIN_TIMEOUT_NANOS = 50_000_000L;
    /** Ticks to wait after a container opens so the server's slot contents have arrived. */
    private static final int CONTAINER_SYNC_GRACE_TICKS = 5;
    /** Completion-driven steps with duration 0 wait this long before giving up. */
    private static final long DEFAULT_TIMEOUT_MS = 3000L;
    /** Max timer overshoot carried into the next step (drift-free long loops without bursts after lag). */
    private static final long MAX_CARRY_NANOS = 100_000_000L;

    private static final int PLAYER_INVENTORY_SLOTS = 36;
    private static final int MAIN_INV_FIRST = 9;   // player screen handler slots 9..35 = main inventory
    private static final int MAIN_INV_LAST = 35;
    private static final int HOTBAR_FIRST = 36;    // player screen handler slots 36..44 = hotbar
    /** Safety valve so a rejected click can never loop forever. */
    private static final int MAX_RESTOCK_CLICKS = 40;

    // ---- v2.2: fast move ----
    /** Fast Move: slot clicks processed per client tick (paced mode is always one click per interval). */
    private static final int FAST_CLICKS_PER_TICK = 4;
    /** Fast Move: shorter wait after a container opens (the slot contents arrive together with the open packet). */
    private static final int FAST_SYNC_GRACE_TICKS = 2;
    /**
     * Safety valve for FILL_CONTAINER_UNTIL_FULL: at most this many clicks per FILL_CLICK_WINDOW_NANOS, so a server
     * that keeps rejecting clicks can never turn the scan into click spam, while a long Wait (s) window still works.
     */
    private static final int MAX_FILL_CLICKS = 540;
    private static final long FILL_CLICK_WINDOW_NANOS = 60_000_000_000L;
    /** CLICK_MENU_SLOT pacing: hover / settle before the click, brief hold after it (ticks, 20 per second). */
    private static final int MENU_HOVER_MIN_TICKS = 2; // 0.10 s
    private static final int MENU_HOVER_MAX_TICKS = 4; // 0.20 s
    private static final int MENU_HOLD_MIN_TICKS = 2;  // 0.10 s
    private static final int MENU_HOLD_MAX_TICKS = 3;  // 0.15 s
    private static final int FILL_FULL = -1;
    private static final int FILL_NO_ITEMS = -2;

    // ---- v2.2: auto-eat ----
    /** Food level at which the player cannot eat any further. */
    private static final int MAX_FOOD_LEVEL = 20;
    /**
     * Auto-eat gives up when NOTHING happened for this long (no bite started, no food item consumed, hunger
     * unchanged). One bite takes at most about 2 s, so a healthy multi-bite meal never trips this.
     */
    private static final long EAT_STALL_NANOS = 8_000_000_000L;
    /** Absolute upper bound for ONE meal (20 bites of the weakest food fit comfortably). */
    private static final long EAT_MAX_TOTAL_NANOS = 120_000_000_000L;
    /** After a failed meal (no food / no progress) auto-eat stays quiet for this long. */
    private static final long EAT_RETRY_COOLDOWN_NANOS = 30_000_000_000L;
    /** Upper bound for use attempts in one meal (bites + failed attempts). */
    private static final int EAT_MAX_USE_STARTS = 80;
    private static final int EAT_USE_RETRY_TICKS = 3;
    /** After a bite ends, wait this long for the server's hunger update before starting the next bite. */
    private static final int EAT_BITE_SETTLE_TICKS = 4;
    /** v2.3: after force-closing a screen, wait this long so the server registers the close before the hotbar is touched. */
    private static final int EAT_CLOSE_SETTLE_TICKS = 3;
    /** v2.3: how often a screen that keeps coming back is closed again before auto-eat gives up. */
    private static final int EAT_CLOSE_MAX_ATTEMPTS = 5;
    /**
     * v2.3: auto-eat will not close a container (or start eating next to a step that opens one) while a container step
     * is due within this much macro time, so right-click -> deposit / take / menu-click sequences are never broken.
     */
    private static final long EAT_HOLDOFF_HORIZON_NANOS = 15_000_000_000L;
    /** Safety net: the hold-off never delays eating by more than this; after that hunger wins. */
    private static final long EAT_HOLDOFF_MAX_NANOS = 20_000_000_000L;

    // ---- v2.2: low-health logout guard ----
    /** No logout for this long after a teleport-sized jump or a dimension / world change. */
    private static final long GUARD_HOLDOFF_NANOS = 10_000_000_000L;
    /** Logout needs real damage within this window (a frozen player with old low health never has it). */
    private static final long GUARD_DAMAGE_WINDOW_NANOS = 10_000_000_000L;
    private static final double GUARD_TELEPORT_BLOCKS = 5.0;
    /** Slowness this strong means "cannot walk": treated as a staff freeze. */
    private static final int FROZEN_SLOWNESS_AMPLIFIER = 6;

    // ---- v2.2: held-key bit mask ----
    private static final int KEY_FWD = 1;
    private static final int KEY_BACK = 2;
    private static final int KEY_LEFT = 4;
    private static final int KEY_RIGHT = 8;
    private static final int KEY_ATTACK = 16;
    private static final int KEY_USE = 32;
    private static final int KEY_JUMP = 64;

    // =====================================================================================
    // Nested config types (persisted by MacroConfigManager)
    // =====================================================================================

    /** A named, saved farm setup. */
    public static final class Preset {
        public boolean loopEnabled = false;
        public List<MacroStep> steps = new ArrayList<>();
    }

    /** Auto-stop conditions. A threshold of 0 disables that individual check. */
    public static final class FailSafeSettings {
        public boolean enabled = true;
        /**
         * Stop when the tool's remaining uses are at or below this. By default this is only checked right before /
         * while a step attacks, mines or uses an item (see stopOnLowHeldTool). 0 disables the check.
         */
        public int minDurability = 15;
        /** Stop when health (in half hearts) falls below this. */
        public float minHealth = 6.0f;
        /** Stop when health falls by at least this much in a single tick. */
        public float maxHealthDropPerTick = 6.0f;
        /** Stop when the player moves farther than this (blocks) in a single tick (teleport). */
        public double maxMovePerTick = 5.0;
        /** v2.2: disconnect from the server when health falls to this many hearts or fewer (after real damage). */
        public boolean lowHealthDisconnect = false;
        public float disconnectHearts = 2.0f;
        /**
         * v2.3: false (default) = a low tool only stops the macro when a step is about to use it (attack, mine, item use).
         * true = merely HOLDING a low tool stops the macro, whatever step is running.
         */
        public boolean stopOnLowHeldTool = false;

        public void sanitize() {
            minDurability = Math.max(0, Math.min(minDurability, 100_000));
            minHealth = Float.isFinite(minHealth) ? Math.max(0f, Math.min(minHealth, 1024f)) : 6.0f;
            maxHealthDropPerTick = Float.isFinite(maxHealthDropPerTick) ? Math.max(0f, Math.min(maxHealthDropPerTick, 1024f)) : 6.0f;
            maxMovePerTick = Double.isFinite(maxMovePerTick) ? Math.max(0.0, Math.min(maxMovePerTick, 100_000.0)) : 5.0;
            disconnectHearts = Float.isFinite(disconnectHearts) ? Math.max(0f, Math.min(disconnectHearts, 512f)) : 2.0f;
        }

        public void copyFrom(FailSafeSettings o) {
            enabled = o.enabled;
            minDurability = o.minDurability;
            minHealth = o.minHealth;
            maxHealthDropPerTick = o.maxHealthDropPerTick;
            maxMovePerTick = o.maxMovePerTick;
            lowHealthDisconnect = o.lowHealthDisconnect;
            disconnectHearts = o.disconnectHearts;
            stopOnLowHeldTool = o.stopOnLowHeldTool;
            sanitize();
        }
    }

    /** v2.2 auto-eat (global, stored in config/farm_macro.json next to the fail-safes). */
    public static final class AutoEatSettings {
        public boolean enabled = false;
        /** Hotbar slot 1..9 that holds the food. */
        public int foodSlot = 9;
        /** Eat when the food level (hunger points, 20 = full) is at or below this. */
        public int hungerThreshold = 14;

        public void sanitize() {
            foodSlot = Math.max(1, Math.min(9, foodSlot));
            hungerThreshold = Math.max(1, Math.min(19, hungerThreshold));
        }

        public void copyFrom(AutoEatSettings o) {
            enabled = o.enabled;
            foodSlot = o.foodSlot;
            hungerThreshold = o.hungerThreshold;
            sanitize();
        }
    }

    /** One independently running movement / hold-click action of the current step group. */
    private static final class Channel {
        final MacroStep step;
        final long jitterNanos;
        long endNanos;
        boolean done;
        /** JUMP_ONCE only: the single key pulse has been released and must not be pressed again. */
        boolean pulseSpent;

        Channel(MacroStep step, long startNanos) {
            this.step = step;
            this.jitterNanos = rollJitterNanos(step);
            this.endNanos = startNanos + step.durationMs * 1_000_000L + this.jitterNanos;
        }
    }

    // ---- user data (edited by the GUI, persisted by MacroConfigManager) ----
    private final List<MacroStep> steps = new ArrayList<>();
    private boolean loopEnabled = false;
    private final Map<String, Preset> presets = new LinkedHashMap<>();
    private final FailSafeSettings failSafe = new FailSafeSettings();
    private final AutoEatSettings autoEat = new AutoEatSettings();

    // ---- runtime state (client thread only) ----
    private boolean running = false;
    private boolean skipNextTick = false;
    private boolean restartPending = false;
    private int stepIndex = 0;
    private int orphanNextIndex = -1;
    private MacroStep current = null;
    private long stepStartNanos = 0L;
    private int stepTicks = 0;

    // step group: movement / hold-click steps flagged "With Previous" run together as channels
    private final List<Channel> channels = new ArrayList<>();
    private int heldMask = 0;
    private boolean sprintHeldByMacro = false;
    private boolean sneakHeldByMacro = false;

    // completion-driven steps (containers, restock, menu click) + per-step jitter
    private boolean stepFinished;
    private long finishedAtNanos;

    // FILL_CONTAINER_UNTIL_FULL
    private boolean fillReady;
    private long fillReadyNanos;
    private int fillClicks;
    /** Per player slot: the item the container rejected there (so a different item in that slot is still tried). */
    private final ItemStack[] fillStuck = new ItemStack[PLAYER_INVENTORY_SLOTS];
    private long fillClickWindowNanos;

    // CLICK_MENU_SLOT
    private int menuPhase;   // 0 = waiting for open + slot, 1 = hover / settle, 2 = click sent, brief hold
    private int menuTicks;

    // auto-eat
    private int eatPhase;            // 0 = idle, 1 = eating, 2 = closing a screen first (v2.3)
    private long eatStartNanos;
    private int eatPrevSlot = -1;
    private int eatUseStarts;
    private int eatTicks;
    private int eatNextUseTick;      // earliest eatTicks value at which the next bite may be started
    private long eatProgressNanos;   // last time a bite started / an item was consumed / hunger rose
    private int eatLastFood;
    private int eatLastCount;
    private boolean eatWasUsing;
    private int eatCloseTicks;
    private int eatCloseAttempts;
    private boolean eatHoldOffSet;
    private long eatHoldOffStart;
    private boolean eatCooldownSet;
    private long eatCooldownStart;

    // low-health logout guard (independent of the macro's own fail-safes)
    private boolean guardArmed;
    private ClientPlayerEntity guardPlayer;
    private Object guardDimension;
    private double guardX;
    private double guardY;
    private double guardZ;
    private float guardHealth;
    private boolean guardHoldoffSet;
    private long guardHoldoffStart;
    private boolean guardDamageSet;
    private long guardDamageAt;

    // LOOK_AT
    private float lookStartYaw;
    private float lookStartPitch;
    private float lookYawDelta;
    private float lookEndPitch;

    // container transfer (CHEST_QUICK_MOVE_ALL / TAKE_FROM_CONTAINER)
    private int transferCursor;
    private int ticksSinceClick;
    private int containerOpenTicks;

    // RESTOCK_HOTBAR
    private int restockPhase;
    private int restockSource;
    private int restockClicks;

    // DROP_ITEM
    private boolean dropDone;

    // PUT_ONE_IN_CONTAINER
    private boolean depositDone;

    // last non-empty item id seen per hotbar slot (default filter for RESTOCK_HOTBAR)
    private final String[] lastHotbarItemId = new String[9];

    // fail-safe baselines
    private ClientPlayerEntity lastPlayer;
    private Object lastDimension;
    private double lastX;
    private double lastY;
    private double lastZ;
    private float lastHealth;

    private MacroEngine() {
    }

    // =====================================================================================
    // Step list / config accessors
    // =====================================================================================

    public List<MacroStep> getSteps() {
        return Collections.unmodifiableList(steps);
    }

    public void setSteps(List<MacroStep> newSteps) {
        steps.clear();
        steps.addAll(newSteps);
    }

    public void addStep(MacroStep step) {
        steps.add(step);
    }

    public void insertStep(int index, MacroStep step) {
        steps.add(Math.max(0, Math.min(index, steps.size())), step);
    }

    /** Replaces the step at exactly this index. If it is the running step, it restarts with the new values. */
    public void replaceStep(int index, MacroStep step) {
        if (index < 0 || index >= steps.size()) {
            return;
        }
        MacroStep old = steps.get(index);
        steps.set(index, step);
        if (running && old == current) {
            current = step;
            restartPending = true;
        }
    }

    public void removeStep(int index) {
        if (index < 0 || index >= steps.size()) {
            return;
        }
        MacroStep removed = steps.remove(index);
        if (running && removed == current) {
            orphanNextIndex = index; // whatever now sits at this index is the step that follows
        }
    }

    public void moveStep(int index, int delta) {
        int target = index + delta;
        if (index < 0 || index >= steps.size() || target < 0 || target >= steps.size()) {
            return;
        }
        Collections.swap(steps, index, target);
    }

    public boolean isLoopEnabled() {
        return loopEnabled;
    }

    public void setLoopEnabled(boolean loopEnabled) {
        this.loopEnabled = loopEnabled;
    }

    public FailSafeSettings getFailSafe() {
        return failSafe;
    }

    public void setFailSafe(FailSafeSettings settings) {
        failSafe.copyFrom(settings);
    }

    public AutoEatSettings getAutoEat() {
        return autoEat;
    }

    public void setAutoEat(AutoEatSettings settings) {
        autoEat.copyFrom(settings);
    }

    // =====================================================================================
    // Presets (memory; MacroConfigManager mirrors them to config/farmmacro/)
    // =====================================================================================

    public static String cleanPresetName(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.trim();
        if (s.length() > MAX_PRESET_NAME) {
            s = s.substring(0, MAX_PRESET_NAME).trim();
        }
        return s;
    }

    public static List<MacroStep> copySteps(List<MacroStep> source) {
        List<MacroStep> out = new ArrayList<>();
        if (source != null) {
            for (MacroStep s : source) {
                if (s != null) {
                    out.add(s.copy());
                }
            }
        }
        return out;
    }

    public List<String> getPresetNames() {
        return new ArrayList<>(presets.keySet());
    }

    public Map<String, Preset> getPresets() {
        return Collections.unmodifiableMap(presets);
    }

    public Preset getPreset(String rawName) {
        return presets.get(cleanPresetName(rawName));
    }

    public boolean hasPreset(String rawName) {
        return presets.containsKey(cleanPresetName(rawName));
    }

    /** Stores a deep copy of the active steps + loop flag under this name (other presets are untouched). */
    public boolean savePreset(String rawName) {
        String name = cleanPresetName(rawName);
        if (name.isEmpty()) {
            return false;
        }
        Preset p = new Preset();
        p.loopEnabled = loopEnabled;
        p.steps = copySteps(steps);
        presets.put(name, p);
        return true;
    }

    /** Stops the macro if it is running, then replaces the active steps + loop flag with the preset's. */
    public boolean loadPreset(MinecraftClient client, String rawName) {
        Preset p = presets.get(cleanPresetName(rawName));
        if (p == null) {
            return false;
        }
        stopInternal(client, "Stopped (preset loaded)");
        steps.clear();
        steps.addAll(copySteps(p.steps));
        loopEnabled = p.loopEnabled;
        return true;
    }

    public boolean deletePreset(String rawName) {
        return presets.remove(cleanPresetName(rawName)) != null;
    }

    /** Replaces all presets in memory (used when (re)loading them from disk). */
    public void setPresets(Map<String, Preset> incoming) {
        presets.clear();
        if (incoming == null) {
            return;
        }
        for (Map.Entry<String, Preset> e : incoming.entrySet()) {
            String name = cleanPresetName(e.getKey());
            Preset src = e.getValue();
            if (name.isEmpty() || src == null) {
                continue;
            }
            Preset p = new Preset();
            p.loopEnabled = src.loopEnabled;
            if (src.steps != null) {
                for (MacroStep s : src.steps) {
                    if (s != null && s.sanitize()) {
                        p.steps.add(s);
                    }
                }
            }
            presets.put(name, p);
        }
    }

    // =====================================================================================
    // Status accessors (GUI / HUD)
    // =====================================================================================

    public boolean isRunning() {
        return running;
    }

    /** 0-based index of the active step (identity based, so it survives reordering in the GUI). */
    public int getCurrentStepIndex() {
        int idx = indexOfIdentity(current);
        return idx >= 0 ? idx : stepIndex;
    }

    public MacroStep getCurrentStep() {
        return running ? current : null;
    }

    /** Milliseconds left on the active step (completion-driven steps: left until their timeout; frozen while eating). */
    public long getRemainingMs() {
        if (!running || current == null) {
            return 0L;
        }
        long ref = eatPhase != 0 ? eatStartNanos : System.nanoTime();
        if (current.type == MacroStep.ActionType.FILL_CONTAINER_UNTIL_FULL && fillReady) {
            long waitedMs = (ref - fillReadyNanos) / 1_000_000L;
            return Math.max(0L, current.fillTimeoutMs - waitedMs);
        }
        if (channels.isEmpty()) {
            long elapsedMs = (ref - stepStartNanos) / 1_000_000L;
            return Math.max(0L, current.durationMs - elapsedMs);
        }
        long best = 0L;
        for (Channel ch : channels) {
            best = Math.max(best, (ch.endNanos - ref) / 1_000_000L);
        }
        return Math.max(0L, best);
    }

    // =====================================================================================
    // Control
    // =====================================================================================

    public boolean canStart(MinecraftClient client) {
        return client != null && client.player != null && client.world != null && !steps.isEmpty();
    }

    public boolean start(MinecraftClient client) {
        if (running) {
            return true;
        }
        if (!canStart(client)) {
            return false;
        }
        try {
            running = true;
            skipNextTick = true; // never complete a step in the same tick it was started
            resetBaselines(client);
            recordHotbar(client.player);
            resetAutoEat();
            armGuard();
            beginStep(client, 0, System.nanoTime());
            if (!running) {
                return true; // the tool gate stopped it before the first step (it already said why)
            }
            client.player.sendMessage(Text.literal("[Farm Macro] Started"), true);
            return true;
        } catch (Exception e) {
            LOGGER.error("Failed to start macro", e);
            stopInternal(client, "Stopped (error)");
            return false;
        }
    }

    public void toggle(MinecraftClient client) {
        if (running) {
            stopInternal(client, "Stopped");
        } else if (!start(client) && client.player != null) {
            client.player.sendMessage(Text.literal("[Farm Macro] Cannot start (no steps?)"), true);
        }
    }

    public void stop(MinecraftClient client) {
        stopInternal(client, "Stopped");
    }

    /** Always safe to call (also with a null player / during disconnect). */
    public void stop(MinecraftClient client, String reason) {
        stopInternal(client, reason);
    }

    private void stopInternal(MinecraftClient client, String reason) {
        stopInternal(client, reason, false);
    }

    /** @param keepGuard true only for fail-safe stops: the low-health logout guard keeps watching afterwards. */
    private void stopInternal(MinecraftClient client, String reason, boolean keepGuard) {
        boolean wasRunning = running;
        running = false;
        current = null;
        restartPending = false;
        skipNextTick = false;
        orphanNextIndex = -1;
        lastPlayer = null;
        lastDimension = null;
        channels.clear();
        if (!keepGuard) {
            guardArmed = false;
        }
        abortEat(client);
        releaseAllKeys(client);
        if (wasRunning && reason != null && client != null && client.player != null) {
            client.player.sendMessage(Text.literal("[Farm Macro] " + reason), true);
        }
    }

    /** Stops, releases keys and posts ONE message in chat (the engine is no longer running, so it cannot repeat). */
    private void failSafeStop(MinecraftClient client, String why) {
        stopInternal(client, null, true);
        LOGGER.info("Fail-safe triggered: {}", why);
        if (client != null && client.player != null) {
            client.player.sendMessage(Text.literal("[Farm Macro] FAIL-SAFE: stopped - " + why), false);
        }
    }

    /** Guarantees no movement / sprint / attack / use key stays stuck down. */
    public void releaseAllKeys(MinecraftClient client) {
        heldMask = 0;
        if (client == null || client.options == null) {
            sprintHeldByMacro = false;
            sneakHeldByMacro = false;
            return;
        }
        GameOptions o = client.options;
        o.forwardKey.setPressed(false);
        o.backKey.setPressed(false);
        o.leftKey.setPressed(false);
        o.rightKey.setPressed(false);
        o.attackKey.setPressed(false);
        o.useKey.setPressed(false);
        o.jumpKey.setPressed(false);
        if (sprintHeldByMacro) {
            setStickyKey(o.sprintKey, false);
        }
        sprintHeldByMacro = false;
        if (sneakHeldByMacro) {
            // sneakKey.setPressed(false) first; with "Toggle Sneak" a press flips it off (see setStickyKey)
            setStickyKey(o.sneakKey, false);
        }
        sneakHeldByMacro = false;
    }

    /**
     * Sprint (like sneak) can be a "toggle" key: there setPressed(true) FLIPS the state and setPressed(false) does
     * nothing. Only touch it when its state differs, and flip it with a press when it has to be turned off.
     */
    private static void setStickyKey(KeyBinding key, boolean down) {
        if (key.isPressed() == down) {
            return;
        }
        key.setPressed(down);
        if (!down && key.isPressed()) {
            key.setPressed(true);
        }
    }

    // =====================================================================================
    // Tick
    // =====================================================================================

    public void onTick(MinecraftClient client) {
        if (guardTick(client)) {
            return; // low-health logout fired
        }
        if (!running) {
            return;
        }
        if (skipNextTick) {
            skipNextTick = false;
            return;
        }
        try {
            ClientPlayerEntity player = client.player;
            if (player == null || client.world == null) {
                stopInternal(client, "Stopped (left world)");
                return;
            }
            if (!player.isAlive() || player.getHealth() <= 0.0f) {
                stopInternal(client, "Stopped (player died)");
                return;
            }
            if (checkFailSafes(client, player)) {
                return;
            }
            recordHotbar(player);

            if (restartPending) {
                restartPending = false;
                int idx = indexOfIdentity(current);
                beginStep(client, idx >= 0 ? idx : stepIndex, System.nanoTime());
                return;
            }

            MacroStep step = current;
            if (step == null || step.type == null) {
                stopInternal(client, "Stopped");
                return;
            }

            if (tickAutoEat(client, player)) {
                return; // auto-eat owns this tick; step timers are shifted by the time spent eating
            }

            stepTicks++;
            long now = System.nanoTime();
            long elapsed = now - stepStartNanos;
            long total = step.durationMs * 1_000_000L;

            // Held keys are re-asserted every tick: opening a screen calls KeyBinding.unpressAll().
            applyHeldKeys(client, now);

            switch (step.type) {
                case LOOK_AT -> applyLook(player, elapsed, total);
                case DROP_ITEM -> {
                    // The slot was selected in beginStep; the server learns about it at the start of this tick,
                    // so the drop packet is now guaranteed to hit the right slot.
                    if (!dropDone) {
                        dropDone = true;
                        doDrop(player);
                    }
                }
                case CHEST_QUICK_MOVE_ALL, TAKE_FROM_CONTAINER, PUT_ONE_IN_CONTAINER, PUT_ALL_IN_CONTAINER,
                     FILL_CONTAINER_UNTIL_FULL, CLICK_MENU_SLOT, RESTOCK_HOTBAR -> {
                    if (!stepFinished && tickCompletionStep(client, player, step, elapsed, total, now)) {
                        stepFinished = true;
                        finishedAtNanos = now;
                    }
                    if (stepFinished && now - finishedAtNanos >= leadJitterNanos()) {
                        advance(client, now, false);
                    }
                    return;
                }
                default -> {
                    // Walk / strafe / hold: handled by applyHeldKeys. Click / close / open / hotbar / enter act once
                    // in beginStep. WAIT does nothing. All of them wait out the remaining duration.
                }
            }

            if (stepTicks >= 1 && allChannelsDone()) {
                advance(client, now, true);
            }
        } catch (Exception e) {
            LOGGER.error("Macro error, stopping", e);
            stopInternal(client, "Stopped (error, see log)");
        }
    }

    /** Completion-driven steps: true once the step has finished its work (or timed out waiting). */
    private boolean tickCompletionStep(MinecraftClient client, ClientPlayerEntity player, MacroStep step,
                                       long elapsed, long total, long now) {
        return switch (step.type) {
            case CHEST_QUICK_MOVE_ALL ->
                    tickContainerTransfer(client, player, elapsed, total, CHEST_INTERVAL_TICKS, null);
            case TAKE_FROM_CONTAINER -> {
                String filter = MacroStep.normalizeItemId(step.itemFilter);
                yield tickContainerTransfer(client, player, elapsed, total, TAKE_INTERVAL_TICKS, filter.isEmpty() ? null : filter);
            }
            case PUT_ONE_IN_CONTAINER -> tickDeposit(client, player, elapsed, total, false, null);
            case PUT_ALL_IN_CONTAINER -> {
                String putFilter = MacroStep.normalizeItemId(step.itemFilter);
                yield tickDeposit(client, player, elapsed, total, true, putFilter.isEmpty() ? null : putFilter);
            }
            case FILL_CONTAINER_UNTIL_FULL -> {
                String fillFilter = MacroStep.normalizeItemId(step.itemFilter);
                yield tickFill(client, player, elapsed, total, fillFilter.isEmpty() ? null : fillFilter, now);
            }
            case CLICK_MENU_SLOT -> tickMenuClick(client, player, elapsed, total);
            case RESTOCK_HOTBAR -> tickRestock(client, player, elapsed, total);
            default -> true;
        };
    }

    private long leadJitterNanos() {
        return channels.isEmpty() ? 0L : channels.get(0).jitterNanos;
    }

    private boolean allChannelsDone() {
        for (Channel ch : channels) {
            if (!ch.done) {
                return false;
            }
        }
        return true;
    }

    private boolean isInGroup(MacroStep step) {
        for (Channel ch : channels) {
            if (ch.step == step) {
                return true;
            }
        }
        return false;
    }

    // =====================================================================================
    // v2.2: low-health logout guard
    // =====================================================================================

    private void armGuard() {
        guardArmed = true;
        guardPlayer = null;
        guardDimension = null;
        guardHoldoffSet = false;
        guardDamageSet = false;
    }

    /**
     * Runs every tick (also after a fail-safe stopped the macro). Disconnects when health is at or below the
     * configured hearts, but NEVER for: a teleport-sized jump / dimension / world change (10 s hold-off), low health
     * that was not caused by damage in the last 10 s (a frozen player with old low health), or an active
     * staff-freeze style Slowness effect.
     *
     * @return true when it disconnected / stopped.
     */
    private boolean guardTick(MinecraftClient client) {
        if (!guardArmed) {
            return false;
        }
        ClientPlayerEntity player = client.player;
        if (player == null || client.world == null) {
            guardArmed = false;
            guardPlayer = null;
            return false;
        }
        long now = System.nanoTime();
        Object dimension = client.world.getRegistryKey();
        float health = player.getHealth();

        if (guardPlayer != null) {
            boolean contextChanged = player != guardPlayer || guardDimension == null || !dimension.equals(guardDimension);
            double dx = player.getX() - guardX;
            double dy = player.getY() - guardY;
            double dz = player.getZ() - guardZ;
            double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (contextChanged || dist > GUARD_TELEPORT_BLOCKS) {
                guardHoldoffSet = true;
                guardHoldoffStart = now;
            } else if (health < guardHealth) {
                guardDamageSet = true;
                guardDamageAt = now;
            }
        }
        guardPlayer = player;
        guardDimension = dimension;
        guardX = player.getX();
        guardY = player.getY();
        guardZ = player.getZ();
        guardHealth = health;

        FailSafeSettings fs = failSafe;
        if (!fs.lowHealthDisconnect || health <= 0.0f) {
            return false;
        }
        float limit = Math.max(0f, Math.min(fs.disconnectHearts, 512f)) * 2f;
        if (health > limit) {
            return false;
        }
        if (guardHoldoffSet && now - guardHoldoffStart < GUARD_HOLDOFF_NANOS) {
            return false; // teleport / dimension / world change
        }
        if (!guardDamageSet || now - guardDamageAt > GUARD_DAMAGE_WINDOW_NANOS) {
            return false; // not caused by recent damage (e.g. staff freeze with old low health)
        }
        if (isFrozenLikely(player)) {
            return false;
        }
        lowHealthLogout(client, player, health);
        return true;
    }

    private static boolean isFrozenLikely(ClientPlayerEntity player) {
        StatusEffectInstance slow = player.getStatusEffect(StatusEffects.SLOWNESS);
        return slow != null && slow.getAmplifier() >= FROZEN_SLOWNESS_AMPLIFIER;
    }

    /** Releases every key, closes any open container, stops the macro, then disconnects (multiplayer only). */
    private void lowHealthLogout(MinecraftClient client, ClientPlayerEntity player, float health) {
        String why = String.format(Locale.ROOT, "low health (%.1f hearts)", health / 2.0f);
        guardArmed = false;
        stopInternal(client, null, false); // releases movement / sprint / click keys and restores the hotbar slot
        if (client.currentScreen instanceof HandledScreen<?>) {
            player.closeHandledScreen();
            client.setScreen(null);
        }
        LOGGER.info("Low-health logout: {}", why);
        if (client.isInSingleplayer()) {
            player.sendMessage(Text.literal("[Farm Macro] FAIL-SAFE: stopped - " + why + " (singleplayer: not disconnecting)"), false);
            return;
        }
        player.sendMessage(Text.literal("[Farm Macro] FAIL-SAFE: " + why + " - disconnecting"), false);
        disconnectFromServer(client, "[Farm Macro] Disconnected: " + why);
    }

    /** Isolated so it is a one-line fix if the disconnect call differs in your exact 1.21.11 Yarn build. */
    private static void disconnectFromServer(MinecraftClient client, String reason) {
        ClientPlayNetworkHandler handler = client.getNetworkHandler();
        if (handler != null) {
            handler.getConnection().disconnect(Text.literal(reason));
        }
    }

    // =====================================================================================
    // v2.2: auto-eat
    // =====================================================================================

    private void resetAutoEat() {
        eatPhase = 0;
        eatPrevSlot = -1;
        eatCooldownSet = false;
        eatHoldOffSet = false;
    }

    private void startEatCooldown(long now) {
        eatCooldownSet = true;
        eatCooldownStart = now;
    }

    /** Only between "plain" steps: never in the middle of a drop, restock, container or inventory step. */
    private boolean isEatSafePoint() {
        MacroStep s = current;
        if (s == null || s.type == null || stepTicks < 1) {
            return false;
        }
        return switch (s.type) {
            case WALK_FORWARD, WALK_BACKWARD, STRAFE_LEFT, STRAFE_RIGHT, HOLD_JUMP, JUMP_ONCE, SNEAK, HOLD_LEFT_CLICK, HOLD_RIGHT_CLICK,
                 WAIT, LOOK_AT, PRESS_ENTER, RIGHT_CLICK_WORLD, LEFT_CLICK_WORLD, HOTBAR_SLOT -> true;
            default -> false;
        };
    }

    /**
     * Auto-eat. If a screen or container is open when it triggers, that screen is closed first (container close
     * packet + client screen) and the hotbar is only touched a few ticks later, so the server has registered the close.
     * Triggers when the food level is at or below the set point. Then: release all held keys, switch to the food
     * slot, start using the item directly (so a chest or crafting table under the crosshair is never right-clicked),
     * and keep eating bite after bite until the food level is full (20) or no more food can be eaten. Only then
     * restore the previous hotbar slot and shift the step timers by the time spent so the step resumes where it was.
     * Bounded by a no-progress stall timeout, an absolute meal limit, a use-attempt cap, a cooldown after a failed meal
     * and a food-component check, so an empty or non-food slot can never loop or place blocks.
     *
     * @return true while auto-eat owns this tick (the macro is paused).
     */
    private boolean tickAutoEat(MinecraftClient client, ClientPlayerEntity player) {
        AutoEatSettings ae = autoEat;
        long now = System.nanoTime();
        int threshold = Math.max(1, Math.min(19, ae.hungerThreshold));

        if (eatPhase == 0) {
            if (!ae.enabled || client.interactionManager == null) {
                return false;
            }
            if (eatCooldownSet && now - eatCooldownStart < EAT_RETRY_COOLDOWN_NANOS) {
                return false;
            }
            if (!eatConditionsMet(player, now, ae, threshold)) {
                eatHoldOffSet = false;
                return false;
            }
            if (holdOffForContainerWork(client, player, now)) {
                return false; // a container step is about to use the open (or opening) container: let it finish first
            }
            eatHoldOffSet = false;
            eatStartNanos = now;
            if (client.currentScreen != null) {
                // v2.3: a screen / container is open: close it first, then wait a few ticks before touching the hotbar
                eatPhase = 2;
                eatPrevSlot = -1;
                eatCloseTicks = 0;
                eatCloseAttempts = 0;
                releaseAllKeys(client);
                closeBlockingScreens(client, player);
                return true;
            }
            beginMeal(client, player, now, ae);
            return true;
        }

        if (eatPhase == 2) {
            // ---- waiting for the screen to be gone and the close packet to go out ----
            if (client.currentScreen != null) {
                if (++eatCloseAttempts > EAT_CLOSE_MAX_ATTEMPTS) {
                    eatPhase = 0;
                    shiftTimers(now - eatStartNanos);
                    startEatCooldown(now);
                    player.sendMessage(Text.literal("[Farm Macro] Auto-eat: could not close the open screen; retrying in 30 s"), true);
                    return false;
                }
                closeBlockingScreens(client, player);
                eatCloseTicks = 0;
                return true;
            }
            if (++eatCloseTicks < EAT_CLOSE_SETTLE_TICKS) {
                return true;
            }
            if (!eatConditionsMet(player, now, ae, threshold)) {
                eatPhase = 0;
                shiftTimers(now - eatStartNanos);
                return false;
            }
            beginMeal(client, player, now, ae);
            return true;
        }

        // ---- eating: keep going bite after bite until the food level is full ----
        eatTicks++;
        int food = player.getHungerManager().getFoodLevel();
        ItemStack held = player.getMainHandStack();
        boolean using = player.isUsingItem();
        boolean full = food >= MAX_FOOD_LEVEL;
        boolean menuOpened = client.currentScreen != null;
        boolean noFood = held.isEmpty() || !held.contains(DataComponentTypes.FOOD);

        if (menuOpened && !full && !noFood) {
            // v2.3: a screen opened in the middle of the meal: close it, then give the server a moment before the next bite
            if (++eatCloseAttempts > EAT_CLOSE_MAX_ATTEMPTS) {
                finishEat(client, player, now, true, food);
                return true;
            }
            closeBlockingScreens(client, player);
            client.options.useKey.setPressed(false);
            eatNextUseTick = eatTicks + EAT_CLOSE_SETTLE_TICKS;
            eatProgressNanos = now;
            return true;
        }

        // Progress = a bite started, a food item was consumed, or hunger went up.
        if (food > eatLastFood || held.getCount() < eatLastCount || (using && !eatWasUsing)) {
            eatProgressNanos = now;
        }
        if (eatWasUsing && !using) {
            // a bite just ended: give the server's hunger update time to arrive before deciding on the next bite
            eatNextUseTick = Math.max(eatNextUseTick, eatTicks + EAT_BITE_SETTLE_TICKS);
        }
        eatLastFood = food;
        eatLastCount = held.getCount();
        eatWasUsing = using;

        boolean stalled = now - eatProgressNanos > EAT_STALL_NANOS;
        boolean capped = now - eatStartNanos > EAT_MAX_TOTAL_NANOS || (eatUseStarts >= EAT_MAX_USE_STARTS && !using);
        if (full || menuOpened || noFood || stalled || capped || client.interactionManager == null) {
            finishEat(client, player, now, !full && !menuOpened, food);
            return true;
        }
        client.options.useKey.setPressed(true); // vanilla stops using the item as soon as the key is up
        if (!using && eatTicks >= eatNextUseTick) {
            client.interactionManager.interactItem(player, Hand.MAIN_HAND);
            eatNextUseTick = eatTicks + EAT_USE_RETRY_TICKS;
            eatUseStarts++;
        }
        return true;
    }

    /**
     * True while eating should wait for the macro's own container work: a container step (take / put / fill / menu
     * click) is due soon AND a container is open or may be opening right now (the current step right-clicks or sends a
     * command). Once that step has finished, the normal path applies: any screen still open is closed and the meal
     * starts. Bounded by EAT_HOLDOFF_MAX_NANOS so a very tight loop can never starve the player.
     */
    private boolean holdOffForContainerWork(MinecraftClient client, ClientPlayerEntity player, long now) {
        if (!(containerUiPossible(client, player) && containerStepSoon())) {
            eatHoldOffSet = false;
            return false;
        }
        if (!eatHoldOffSet) {
            eatHoldOffSet = true;
            eatHoldOffStart = now;
        }
        return now - eatHoldOffStart < EAT_HOLDOFF_MAX_NANOS;
    }

    /** A storage container / menu is open now, or the current step may open one (right-click, hold use, command). */
    private boolean containerUiPossible(MinecraftClient client, ClientPlayerEntity player) {
        if (isOpenContainer(client, player.currentScreenHandler)) {
            return true;
        }
        MacroStep c = current;
        if (c == null || c.type == null) {
            return false;
        }
        return switch (c.type) {
            case RIGHT_CLICK_WORLD, HOLD_RIGHT_CLICK, PRESS_ENTER -> true;
            default -> false;
        };
    }

    /**
     * Looks ahead from the end of the current step (group), through plain steps such as WAIT, for a container step
     * that starts within EAT_HOLDOFF_HORIZON_NANOS. A step that closes or replaces the screen on its own
     * (CLOSE_SCREEN, OPEN_INVENTORY) ends the search. Wraps around when Loop is on.
     */
    private boolean containerStepSoon() {
        MacroStep cur = current;
        int idx = indexOfIdentity(cur);
        if (cur == null || idx < 0) {
            return false;
        }
        long now = System.nanoTime();
        long accNanos = 0L;
        for (Channel ch : channels) {
            accNanos = Math.max(accNanos, ch.endNanos - now);
        }
        int next = idx + 1;
        for (int checked = 0; checked <= steps.size(); checked++) {
            while (next < steps.size() && isInGroup(steps.get(next))) {
                next++; // steps that run together with the current one
            }
            if (next >= steps.size()) {
                if (!loopEnabled) {
                    return false;
                }
                next = 0;
                continue;
            }
            if (accNanos > EAT_HOLDOFF_HORIZON_NANOS) {
                return false;
            }
            MacroStep s = steps.get(next);
            if (s.type == null) {
                return false;
            }
            if (s.type.usesClose()) {
                return true; // CHEST / TAKE / PUT_ONE / PUT_ALL / FILL / CLICK_MENU_SLOT need the open container
            }
            if (s.type == MacroStep.ActionType.CLOSE_SCREEN || s.type == MacroStep.ActionType.OPEN_INVENTORY) {
                return false;
            }
            accNanos += s.durationMs * 1_000_000L;
            next++;
        }
        return false;
    }

    /** Hungry, at a safe point, and the food slot really holds food? Otherwise (no food) posts a message + cooldown. */
    private boolean eatConditionsMet(ClientPlayerEntity player, long now, AutoEatSettings ae, int threshold) {
        int food = player.getHungerManager().getFoodLevel();
        if (food > threshold || food >= MAX_FOOD_LEVEL || !isEatSafePoint()) {
            return false;
        }
        int slot = Math.max(1, Math.min(9, ae.foodSlot)) - 1;
        ItemStack foodStack = player.getInventory().getStack(slot);
        if (foodStack.isEmpty() || !foodStack.contains(DataComponentTypes.FOOD)) {
            startEatCooldown(now);
            player.sendMessage(Text.literal("[Farm Macro] Auto-eat: hotbar slot " + (slot + 1) + " holds no food"), true);
            return false;
        }
        return true;
    }

    /** Starts a meal: remember the hotbar slot, release all keys, switch to the food slot. (eatStartNanos is set by the caller.) */
    private void beginMeal(MinecraftClient client, ClientPlayerEntity player, long now, AutoEatSettings ae) {
        int slot = Math.max(1, Math.min(9, ae.foodSlot)) - 1;
        ItemStack foodStack = player.getInventory().getStack(slot);
        eatPhase = 1;
        eatPrevSlot = player.getInventory().getSelectedSlot();
        eatUseStarts = 0;
        eatTicks = 0;
        eatNextUseTick = 0;
        eatProgressNanos = now;
        eatLastFood = player.getHungerManager().getFoodLevel();
        eatLastCount = foodStack.getCount();
        eatWasUsing = false;
        eatCloseAttempts = 0;
        releaseAllKeys(client);
        player.getInventory().setSelectedSlot(slot); // the server learns the slot before the use packet (next tick)
    }

    /** Closes the open container (so the server gets the close packet) and whatever client screen is showing. */
    private static void closeBlockingScreens(MinecraftClient client, ClientPlayerEntity player) {
        if (player != null && player.currentScreenHandler != null
                && (client.currentScreen instanceof HandledScreen<?> || player.currentScreenHandler != player.playerScreenHandler)) {
            player.closeHandledScreen();
        }
        if (client.currentScreen != null) {
            client.setScreen(null);
        }
    }

    /**
     * Ends the meal: release the use key, restore the hotbar slot, shift the step timers.
     *
     * @param gaveUp true when it stopped before being full for a reason other than a menu opening
     *               (out of food, or no progress): starts the retry cooldown and posts one message.
     */
    private void finishEat(MinecraftClient client, ClientPlayerEntity player, long now, boolean gaveUp, int food) {
        eatPhase = 0;
        client.options.useKey.setPressed(false);
        if (eatPrevSlot >= 0 && eatPrevSlot <= 8) {
            player.getInventory().setSelectedSlot(eatPrevSlot);
        }
        eatPrevSlot = -1;
        shiftTimers(now - eatStartNanos);
        if (gaveUp) {
            startEatCooldown(now);
            player.sendMessage(Text.literal("[Farm Macro] Auto-eat stopped at " + food + "/" + MAX_FOOD_LEVEL
                    + " (no food left, blocked or no progress); retrying in 30 s"), true);
        }
    }

    /** Called when the macro stops mid-meal: put the hotbar back (keys are released by the caller). */
    private void abortEat(MinecraftClient client) {
        if (eatPhase == 0) {
            return;
        }
        eatPhase = 0;
        if (client != null && client.player != null && eatPrevSlot >= 0 && eatPrevSlot <= 8) {
            client.player.getInventory().setSelectedSlot(eatPrevSlot);
        }
        eatPrevSlot = -1;
    }

    /** Pushes every running timer back by the time the macro was paused (auto-eat). */
    private void shiftTimers(long shiftNanos) {
        if (shiftNanos <= 0L) {
            return;
        }
        stepStartNanos += shiftNanos;
        for (Channel ch : channels) {
            ch.endNanos += shiftNanos;
        }
        if (fillReady) {
            fillReadyNanos += shiftNanos;
        }
        if (stepFinished) {
            finishedAtNanos += shiftNanos;
        }
    }

    // =====================================================================================
    // Fail-safes
    // =====================================================================================

    private void resetBaselines(MinecraftClient client) {
        ClientPlayerEntity p = client.player;
        lastPlayer = p;
        lastDimension = client.world != null ? client.world.getRegistryKey() : null;
        if (p != null) {
            lastX = p.getX();
            lastY = p.getY();
            lastZ = p.getZ();
            lastHealth = p.getHealth();
        }
    }

    // ---- v2.3: tool durability helpers ----

    private static int toolUsesLeft(ItemStack held) {
        return held.getMaxDamage() - held.getDamage();
    }

    /** A damageable item whose remaining uses are at or below minUses. Items that cannot take damage are never low. */
    private static boolean isToolLow(ItemStack held, int minUses) {
        return minUses > 0 && !held.isEmpty() && held.isDamageable() && toolUsesLeft(held) <= minUses;
    }

    /** Steps that spend durability of the held item: attacking / mining and using items. */
    private static boolean consumesToolDurability(MacroStep step) {
        if (step == null || step.type == null) {
            return false;
        }
        return switch (step.type) {
            case LEFT_CLICK_WORLD, RIGHT_CLICK_WORLD, HOLD_LEFT_CLICK, HOLD_RIGHT_CLICK -> true;
            default -> false;
        };
    }

    /** The step (group) that is about to start contains a step that spends tool durability. */
    private boolean groupConsumesTool() {
        for (Channel ch : channels) {
            if (consumesToolDurability(ch.step)) {
                return true;
            }
        }
        return false;
    }

    /** A step that spends tool durability is running right now (its key is still held). */
    private boolean activeToolUse(long now) {
        for (Channel ch : channels) {
            boolean over = ch.done || (stepTicks >= 1 && now >= ch.endNanos);
            if (!over && consumesToolDurability(ch.step)) {
                return true;
            }
        }
        return false;
    }

    /** @return true if a fail-safe fired and the macro has been stopped. */
    private boolean checkFailSafes(MinecraftClient client, ClientPlayerEntity player) {
        FailSafeSettings fs = failSafe;
        Object dimension = client.world.getRegistryKey();

        if (fs.enabled && lastPlayer != null) {
            if (player != lastPlayer || lastDimension == null || !dimension.equals(lastDimension)) {
                failSafeStop(client, "dimension / world changed");
                return true;
            }

            float health = player.getHealth();
            if (fs.minHealth > 0f && health < fs.minHealth) {
                failSafeStop(client, String.format(Locale.ROOT, "health low (%.1f)", health));
                return true;
            }
            if (fs.maxHealthDropPerTick > 0f && (lastHealth - health) >= fs.maxHealthDropPerTick) {
                failSafeStop(client, String.format(Locale.ROOT, "sudden health drop (%.1f -> %.1f)", lastHealth, health));
                return true;
            }

            if (fs.maxMovePerTick > 0.0) {
                double dx = player.getX() - lastX;
                double dy = player.getY() - lastY;
                double dz = player.getZ() - lastZ;
                double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
                if (dist > fs.maxMovePerTick) {
                    failSafeStop(client, String.format(Locale.ROOT, "position jump / teleport (%.1f blocks)", dist));
                    return true;
                }
            }

            if (fs.minDurability > 0) {
                ItemStack held = player.getMainHandStack();
                // v2.3: only while a step is using the tool (attack / mine / item use), unless Held Guard is on
                if (isToolLow(held, fs.minDurability) && (fs.stopOnLowHeldTool || activeToolUse(System.nanoTime()))) {
                    failSafeStop(client, "tool durability low (" + toolUsesLeft(held) + " uses left)");
                    return true;
                }
            }
        }

        // Re-baseline every tick (also while fail-safes are off, so turning them on never sees a stale jump).
        lastPlayer = player;
        lastDimension = dimension;
        lastX = player.getX();
        lastY = player.getY();
        lastZ = player.getZ();
        lastHealth = player.getHealth();
        return false;
    }

    // =====================================================================================
    // Step transitions
    // =====================================================================================

    private void advance(MinecraftClient client, long now, boolean timeBased) {
        long nextStart = now;
        if (timeBased && !channels.isEmpty()) {
            long idealEnd = channels.get(0).endNanos;
            for (Channel ch : channels) {
                if (ch.endNanos - idealEnd > 0L) {
                    idealEnd = ch.endNanos;
                }
            }
            long overshoot = Math.max(0L, now - idealEnd);
            nextStart = now - Math.min(overshoot, MAX_CARRY_NANOS);
        }
        releaseAllKeys(client);

        int next;
        int idx = indexOfIdentity(current);
        if (idx >= 0) {
            next = idx + 1;
            while (next < steps.size() && isInGroup(steps.get(next))) {
                next++; // steps that ran together with this one are already done
            }
        } else {
            // the running step was deleted in the GUI: continue with whatever took its slot
            next = orphanNextIndex >= 0 ? orphanNextIndex : stepIndex;
        }

        if (next >= steps.size()) {
            if (loopEnabled && !steps.isEmpty()) {
                next = 0;
            } else {
                stopInternal(client, "Finished");
                return;
            }
        }
        beginStep(client, next, nextStart);
    }

    private void beginStep(MinecraftClient client, int index, long startNanos) {
        releaseAllKeys(client); // e.g. movement step -> WAIT must never leave a key down

        stepIndex = index;
        orphanNextIndex = -1;
        current = steps.get(index);
        stepStartNanos = startNanos;
        stepTicks = 0;
        transferCursor = 0;
        ticksSinceClick = 100; // first click happens as soon as allowed
        containerOpenTicks = 0;
        restockPhase = 0;
        restockSource = -1;
        restockClicks = 0;
        dropDone = false;
        depositDone = false;
        stepFinished = false;
        finishedAtNanos = 0L;
        fillReady = false;
        fillReadyNanos = 0L;
        fillClicks = 0;
        fillClickWindowNanos = 0L;
        for (int i = 0; i < fillStuck.length; i++) {
            fillStuck[i] = null;
        }
        menuPhase = 0;
        menuTicks = 0;
        buildChannels(index, startNanos);

        ClientPlayerEntity player = client.player;
        if (current.type == null || player == null) {
            return;
        }

        // v2.3 active-use gate: never start attacking / mining / using a (nearly) broken tool.
        // Runs before any key is pressed and before a single click is registered.
        FailSafeSettings gate = failSafe;
        if (gate.enabled && gate.minDurability > 0 && groupConsumesTool()) {
            ItemStack held = player.getMainHandStack();
            if (isToolLow(held, gate.minDurability)) {
                failSafeStop(client, "tool durability low (" + toolUsesLeft(held) + " uses left)");
                return;
            }
        }

        // Apply held keys right away so the very next game tick already sees them.
        applyHeldKeys(client, System.nanoTime());

        switch (current.type) {
            case LOOK_AT -> {
                lookStartYaw = player.getYaw();
                lookStartPitch = player.getPitch();
                lookYawDelta = MathHelper.wrapDegrees(current.targetYaw - lookStartYaw); // shortest way round
                lookEndPitch = MathHelper.clamp(current.targetPitch, -90f, 90f);
            }
            case RIGHT_CLICK_WORLD -> clickOnce(client.options.useKey);
            case LEFT_CLICK_WORLD -> clickOnce(client.options.attackKey);
            case CLOSE_SCREEN -> doCloseScreen(client, player);
            case OPEN_INVENTORY -> doOpenInventory(client, player);
            case HOTBAR_SLOT -> selectHotbarSlot(player, current.hotbarSlot);
            case PRESS_ENTER -> doPressEnter(client, player);
            case DROP_ITEM -> selectHotbarSlot(player, current.hotbarSlot); // 0 = keep current slot
            default -> {
            }
        }
    }

    private static boolean isChannelStep(MacroStep step) {
        return step != null && step.type != null && step.type.isChannel();
    }

    /**
     * The lead step plus every directly following movement / hold-click step flagged "With Previous".
     * Anything that is not a movement / hold-click step (enter, inventory, hotbar, containers...) is never grouped.
     */
    private void buildChannels(int index, long startNanos) {
        channels.clear();
        MacroStep lead = steps.get(index);
        channels.add(new Channel(lead, startNanos));
        if (!isChannelStep(lead)) {
            return;
        }
        for (int k = index + 1; k < steps.size(); k++) {
            MacroStep s = steps.get(k);
            if (!s.withPrevious || !isChannelStep(s)) {
                break;
            }
            channels.add(new Channel(s, startNanos));
        }
    }

    /** Random extra delay 0..jitterMs (hard cap MAX_JITTER_MS) for steps that have randomization switched on. */
    private static long rollJitterNanos(MacroStep step) {
        if (!step.randomize) {
            return 0L;
        }
        int max = Math.max(0, Math.min(step.jitterMs, MacroStep.MAX_JITTER_MS));
        if (max == 0) {
            return 0L;
        }
        return ThreadLocalRandom.current().nextLong(max + 1L) * 1_000_000L;
    }

    /**
     * Works out which movement / sprint / click keys the active channels want RIGHT NOW and applies them.
     * Channels run independently: one finishing releases only its own key. A channel stays active for at least
     * one client tick.
     */
    private void applyHeldKeys(MinecraftClient client, long now) {
        int want = 0;
        boolean wantSprint = false;
        boolean wantSneak = false;
        for (Channel ch : channels) {
            if (ch.step.type == null) {
                continue;
            }
            if (!ch.done && stepTicks >= 1 && now >= ch.endNanos) {
                ch.done = true;
            }
            if (stepTicks >= 1 && ch.step.type == MacroStep.ActionType.JUMP_ONCE) {
                ch.pulseSpent = true; // the key was down for exactly one tick of input: release it for good
            }
            if (ch.done) {
                continue;
            }
            switch (ch.step.type) {
                case WALK_FORWARD -> {
                    want |= KEY_FWD;
                    if (ch.step.sprint) {
                        wantSprint = true;
                    }
                }
                case WALK_BACKWARD -> want |= KEY_BACK;
                case STRAFE_LEFT -> want |= KEY_LEFT;
                case STRAFE_RIGHT -> want |= KEY_RIGHT;
                case HOLD_LEFT_CLICK -> want |= KEY_ATTACK;
                case HOLD_RIGHT_CLICK -> want |= KEY_USE;
                case HOLD_JUMP -> want |= KEY_JUMP;
                case SNEAK -> wantSneak = true;
                case JUMP_ONCE -> {
                    if (!ch.pulseSpent) {
                        want |= KEY_JUMP; // pressed by beginStep, released on the first tick after it
                    }
                }
                default -> {
                }
            }
        }
        GameOptions o = client.options;
        applyKey(o.forwardKey, want, KEY_FWD);
        applyKey(o.backKey, want, KEY_BACK);
        applyKey(o.leftKey, want, KEY_LEFT);
        applyKey(o.rightKey, want, KEY_RIGHT);
        applyKey(o.attackKey, want, KEY_ATTACK);
        applyKey(o.useKey, want, KEY_USE);
        applyKey(o.jumpKey, want, KEY_JUMP);
        heldMask = want;

        if (wantSprint) {
            setStickyKey(o.sprintKey, true);
            sprintHeldByMacro = true;
        } else if (sprintHeldByMacro) {
            setStickyKey(o.sprintKey, false);
            sprintHeldByMacro = false;
        }

        if (wantSneak) {
            setStickyKey(o.sneakKey, true);
            sneakHeldByMacro = true;
        } else if (sneakHeldByMacro) {
            setStickyKey(o.sneakKey, false); // released the moment the step (or its group) ends
            sneakHeldByMacro = false;
        }
    }

    /** Presses a wanted key every tick; releases it only if the macro itself had it down. */
    private void applyKey(KeyBinding key, int want, int bit) {
        if ((want & bit) != 0) {
            key.setPressed(true);
        } else if ((heldMask & bit) != 0) {
            key.setPressed(false);
        }
    }

    /**
     * Registers exactly one press with the game's own key handling (same path as a physical click),
     * using whatever key or mouse button the player bound, so custom keybind layouts keep working.
     */
    private static void clickOnce(KeyBinding binding) {
        KeyBinding.onKeyPressed(InputUtil.fromTranslationKey(binding.getBoundKeyTranslationKey()));
    }

    private int indexOfIdentity(MacroStep step) {
        if (step == null) {
            return -1;
        }
        for (int i = 0; i < steps.size(); i++) {
            if (steps.get(i) == step) {
                return i;
            }
        }
        return -1;
    }

    // =====================================================================================
    // LOOK_AT
    // =====================================================================================

    private void applyLook(ClientPlayerEntity player, long elapsedNanos, long totalNanos) {
        float t = totalNanos <= 0L ? 1f : MathHelper.clamp((float) ((double) elapsedNanos / (double) totalNanos), 0f, 1f);
        float eased = t * t * (3f - 2f * t); // smoothstep
        // Yaw is deliberately NOT wrapped mid-flight: wrapping would make the renderer's
        // previous -> current rotation interpolation spin the camera the long way round.
        player.setYaw(lookStartYaw + lookYawDelta * eased);
        player.setPitch(MathHelper.clamp(lookStartPitch + (lookEndPitch - lookStartPitch) * eased, -90f, 90f));
    }

    // =====================================================================================
    // Screens / inventory / hotbar / chat steps
    // =====================================================================================

    private void doOpenInventory(MinecraftClient client, ClientPlayerEntity player) {
        if (client.currentScreen == null) {
            client.setScreen(new InventoryScreen(player));
        } else if (client.currentScreen instanceof HandledScreen<?>) {
            player.closeHandledScreen();
        }
    }

    private void doCloseScreen(MinecraftClient client, ClientPlayerEntity player) {
        if (client.currentScreen != null) {
            player.closeHandledScreen();
            client.setScreen(null);
        }
    }

    /** Logical selection: independent of whatever keys the player bound to the hotbar. 0 = leave unchanged. */
    private void selectHotbarSlot(ClientPlayerEntity player, int slot1to9) {
        if (slot1to9 >= 1 && slot1to9 <= 9) {
            player.getInventory().setSelectedSlot(slot1to9 - 1);
        }
    }

    private void doPressEnter(MinecraftClient client, ClientPlayerEntity player) {
        String t = current.text == null ? "" : current.text.trim();
        if (!t.isEmpty()) {
            if (t.startsWith("/")) {
                String command = t.substring(1).trim();
                if (!command.isEmpty()) {
                    player.networkHandler.sendChatCommand(command);
                }
            } else {
                player.networkHandler.sendChatMessage(t);
            }
            return;
        }
        // No text configured: deliver Enter to whatever screen is open (not our own editor).
        if (client.currentScreen != null && !(client.currentScreen instanceof FarmMacroScreen)) {
            pressEnterOnScreen(client);
        }
    }

    /** Isolated so it is a one-line fix if the key-event signature differs in your exact 1.21.11 Yarn build. */
    private static void pressEnterOnScreen(MinecraftClient client) {
        KeyInput enter = new KeyInput(GLFW.GLFW_KEY_ENTER, 0, 0);
        client.currentScreen.keyPressed(enter);
        client.currentScreen.keyReleased(enter);
    }

    private void doDrop(ClientPlayerEntity player) {
        if (!player.getMainHandStack().isEmpty()) {
            player.dropSelectedItem(current.dropFullStack); // false = one item, true = whole stack (same packets as the drop key)
        }
    }

    // =====================================================================================
    // Container transfer (CHEST_QUICK_MOVE_ALL / TAKE_FROM_CONTAINER)
    // =====================================================================================

    /**
     * @param filter normalized item id, or null for "everything"
     * @return true when this step is finished (all slots tried, or no container opened in time).
     */
    private boolean tickContainerTransfer(MinecraftClient client, ClientPlayerEntity player, long elapsedNanos, long totalNanos,
                                          int intervalTicks, String filter) {
        long timeoutNanos = (totalNanos > 0L ? totalNanos : DEFAULT_TIMEOUT_MS * 1_000_000L);
        ScreenHandler handler = player.currentScreenHandler;

        if (!(client.currentScreen instanceof HandledScreen<?>) || !isTransferableContainer(handler)) {
            // Nothing suitable open (yet): wait for the preceding right-click to open it, up to the timeout.
            return elapsedNanos >= timeoutNanos;
        }
        if (client.interactionManager == null) {
            return true;
        }
        boolean fast = current.fastMove;
        if (containerOpenTicks < (fast ? FAST_SYNC_GRACE_TICKS : CONTAINER_SYNC_GRACE_TICKS)) {
            containerOpenTicks++;
            return false;
        }
        if (++ticksSinceClick < (fast ? 1 : intervalTicks)) {
            return false;
        }
        ticksSinceClick = 0;

        PlayerInventory playerInv = player.getInventory();
        int containerSlots = handler.slots.size() - PLAYER_INVENTORY_SLOTS; // slots 0 .. containerSlots-1
        int budget = fast ? FAST_CLICKS_PER_TICK : 1;
        while (transferCursor < containerSlots) {
            int idx = transferCursor++;
            Slot slot = handler.slots.get(idx);
            if (slot.inventory != playerInv && slot.hasStack() && matchesFilter(slot.getStack(), filter)) {
                client.interactionManager.clickSlot(handler.syncId, idx, 0, SlotActionType.QUICK_MOVE, player);
                if (--budget <= 0) {
                    return false; // paced: one slot per interval; fast: a few per tick
                }
            }
        }

        if (current.closeAfterTransfer) {
            player.closeHandledScreen();
        }
        return true;
    }

    private static boolean isTransferableContainer(ScreenHandler handler) {
        return handler instanceof GenericContainerScreenHandler
                || handler instanceof ShulkerBoxScreenHandler
                || handler instanceof HopperScreenHandler
                || handler instanceof Generic3x3ContainerScreenHandler;
    }

    /** A real storage / menu container is open (never the player's own inventory screen). */
    private static boolean isOpenContainer(MinecraftClient client, ScreenHandler handler) {
        return client.currentScreen instanceof HandledScreen<?>
                && !(handler instanceof PlayerScreenHandler)
                && isTransferableContainer(handler);
    }

    // =====================================================================================
    // PUT_ONE_IN_CONTAINER / PUT_ALL_IN_CONTAINER
    // =====================================================================================

    /**
     * Deposits from the player's own 36 inventory slots into the open container.
     *
     * Slot layout of any open (non-player) screen handler: container slots are 0 .. containerSize-1, followed by
     * the player's 27 main slots and 9 hotbar slots at containerSize .. containerSize+35. ONLY that last range is
     * ever touched: armor, offhand and crafting slots are never clicked (and every slot is additionally checked to
     * be backed by the player's own inventory).
     *
     * PUT_ALL: quick-moves each of the 36 slots (optionally only items matching filter), one click per interval
     * (Fast Move: several per tick).
     * PUT_ONE: quick-moves the stack in one chosen slot (MacroStep.sourceSlot, relative 0..35), once.
     * The step's duration is the maximum time to wait for the container to open (never less than one tick).
     *
     * @param filter normalized item id for PUT_ALL, or null for "everything"
     * @return true when this step is finished (deposit done, or no container opened in time).
     */
    private boolean tickDeposit(MinecraftClient client, ClientPlayerEntity player, long elapsedNanos, long totalNanos,
                                boolean putAll, String filter) {
        if (client == null || player == null || client.interactionManager == null) {
            return true;
        }
        long timeoutNanos = totalNanos > 0L
                ? Math.max(totalNanos, MIN_TIMEOUT_NANOS)
                : DEFAULT_TIMEOUT_MS * 1_000_000L;
        ScreenHandler handler = player.currentScreenHandler;

        if (!(client.currentScreen instanceof HandledScreen<?>)
                || handler instanceof PlayerScreenHandler
                || !isTransferableContainer(handler)) {
            // No suitable container open (yet): wait for the preceding right-click to open it, up to the timeout.
            return elapsedNanos >= timeoutNanos;
        }
        boolean fast = putAll && current.fastMove;
        if (containerOpenTicks < (fast ? FAST_SYNC_GRACE_TICKS : CONTAINER_SYNC_GRACE_TICKS)) {
            containerOpenTicks++;
            return false;
        }
        if (++ticksSinceClick < (fast ? 1 : PUT_INTERVAL_TICKS)) {
            return false;
        }
        ticksSinceClick = 0;

        int containerSize = handler.slots.size() - PLAYER_INVENTORY_SLOTS;
        if (containerSize < 1) {
            return true; // not the layout we expect: do nothing rather than guess
        }
        int start = containerSize;
        int end = Math.min(handler.slots.size(), containerSize + PLAYER_INVENTORY_SLOTS);
        PlayerInventory playerInv = player.getInventory();

        if (putAll) {
            int budget = fast ? FAST_CLICKS_PER_TICK : 1;
            while (transferCursor < end - start) {
                int idx = start + transferCursor++;
                Slot slot = handler.slots.get(idx);
                if (slot.inventory == playerInv && slot.hasStack() && matchesFilter(slot.getStack(), filter)) {
                    client.interactionManager.clickSlot(handler.syncId, idx, 0, SlotActionType.QUICK_MOVE, player);
                    if (--budget <= 0) {
                        return false; // paced: one slot per interval; fast: a few per tick
                    }
                }
            }
        } else if (!depositDone) {
            depositDone = true;
            int idx = start + Math.max(0, Math.min(35, current.sourceSlot));
            if (idx >= start && idx < end) {
                Slot slot = handler.slots.get(idx);
                if (slot.inventory == playerInv && slot.hasStack()) {
                    client.interactionManager.clickSlot(handler.syncId, idx, 0, SlotActionType.QUICK_MOVE, player);
                }
            }
            return false; // finish on the next interval so the click is sent before any close
        }

        if (current.closeAfterTransfer) {
            player.closeHandledScreen();
        }
        return true;
    }

    // =====================================================================================
    // v2.2: FILL_CONTAINER_UNTIL_FULL
    // =====================================================================================

    /**
     * Moves matching items from the player's 36 inventory slots into the open container, and keeps doing so for the
     * whole Wait (s) window: the container and the inventory are re-scanned every tick while nothing is movable, and
     * anything that arrives (pickups, drops, hopper / stream deliveries) is moved at the normal paced / fast rate.
     * The step ends IMMEDIATELY on whichever comes first: the container cannot take any more of the matching items
     * (full), or the Wait window is over. Wait = 0 means a single pass without waiting for arrivals.
     * Duration is the max wait for the container to open. Slot ranges are exactly as in tickDeposit.
     *
     * @return true when the step is finished (container full, window over, container never opened / was closed).
     */
    private boolean tickFill(MinecraftClient client, ClientPlayerEntity player, long elapsedNanos, long totalNanos,
                             String filter, long now) {
        if (client.interactionManager == null) {
            return true;
        }
        long openTimeoutNanos = totalNanos > 0L
                ? Math.max(totalNanos, MIN_TIMEOUT_NANOS)
                : DEFAULT_TIMEOUT_MS * 1_000_000L;
        ScreenHandler handler = player.currentScreenHandler;

        if (!isOpenContainer(client, handler)) {
            // Not open yet: wait for the preceding right-click, up to the step duration. If it WAS open and got closed
            // (by the server or the player) the step simply ends.
            return fillReady || elapsedNanos >= openTimeoutNanos;
        }
        boolean fast = current.fastMove;
        if (containerOpenTicks < (fast ? FAST_SYNC_GRACE_TICKS : CONTAINER_SYNC_GRACE_TICKS)) {
            containerOpenTicks++;
            return false;
        }
        if (!fillReady) {
            fillReady = true;
            fillReadyNanos = now;
            fillClickWindowNanos = now;
        }

        // The scan window runs from "container ready" for Wait (s); it ends the step even in the middle of a transfer.
        long windowNanos = current.fillTimeoutMs * 1_000_000L;
        boolean timed = windowNanos > 0L;
        if (timed && now - fillReadyNanos >= windowNanos) {
            return finishFill(player);
        }

        int containerSize = handler.slots.size() - PLAYER_INVENTORY_SLOTS;
        if (containerSize < 1) {
            return finishFill(player);
        }
        if (++ticksSinceClick < (fast ? 1 : PUT_INTERVAL_TICKS)) {
            return false; // pace between clicks
        }
        ticksSinceClick = 0;
        if (now - fillClickWindowNanos >= FILL_CLICK_WINDOW_NANOS) {
            fillClickWindowNanos = now;
            fillClicks = 0;
        }

        int start = containerSize;
        int end = Math.min(handler.slots.size(), containerSize + PLAYER_INVENTORY_SLOTS);
        PlayerInventory playerInv = player.getInventory();
        int budget = fast ? FAST_CLICKS_PER_TICK : 1;
        boolean clicked = false;

        while (budget > 0 && fillClicks < MAX_FILL_CLICKS) {
            int idx = findFillSource(handler, containerSize, start, end, playerInv, filter);
            if (idx == FILL_FULL) {
                return finishFill(player); // full: leave at once
            }
            if (idx == FILL_NO_ITEMS) {
                break;
            }
            Slot slot = handler.getSlot(idx);
            int before = slot.getStack().getCount();
            client.interactionManager.clickSlot(handler.syncId, idx, 0, SlotActionType.QUICK_MOVE, player);
            ItemStack after = slot.getStack();
            if (!after.isEmpty() && after.getCount() >= before) {
                fillStuck[idx - start] = after.copy(); // rejected (e.g. shulker box into a shulker box): never retry THIS item here
            }
            fillClicks++;
            budget--;
            clicked = true;
        }
        if (fillClicks >= MAX_FILL_CLICKS) {
            return finishFill(player);
        }
        if (clicked) {
            return false; // re-scan after the next click interval (may now be full)
        }
        if (!timed) {
            return finishFill(player); // Wait = 0: one pass only
        }
        // Room left, nothing movable right now: keep scanning EVERY tick until something arrives or the window ends.
        ticksSinceClick = fast ? 1 : PUT_INTERVAL_TICKS;
        return false;
    }

    private boolean finishFill(ClientPlayerEntity player) {
        if (current.closeAfterTransfer) {
            player.closeHandledScreen();
        }
        return true;
    }

    /**
     * @return FILL_FULL when nothing matching can be added to the container any more, FILL_NO_ITEMS when there is
     * room but no movable matching item right now, otherwise the handler slot index (player slots only) to move.
     */
    private int findFillSource(ScreenHandler handler, int containerSize, int start, int end,
                               PlayerInventory playerInv, String filter) {
        boolean hasEmpty = false;
        boolean anyPartial = false;
        for (int i = 0; i < containerSize; i++) {
            ItemStack s = handler.getSlot(i).getStack();
            if (s.isEmpty()) {
                hasEmpty = true;
            } else if (s.getCount() < s.getMaxCount() && matchesFilter(s, filter)) {
                anyPartial = true;
            }
        }
        if (!hasEmpty && !anyPartial) {
            return FILL_FULL;
        }
        for (int idx = start; idx < end; idx++) {
            Slot slot = handler.getSlot(idx);
            if (slot.inventory != playerInv || !slot.hasStack()) {
                continue;
            }
            ItemStack stack = slot.getStack();
            ItemStack stuck = fillStuck[idx - start];
            if (stuck != null && ItemStack.areItemsAndComponentsEqual(stuck, stack)) {
                continue; // the container already rejected exactly this item from this slot
            }
            if (!matchesFilter(stack, filter)) {
                continue;
            }
            if (hasEmpty || fitsPartialStack(handler, containerSize, stack)) {
                return idx;
            }
        }
        return FILL_NO_ITEMS;
    }

    private static boolean fitsPartialStack(ScreenHandler handler, int containerSize, ItemStack stack) {
        for (int i = 0; i < containerSize; i++) {
            ItemStack s = handler.getSlot(i).getStack();
            if (!s.isEmpty() && s.getCount() < s.getMaxCount() && ItemStack.areItemsAndComponentsEqual(s, stack)) {
                return true;
            }
        }
        return false;
    }

    // =====================================================================================
    // v2.2: CLICK_MENU_SLOT
    // =====================================================================================

    /**
     * Left / right clicks ONE slot of an open chest-style container or server menu (never the pause menu, never the
     * player's own armor / offhand / crafting / inventory slots: only container slots 0 .. containerSize-1).
     *
     * Natural pacing: open sync -> slot populated -> hover / settle 2-4 ticks (0.10-0.20 s) -> click ->
     * brief hold 2-3 ticks (0.10-0.15 s) -> release (Close After closes the menu now, otherwise the step ends).
     * A slot click is ONE packet in Minecraft (the mouse release never reaches the server), so hover and hold are
     * reproduced as timing only: there is no cursor movement of any kind.
     * Out-of-range slots do nothing. If the server closes / replaces the menu on its own after the click, the step
     * ends right away instead of waiting out its duration.
     *
     * @return true when this step is finished.
     */
    private boolean tickMenuClick(MinecraftClient client, ClientPlayerEntity player, long elapsedNanos, long totalNanos) {
        if (client.interactionManager == null) {
            return true;
        }
        long timeoutNanos = totalNanos > 0L
                ? Math.max(totalNanos, MIN_TIMEOUT_NANOS)
                : DEFAULT_TIMEOUT_MS * 1_000_000L;
        ScreenHandler handler = player.currentScreenHandler;

        if (!isOpenContainer(client, handler)) {
            // Before the menu ever became ready: wait for it to open (up to the timeout).
            // After that: the server closed it itself (typical for server GUIs), which means we are done.
            return menuPhase >= 1 || elapsedNanos >= timeoutNanos;
        }

        if (menuPhase == 0) {
            if (containerOpenTicks < CONTAINER_SYNC_GRACE_TICKS) {
                containerOpenTicks++;
                return false;
            }
            int containerSize = handler.slots.size() - PLAYER_INVENTORY_SLOTS;
            int idx = current.menuSlot;
            if (containerSize < 1 || idx < 0 || idx >= containerSize) {
                LOGGER.warn("Click Menu Slot: slot {} is outside this container (0..{}), nothing clicked", idx, containerSize - 1);
                return finishMenuClick(player);
            }
            Slot slot = handler.getSlot(idx);
            if (slot.inventory == player.getInventory()) {
                return finishMenuClick(player); // never a player slot
            }
            if (!slot.hasStack()) {
                // the menu may still be filling up: keep waiting until the timeout, then give up without clicking
                return elapsedNanos >= timeoutNanos && finishMenuClick(player);
            }
            menuPhase = 1;
            menuTicks = rollTicks(MENU_HOVER_MIN_TICKS, MENU_HOVER_MAX_TICKS);
            return false;
        }

        if (menuPhase == 1) {
            if (--menuTicks > 0) {
                return false; // hovering on the slot
            }
            // press: re-validate right before clicking (the menu may have re-rendered while we settled)
            int containerSize = handler.slots.size() - PLAYER_INVENTORY_SLOTS;
            int idx = current.menuSlot;
            if (containerSize >= 1 && idx >= 0 && idx < containerSize) {
                Slot slot = handler.getSlot(idx);
                if (slot.inventory != player.getInventory() && slot.hasStack()) {
                    client.interactionManager.clickSlot(handler.syncId, idx, current.rightClickSlot ? 1 : 0,
                            SlotActionType.PICKUP, player);
                }
            }
            menuPhase = 2;
            menuTicks = rollTicks(MENU_HOLD_MIN_TICKS, MENU_HOLD_MAX_TICKS);
            return false;
        }

        // brief hold, then release
        if (--menuTicks > 0) {
            return false;
        }
        return finishMenuClick(player);
    }

    private boolean finishMenuClick(ClientPlayerEntity player) {
        if (current.closeAfterTransfer) {
            player.closeHandledScreen();
        }
        return true;
    }

    /** Uniform random tick count in [min, max]. */
    private static int rollTicks(int min, int max) {
        return min + ThreadLocalRandom.current().nextInt(max - min + 1);
    }

    // =====================================================================================
    // RESTOCK_HOTBAR
    // =====================================================================================

    /**
     * Tops up a hotbar slot from the main inventory, one click per tick.
     * Phases: 0 = decide (swap in a stack, or start a merge), 1 = drop the picked-up stack on the hotbar slot,
     * 2 = put any leftover back where it came from.
     *
     * @return true when the step is finished.
     */
    private boolean tickRestock(MinecraftClient client, ClientPlayerEntity player, long elapsedNanos, long totalNanos) {
        long timeoutNanos = (totalNanos > 0L ? totalNanos : DEFAULT_TIMEOUT_MS * 1_000_000L);
        ScreenHandler handler = player.currentScreenHandler;

        if (handler != player.playerScreenHandler) {
            // Another container (chest...) is open: inventory clicks would desync. Wait for it to close.
            return elapsedNanos >= timeoutNanos;
        }
        if (client.interactionManager == null || restockClicks >= MAX_RESTOCK_CLICKS) {
            return true;
        }

        int hotbarIdx = current.hotbarSlot >= 1 && current.hotbarSlot <= 9
                ? current.hotbarSlot - 1
                : player.getInventory().getSelectedSlot();
        if (hotbarIdx < 0 || hotbarIdx > 8) {
            return true;
        }
        int targetSlot = HOTBAR_FIRST + hotbarIdx;
        if (targetSlot >= handler.slots.size()) {
            return true;
        }

        if (restockPhase == 0) {
            ItemStack target = handler.getSlot(targetSlot).getStack();

            String filter = MacroStep.normalizeItemId(current.itemFilter);
            if (filter.isEmpty()) {
                if (!target.isEmpty()) {
                    filter = idOf(target);
                } else if (lastHotbarItemId[hotbarIdx] != null) {
                    filter = lastHotbarItemId[hotbarIdx];
                } else {
                    return true; // nothing known to restock with
                }
            }

            boolean targetMatches = !target.isEmpty() && matchesFilter(target, filter);
            if (targetMatches && target.getCount() >= target.getMaxCount()) {
                return true; // already full
            }

            int source = findRestockSource(handler, target, targetMatches, filter);
            if (source < 0) {
                return true; // nothing (more) to restock with
            }

            if (targetMatches) {
                restockSource = source;
                restockClick(client, player, handler, source, 0, SlotActionType.PICKUP); // pick the stack up
                restockPhase = 1;
            } else {
                // empty slot, or holds something else: swap the stack straight into the hotbar slot
                restockClick(client, player, handler, source, hotbarIdx, SlotActionType.SWAP);
                restockPhase = 0; // re-evaluate next tick (may still want a top-up)
            }
            return false;
        } else if (restockPhase == 1) {
            restockClick(client, player, handler, targetSlot, 0, SlotActionType.PICKUP); // merge onto the hotbar stack
            restockPhase = 2;
            return false;
        } else {
            if (!handler.getCursorStack().isEmpty() && restockSource >= 0) {
                restockClick(client, player, handler, restockSource, 0, SlotActionType.PICKUP); // return the leftover
            }
            restockPhase = 0;
            return false;
        }
    }

    private void restockClick(MinecraftClient client, ClientPlayerEntity player, ScreenHandler handler,
                              int slot, int button, SlotActionType type) {
        restockClicks++;
        client.interactionManager.clickSlot(handler.syncId, slot, button, type, player);
    }

    private int findRestockSource(ScreenHandler handler, ItemStack target, boolean targetMatches, String filter) {
        for (int i = MAIN_INV_FIRST; i <= MAIN_INV_LAST && i < handler.slots.size(); i++) {
            ItemStack s = handler.getSlot(i).getStack();
            if (s.isEmpty() || !matchesFilter(s, filter)) {
                continue;
            }
            if (targetMatches && !ItemStack.areItemsAndComponentsEqual(target, s)) {
                continue; // cannot merge stacks that differ in components (enchantments, names...)
            }
            return i;
        }
        return -1;
    }

    // =====================================================================================
    // Item helpers
    // =====================================================================================

    private void recordHotbar(ClientPlayerEntity player) {
        PlayerInventory inv = player.getInventory();
        for (int i = 0; i < 9; i++) {
            ItemStack s = inv.getStack(i);
            if (!s.isEmpty()) {
                lastHotbarItemId[i] = idOf(s);
            }
        }
    }

    private static String idOf(ItemStack stack) {
        return Registries.ITEM.getId(stack.getItem()).toString();
    }

    /** @param normalizedFilter null / empty = any non-empty stack */
    private static boolean matchesFilter(ItemStack stack, String normalizedFilter) {
        if (stack.isEmpty()) {
            return false;
        }
        return normalizedFilter == null || normalizedFilter.isEmpty() || idOf(stack).equals(normalizedFilter);
    }
}
