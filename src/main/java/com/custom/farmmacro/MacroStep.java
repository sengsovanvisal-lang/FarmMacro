package com.custom.farmmacro;

import net.minecraft.util.math.MathHelper;

import java.util.Locale;

/**
 * One programmable action in the macro's sequential step list.
 * Plain public fields + a no-arg constructor keep Gson (de)serialization trivial.
 */
public class MacroStep {

    public enum ActionType {
        WALK_FORWARD("Walk Forward"),
        WALK_BACKWARD("Walk Backward"),
        STRAFE_LEFT("Strafe Left"),
        STRAFE_RIGHT("Strafe Right"),
        LOOK_AT("Look At"),
        RIGHT_CLICK_WORLD("Right Click"),
        LEFT_CLICK_WORLD("Left Click"),
        HOLD_LEFT_CLICK("Hold Left Click"),
        HOLD_RIGHT_CLICK("Hold Right Click"),
        CHEST_QUICK_MOVE_ALL("Chest Quick-Move All"),
        CLOSE_SCREEN("Close Screen"),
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
    }

    /** Hard cap (7 days) so durationMs * 1_000_000 can never overflow a long. */
    public static final long MAX_DURATION_MS = 7L * 24L * 60L * 60L * 1000L;

    public ActionType type = ActionType.WAIT;
    public long durationMs = 1000L;
    public float targetYaw = 0f;
    public float targetPitch = 0f;
    public boolean closeAfterTransfer = true;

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
        return c;
    }

    /**
     * Repairs values loaded from a hand-edited / corrupt config.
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
        return true;
    }

    /** e.g. "WALK_FORWARD - 0.5s", "WAIT - 45.0m", "LOOK_AT - 2.0s (yaw 90.0, pitch 12.5)". */
    public String describe() {
        StringBuilder sb = new StringBuilder();
        sb.append(type.name()).append(" - ").append(formatDuration(durationMs));
        if (type == ActionType.LOOK_AT) {
            sb.append(String.format(Locale.ROOT, " (yaw %.1f, pitch %.1f)", targetYaw, targetPitch));
        } else if (type == ActionType.CHEST_QUICK_MOVE_ALL) {
            sb.append(closeAfterTransfer ? " (close after)" : " (keep open)");
        }
        return sb.toString();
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
        String s = String.format(Locale.ROOT, "%.2f", v); // "0.50", "45.00", "0.25"
        if (s.endsWith("0")) {
            s = s.substring(0, s.length() - 1);           // "0.5", "45.0", "0.25"
        }
        return s;
    }
}
