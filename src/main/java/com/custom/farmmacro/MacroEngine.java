package com.custom.farmmacro;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.screen.Generic3x3ContainerScreenHandler;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.screen.HopperScreenHandler;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.ShulkerBoxScreenHandler;
import net.minecraft.screen.slot.Slot;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Shared macro controller. Lives independently of any GUI screen and is driven by
 * ClientTickEvents.END_CLIENT_TICK.
 *
 * Step durations use System.nanoTime() (wall clock), never tick counting, so a 45 minute
 * WAIT stays accurate even when the server's TPS drops.
 */
public final class MacroEngine {

    private static final MacroEngine INSTANCE = new MacroEngine();

    public static MacroEngine get() {
        return INSTANCE;
    }

    /** CHEST_QUICK_MOVE_ALL moves one slot every this many client ticks. */
    private static final int TRANSFER_INTERVAL_TICKS = 3;
    /** Ticks to wait after a container opens so the server's slot contents have arrived. */
    private static final int CONTAINER_SYNC_GRACE_TICKS = 5;
    /** If a CHEST step has duration 0, wait this long for a container to open. */
    private static final long DEFAULT_CONTAINER_TIMEOUT_MS = 3000L;
    /** Max timer overshoot carried into the next step (keeps long loops drift-free without bursts after lag). */
    private static final long MAX_CARRY_NANOS = 100_000_000L;

    // ---- user data (edited by the GUI, persisted by MacroConfigManager) ----
    private final List<MacroStep> steps = new ArrayList<>();
    private boolean loopEnabled = false;

    // ---- runtime state (client thread only) ----
    private boolean running = false;
    private int stepIndex = 0;
    private MacroStep current = null;
    private long stepStartNanos = 0L;

    // LOOK_AT
    private float lookStartYaw;
    private float lookStartPitch;
    private float lookYawDelta;
    private float lookEndPitch;

    // CHEST_QUICK_MOVE_ALL
    private int transferCursor;
    private int ticksSinceClick;
    private int containerOpenTicks;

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

    public void removeStep(int index) {
        if (index >= 0 && index < steps.size()) {
            steps.remove(index);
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

    /** Milliseconds left on the active step (for CHEST steps: left until the container timeout). */
    public long getRemainingMs() {
        if (!running || current == null) {
            return 0L;
        }
        long elapsedMs = (System.nanoTime() - stepStartNanos) / 1_000_000L;
        return Math.max(0L, current.durationMs - elapsedMs);
    }

    // =====================================================================================
    // Control
    // =====================================================================================

    public boolean start(MinecraftClient client) {
        if (running) {
            return true;
        }
        if (client.player == null || client.world == null || steps.isEmpty()) {
            return false;
        }
        try {
            running = true;
            beginStep(client, 0, System.nanoTime());
            client.player.sendMessage(Text.literal("[Farm Macro] Started"), true);
            return true;
        } catch (Exception e) {
            FarmMacroMod.LOGGER.error("Failed to start macro", e);
            stop(client, "Stopped (error)");
            return false;
        }
    }

    public void toggle(MinecraftClient client) {
        if (running) {
            stop(client, "Stopped");
        } else if (!start(client) && client.player != null) {
            client.player.sendMessage(Text.literal("[Farm Macro] Cannot start (no steps?)"), true);
        }
    }

    public void stop(MinecraftClient client) {
        stop(client, "Stopped");
    }

    /** Always safe to call: releases every overridden key no matter what state we are in. */
    public void stop(MinecraftClient client, String reason) {
        boolean wasRunning = running;
        running = false;
        current = null;
        releaseAllKeys(client);
        if (wasRunning && reason != null && client != null && client.player != null) {
            client.player.sendMessage(Text.literal("[Farm Macro] " + reason), true);
        }
    }

    /** Guarantees no movement / attack / use key stays stuck down. */
    public void releaseAllKeys(MinecraftClient client) {
        if (client == null || client.options == null) {
            return;
        }
        client.options.forwardKey.setPressed(false);
        client.options.backKey.setPressed(false);
        client.options.leftKey.setPressed(false);
        client.options.rightKey.setPressed(false);
        client.options.attackKey.setPressed(false);
        client.options.useKey.setPressed(false);
    }

    // =====================================================================================
    // Tick
    // =====================================================================================

    public void onTick(MinecraftClient client) {
        if (!running) {
            return;
        }
        try {
            if (client.player == null || client.world == null) {
                stop(client, "Stopped (left world)");
                return;
            }
            if (!client.player.isAlive() || client.player.getHealth() <= 0.0f) {
                stop(client, "Stopped (player died)");
                return;
            }
            MacroStep step = current;
            if (step == null || step.type == null) {
                stop(client, "Stopped");
                return;
            }

            long now = System.nanoTime();
            long elapsed = now - stepStartNanos;
            long total = step.durationMs * 1_000_000L;

            switch (step.type) {
                // Keys are re-asserted every tick: opening a screen calls KeyBinding.unpressAll().
                case WALK_FORWARD -> client.options.forwardKey.setPressed(true);
                case WALK_BACKWARD -> client.options.backKey.setPressed(true);
                case STRAFE_LEFT -> client.options.leftKey.setPressed(true);
                case STRAFE_RIGHT -> client.options.rightKey.setPressed(true);
                case HOLD_LEFT_CLICK -> client.options.attackKey.setPressed(true);
                case HOLD_RIGHT_CLICK -> client.options.useKey.setPressed(true);
                case LOOK_AT -> applyLook(client.player, elapsed, total);
                case CHEST_QUICK_MOVE_ALL -> {
                    // Completion is event based (transfer done / timeout), not just elapsed time.
                    if (tickChestTransfer(client, elapsed, total)) {
                        advance(client, now, false);
                    }
                    return;
                }
                default -> {
                    // RIGHT_CLICK_WORLD / LEFT_CLICK_WORLD / CLOSE_SCREEN act once in beginStep;
                    // WAIT does nothing. All of them just wait out the remaining duration.
                }
            }

            if (elapsed >= total) {
                advance(client, now, true);
            }
        } catch (Exception e) {
            FarmMacroMod.LOGGER.error("Macro error, stopping", e);
            stop(client, "Stopped (error, see log)");
        }
    }

    // =====================================================================================
    // Step transitions
    // =====================================================================================

    private void advance(MinecraftClient client, long now, boolean timeBased) {
        releaseAllKeys(client);

        int idx = indexOfIdentity(current);
        if (idx < 0) {
            idx = stepIndex - 1; // current step was deleted in the GUI: continue with whatever took its slot
        }
        int next = idx + 1;

        if (next >= steps.size()) {
            if (loopEnabled && !steps.isEmpty()) {
                next = 0;
            } else {
                stop(client, "Finished");
                return;
            }
        }

        long nextStart = now;
        if (timeBased) {
            long idealEnd = stepStartNanos + current.durationMs * 1_000_000L;
            long overshoot = Math.max(0L, now - idealEnd);
            nextStart = now - Math.min(overshoot, MAX_CARRY_NANOS);
        }
        beginStep(client, next, nextStart);
    }

    private void beginStep(MinecraftClient client, int index, long startNanos) {
        releaseAllKeys(client); // e.g. movement step -> WAIT must never leave a key down

        stepIndex = index;
        current = steps.get(index);
        stepStartNanos = startNanos;
        transferCursor = 0;
        ticksSinceClick = TRANSFER_INTERVAL_TICKS; // first click happens as soon as allowed
        containerOpenTicks = 0;

        ClientPlayerEntity player = client.player;
        if (current.type == null || player == null) {
            return;
        }
        switch (current.type) {
            case LOOK_AT -> {
                lookStartYaw = player.getYaw();
                lookStartPitch = player.getPitch();
                lookYawDelta = MathHelper.wrapDegrees(current.targetYaw - lookStartYaw); // shortest way round
                lookEndPitch = MathHelper.clamp(current.targetPitch, -90f, 90f);
            }
            case RIGHT_CLICK_WORLD -> clickOnce(client.options.useKey);
            case LEFT_CLICK_WORLD -> clickOnce(client.options.attackKey);
            case CLOSE_SCREEN -> {
                if (client.currentScreen instanceof HandledScreen<?>) {
                    player.closeHandledScreen();
                }
            }
            default -> {
            }
        }
    }

    /**
     * Registers exactly one key press with the game (same path as a physical click), so vanilla's
     * own input handling performs one use/attack on the next tick.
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
        // prevYaw -> yaw interpolation spin the camera the long way round.
        player.setYaw(lookStartYaw + lookYawDelta * eased);
        player.setPitch(MathHelper.clamp(lookStartPitch + (lookEndPitch - lookStartPitch) * eased, -90f, 90f));
    }

    // =====================================================================================
    // CHEST_QUICK_MOVE_ALL
    // =====================================================================================

    /**
     * @return true when this step is finished (transfer complete, or no container opened in time).
     */
    private boolean tickChestTransfer(MinecraftClient client, long elapsedNanos, long totalNanos) {
        long timeoutNanos = totalNanos > 0L ? totalNanos : DEFAULT_CONTAINER_TIMEOUT_MS * 1_000_000L;
        ClientPlayerEntity player = client.player;
        ScreenHandler handler = player.currentScreenHandler;

        if (!(client.currentScreen instanceof HandledScreen<?>) || !isTransferableContainer(handler)) {
            // Nothing open (yet). Keep waiting for the preceding right-click to open it, up to the timeout.
            return elapsedNanos >= timeoutNanos;
        }
        if (client.interactionManager == null) {
            return true;
        }

        if (containerOpenTicks < CONTAINER_SYNC_GRACE_TICKS) {
            containerOpenTicks++;
            return false;
        }
        if (++ticksSinceClick < TRANSFER_INTERVAL_TICKS) {
            return false;
        }
        ticksSinceClick = 0;

        PlayerInventory playerInv = player.getInventory();
        List<Slot> slots = handler.slots;
        while (transferCursor < slots.size()) {
            int idx = transferCursor++;
            Slot slot = slots.get(idx);
            // Container-side slots only: anything not backed by the player's own inventory.
            if (slot.inventory != playerInv && slot.hasStack()) {
                client.interactionManager.clickSlot(handler.syncId, idx, 0, SlotActionType.QUICK_MOVE, player);
                return false; // one slot per interval
            }
        }

        // Every container slot has been tried once.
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
}
