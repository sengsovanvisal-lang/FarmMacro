package com.custom.farmmacro;

import net.minecraft.util.math.MathHelper;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * One programmable action in the macro's sequential step list.
 * Plain public fields + a no-arg constructor keep Gson (de)serialization trivial.
 * Fields added in v2 have safe defaults, so v1 config files still load unchanged.
 */
public class MacroStep {

    public enum ActionType {
        // ---- v1 values (unchanged) ----
        WALK_FORWARD("Walk Forward"),
        WALK_BACKWARD("Walk Backward"),
        STRAFE_LEFT("Strafe Left"),
        STRAFE_RIGHT("Strafe Right"),
        HOLD_JUMP("Hold Jump"), // v2.2: holds the jump key; can run "With Prev" like walk / strafe / hold-click
        JUMP_ONCE("Jump Once"), // v2.2: ONE jump (single key pulse at the start of the step); can run "With Prev"
        SNEAK("Sneak (Shift)"), // v2.3: holds the sneak key for the duration; can run "With Prev"
        LOOK_AT("Look At"),
        RIGHT_CLICK_WORLD("Right Click"),
        LEFT_CLICK_WORLD("Left Click"),
        HOLD_LEFT_CLICK("Hold Left Click"),
        HOLD_RIGHT_CLICK("Hold Right Click"),
        CHEST_QUICK_MOVE_ALL("Chest Quick-Move All"),
        CLOSE_SCREEN("Close Screen"),
        // ---- v2 values ----
        OPEN_INVENTORY("Open/Close Inventory"),
        HOTBAR_SLOT("Select Hotbar Slot"),
        PRESS_ENTER("Press Enter / Chat"),
        RESTOCK_HOTBAR("Restock Hotbar"),
        TAKE_FROM_CONTAINER("Take From Container"),
        DROP_ITEM("Drop Item"),
        // ---- v2.1 values ----
        PUT_ONE_IN_CONTAINER("Put One In Container"),
        PUT_ALL_IN_CONTAINER("Dump All To Container"),
        // ---- v2.2 values ----
        FILL_CONTAINER_UNTIL_FULL("Fill Until Full"),
        CLICK_MENU_SLOT("Click Menu Slot"),
        // ---- v1 value kept last in the cycle ----
        WAIT("Wait");

        private final String label;

        ActionType(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }

        public ActionType next() {
            ActionType[] all = values();
            return all[(ordinal() + 1) % all.length];
        }

        public ActionType previous() {
            ActionType[] all = values();
            return all[(ordinal() - 1 + all.length) % all.length];
        }

        // ---- which editor controls are relevant for this type ----

        public boolean usesLook() {
            return this == LOOK_AT;
        }

        /** "Close After" toggle. */
        public boolean usesClose() {
            return this == CHEST_QUICK_MOVE_ALL || this == TAKE_FROM_CONTAINER
                    || this == PUT_ONE_IN_CONTAINER || this == PUT_ALL_IN_CONTAINER
                    || this == FILL_CONTAINER_UNTIL_FULL || this == CLICK_MENU_SLOT;
        }

        public boolean usesSlot() {
            return this == HOTBAR_SLOT || this == RESTOCK_HOTBAR || this == DROP_ITEM;
        }

        /** Slot 0 means "the currently selected hotbar slot". */
        public boolean slotAllowsCurrent() {
            return this == RESTOCK_HOTBAR || this == DROP_ITEM;
        }

        public boolean usesFilter() {
            return this == RESTOCK_HOTBAR || this == TAKE_FROM_CONTAINER || this == PUT_ALL_IN_CONTAINER
                    || this == FILL_CONTAINER_UNTIL_FULL;
        }

        /** PUT_ONE_IN_CONTAINER: relative player-inventory slot 0..35 (0-26 main inventory, 27-35 hotbar 1-9). */
        public boolean usesSourceSlot() {
            return this == PUT_ONE_IN_CONTAINER;
        }

        public boolean usesDropMode() {
            return this == DROP_ITEM;
        }

        public boolean usesText() {
            return this == PRESS_ENTER;
        }

        // ---- v2.2 ----

        /** Movement / held-click steps: the ONLY steps that may run together ("With Previous"). */
        public boolean isChannel() {
            return this == WALK_FORWARD || this == WALK_BACKWARD || this == STRAFE_LEFT || this == STRAFE_RIGHT
                    || this == HOLD_JUMP || this == JUMP_ONCE || this == SNEAK || this == HOLD_LEFT_CLICK || this == HOLD_RIGHT_CLICK;
        }

        /** Sprint toggle (sprint only matters while walking forward). */
        public boolean usesSprint() {
            return this == WALK_FORWARD;
        }

        /** Fast Move toggle for the multi-slot container transfers. */
        public boolean usesFast() {
            return this == CHEST_QUICK_MOVE_ALL || this == TAKE_FROM_CONTAINER || this == PUT_ALL_IN_CONTAINER
                    || this == FILL_CONTAINER_UNTIL_FULL;
        }

        /** CLICK_MENU_SLOT: container slot index + left / right click. */
        public boolean usesMenuSlot() {
            return this == CLICK_MENU_SLOT;
        }

        /** FILL_CONTAINER_UNTIL_FULL: how long to wait for more items to arrive. */
        public boolean usesFillTimeout() {
            return this == FILL_CONTAINER_UNTIL_FULL;
        }
    }

    /** Hard cap (7 days) so durationMs * 1_000_000 can never overflow a long. */
    public static final long MAX_DURATION_MS = 7L * 24L * 60L * 60L * 1000L;
    public static final int MAX_TEXT_LENGTH = 256;
    /** Hard cap for per-step timing randomization (3 client ticks). */
    public static final int MAX_JITTER_MS = 150;
    /** Largest chest-style menu has 6 rows = 54 slots (indices 0..53). */
    public static final int MAX_MENU_SLOT = 53;
    private static final long MS_PER_TICK = 50L;

    // ---- v1 fields ----
    public ActionType type = ActionType.WAIT;
    public long durationMs = 1000L;
    public float targetYaw = 0f;
    public float targetPitch = 0f;
    public boolean closeAfterTransfer = true;

    // ---- v2 fields ----
    /** 0 = current hotbar slot (RESTOCK_HOTBAR / DROP_ITEM), otherwise hotbar slot 1..9. */
    public int hotbarSlot = 0;
    /** Item id such as "minecraft:wheat". Blank = no filter. */
    public String itemFilter = "";
    /** DROP_ITEM: false = drop a single item, true = drop the whole stack. */
    public boolean dropFullStack = false;
    /** PRESS_ENTER: "/command ..." or a chat message. Blank = press Enter on the open screen. */
    public String text = "";

    // ---- v2.1 fields ----
    /**
     * PUT_ONE_IN_CONTAINER: relative index 0..35 into the player's 27 main inventory slots + 9 hotbar slots
     * (0-26 = main inventory top-left to bottom-right, 27-35 = hotbar slots 1-9), in the order a container GUI shows them.
     */
    public int sourceSlot = 0;

    // ---- v2.2 fields (old configs simply keep these defaults) ----
    /** Movement / hold-click steps only: run together with the previous step instead of after it. */
    public boolean withPrevious = false;
    /** WALK_FORWARD only: also hold the sprint key. */
    public boolean sprint = false;
    /** Container transfers: several clicks per tick and a shorter open wait instead of the paced default. */
    public boolean fastMove = false;
    /** Adds a random extra delay of 0..jitterMs to this step (never shortens it). Off by default. */
    public boolean randomize = false;
    /** Upper bound of the random extra delay, 0..MAX_JITTER_MS. */
    public int jitterMs = 100;
    /** CLICK_MENU_SLOT: 0-based container slot (0 = top-left, row by row). */
    public int menuSlot = 0;
    /** CLICK_MENU_SLOT: false = left click, true = right click. */
    public boolean rightClickSlot = false;
    /** FILL_CONTAINER_UNTIL_FULL: max time to wait for more matching items once the container is open (0 = do not wait). */
    public long fillTimeoutMs = 30_000L;

    public MacroStep() {
    }

    public MacroStep(ActionType type, long durationMs) {
        this.type = type;
        this.durationMs = durationMs;
    }

    public MacroStep copy() {
        MacroStep c = new MacroStep(type, durationMs);
        c.targetYaw = targetYaw;
        c.targetPitch = targetPitch;
        c.closeAfterTransfer = closeAfterTransfer;
        c.hotbarSlot = hotbarSlot;
        c.itemFilter = itemFilter;
        c.dropFullStack = dropFullStack;
        c.text = text;
        c.sourceSlot = sourceSlot;
        c.withPrevious = withPrevious;
        c.sprint = sprint;
        c.fastMove = fastMove;
        c.randomize = randomize;
        c.jitterMs = jitterMs;
        c.menuSlot = menuSlot;
        c.rightClickSlot = rightClickSlot;
        c.fillTimeoutMs = fillTimeoutMs;
        return c;
    }

    /**
     * Repairs values loaded from a hand-edited / corrupt / older config.
     *
     * @return false if the step is unusable (e.g. unknown action type) and should be dropped.
     */
    public boolean sanitize() {
        if (type == null) {
            return false;
        }
        durationMs = Math.max(0L, Math.min(durationMs, MAX_DURATION_MS));
        if (!Float.isFinite(targetYaw)) {
            targetYaw = 0f;
        }
        targetPitch = Float.isFinite(targetPitch) ? MathHelper.clamp(targetPitch, -90f, 90f) : 0f;

        sourceSlot = Math.max(0, Math.min(35, sourceSlot));
        hotbarSlot = Math.max(0, Math.min(9, hotbarSlot));
        if (!type.slotAllowsCurrent() && type.usesSlot() && hotbarSlot == 0) {
            hotbarSlot = 1; // HOTBAR_SLOT needs a concrete slot
        }
        itemFilter = itemFilter == null ? "" : itemFilter.trim().toLowerCase(Locale.ROOT);
        if (text == null) {
            text = "";
        }
        text = text.trim();
        if (text.length() > MAX_TEXT_LENGTH) {
            text = text.substring(0, MAX_TEXT_LENGTH);
        }

        // v2.2
        jitterMs = Math.max(0, Math.min(MAX_JITTER_MS, jitterMs));
        menuSlot = Math.max(0, Math.min(MAX_MENU_SLOT, menuSlot));
        fillTimeoutMs = Math.max(0L, Math.min(fillTimeoutMs, MAX_DURATION_MS));
        if (!type.isChannel()) {
            withPrevious = false;
        }
        if (!type.usesSprint()) {
            sprint = false;
        }
        if (!type.usesFast()) {
            fastMove = false;
        }
        return true;
    }

    // =====================================================================================
    // Display helpers
    // =====================================================================================

    /** e.g. "WALK_FORWARD - 0.5s", "WAIT - 45.0m", "RESTOCK_HOTBAR - 2.0s (slot 3, wheat)". */
    public String describe() {
        StringBuilder sb = new StringBuilder();
        sb.append(type.name()).append(" - ").append(formatDuration(durationMs));
        String extra = describeExtra();
        String mods = describeModifiers();
        String joined = extra.isEmpty() ? mods : (mods.isEmpty() ? extra : extra + ", " + mods);
        if (!joined.isEmpty()) {
            sb.append(" (").append(joined).append(')');
        }
        return sb.toString();
    }

    private String describeExtra() {
        return switch (type) {
            case LOOK_AT -> String.format(Locale.ROOT, "yaw %.1f, pitch %.1f", targetYaw, targetPitch);
            case CHEST_QUICK_MOVE_ALL -> closeAfterTransfer ? "close after" : "keep open";
            case TAKE_FROM_CONTAINER, PUT_ALL_IN_CONTAINER ->
                    (itemFilter == null || itemFilter.isEmpty() ? "all items" : shortId(itemFilter))
                            + (closeAfterTransfer ? ", close after" : ", keep open");
            case PUT_ONE_IN_CONTAINER -> "slot " + sourceSlot + (sourceSlot >= 27 ? " (hotbar " + (sourceSlot - 26) + ")" : "")
                    + (closeAfterTransfer ? ", close after" : ", keep open");
            case FILL_CONTAINER_UNTIL_FULL ->
                    (itemFilter == null || itemFilter.isEmpty() ? "all items" : shortId(itemFilter))
                            + ", wait " + formatDuration(fillTimeoutMs)
                            + (closeAfterTransfer ? ", close after" : ", keep open");
            case CLICK_MENU_SLOT -> "slot " + menuSlot + ", " + (rightClickSlot ? "right" : "left") + " click"
                    + (closeAfterTransfer ? ", close after" : ", keep open");
            case HOTBAR_SLOT -> "slot " + hotbarSlot;
            case RESTOCK_HOTBAR -> slotText() + ", "
                    + (itemFilter == null || itemFilter.isEmpty() ? "auto item" : shortId(itemFilter));
            case DROP_ITEM -> slotText() + ", " + (dropFullStack ? "full stack" : "1 item");
            case PRESS_ENTER -> {
                String t = text == null ? "" : text.trim();
                if (t.isEmpty()) {
                    yield "Enter key";
                }
                yield "\"" + (t.length() > 28 ? t.substring(0, 28) + "..." : t) + "\"";
            }
            default -> "";
        };
    }

    /** v2.2 per-step modifiers, e.g. "with prev, sprint, +0-100ms". */
    private String describeModifiers() {
        List<String> m = new ArrayList<>();
        if (withPrevious && type.isChannel()) {
            m.add("with prev");
        }
        if (sprint && type.usesSprint()) {
            m.add("sprint");
        }
        if (fastMove && type.usesFast()) {
            m.add("fast");
        }
        if (randomize) {
            m.add("+0-" + jitterMs + "ms");
        }
        return String.join(", ", m);
    }

    private String slotText() {
        return hotbarSlot >= 1 ? "slot " + hotbarSlot : "current slot";
    }

    private static String shortId(String id) {
        return id.startsWith("minecraft:") ? id.substring("minecraft:".length()) : id;
    }

    // =====================================================================================
    // Item id helpers
    // =====================================================================================

    /** "Wheat " -> "minecraft:wheat"; "" stays "". */
    public static String normalizeItemId(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.trim().toLowerCase(Locale.ROOT);
        if (s.isEmpty()) {
            return "";
        }
        return s.indexOf(':') >= 0 ? s : "minecraft:" + s;
    }

    /** Expects an already normalized id. */
    public static boolean isValidItemId(String normalized) {
        return normalized != null && normalized.matches("[a-z0-9_.\\-]+:[a-z0-9_./\\-]+");
    }

    // =====================================================================================
    // Time helpers
    // =====================================================================================

    /** Milliseconds to client ticks, never less than 1 so fast steps cannot round down to 0 and be skipped. */
    public static int msToTicks(long ms) {
        return (int) Math.max(1L, Math.round(ms / (double) MS_PER_TICK));
    }

    /** Compact duration: under a minute shows seconds ("0.5s"), otherwise minutes ("45.0m"). */
    public static String formatDuration(long ms) {
        if (ms >= 60_000L) {
            return trimZero(ms / 60_000.0) + "m";
        }
        return trimZero(ms / 1000.0) + "s";
    }

    /** MM:SS.s countdown used by the GUI. */
    public static String formatCountdown(long ms) {
        ms = Math.max(0L, ms);
        long minutes = ms / 60_000L;
        long seconds = (ms / 1000L) % 60L;
        long tenths = (ms / 100L) % 10L;
        return String.format(Locale.ROOT, "%02d:%02d.%d", minutes, seconds, tenths);
    }

    /** MM:SS countdown used by the HUD. */
    public static String formatCountdownShort(long ms) {
        ms = Math.max(0L, ms);
        long minutes = ms / 60_000L;
        long seconds = (ms / 1000L) % 60L;
        return String.format(Locale.ROOT, "%02d:%02d", minutes, seconds);
    }

    private static String trimZero(double v) {
        String s = String.format(Locale.ROOT, "%.2f", v); // "0.50", "45.00", "0.05"
        if (s.endsWith("0")) {
            s = s.substring(0, s.length() - 1);           // "0.5", "45.0"
        }
        return s;
    }
}
