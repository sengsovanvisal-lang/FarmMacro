package com.custom.farmmacro;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

public class FarmMacroScreen extends Screen {

    // ---- layout constants ----
    private static final int BTN_H = 18;
    private static final int ROW_H = 22;
    private static final int GAP = 4;
    private static final int Y_STATUS = 5;
    private static final int Y_BAR = 16;
    private static final int Y_PRESET = 38;
    private static final int Y_FAILSAFE = 60;
    private static final int Y_EDIT_LABEL = 81;
    private static final int Y_EDIT1 = 91;
    private static final int Y_EDIT2 = 113;
    private static final int Y_INFO = 134;
    private static final int Y_HEADER = 146;
    private static final int LIST_TOP = 157;

    private static final int COLOR_WHITE = 0xFFFFFFFF;
    private static final int COLOR_GRAY = 0xFFAAAAAA;
    private static final int COLOR_DARK_GRAY = 0xFF777777;
    private static final int COLOR_GREEN = 0xFF55FF55;
    private static final int COLOR_RED = 0xFFFF5555;
    private static final int COLOR_YELLOW = 0xFFFFFF55;
    private static final int COLOR_CYAN = 0xFF55FFFF;

    /** Gray placeholder text drawn inside an empty text field. */
    private record Hint(TextFieldWidget box, String text, int x, int y) {
    }

    private final MacroEngine engine = MacroEngine.get();

    // ---- editor state that must survive init() (resize / rebuild) ----
    private MacroStep.ActionType selectedType = MacroStep.ActionType.WAIT;
    private boolean unitMinutes = false;
    private String durationText = "1";
    private float capturedYaw = 0f;
    private float capturedPitch = 0f;
    private boolean closeAfterTransfer = true;
    private int slotChoice = 0;
    private String filterText = "";
    private boolean dropFullStack = false;
    private String commandText = "";
    private int editingIndex = -1;
    /** PUT_ONE_IN_CONTAINER: true = pick from the hotbar (1-9), false = main inventory (1-27). */
    private boolean putHotbar = true;
    private String putSlotText = "1";

    private String presetName = "";
    private int page = 0;
    private String feedback = "";
    private int feedbackColor = COLOR_GRAY;

    // ---- widgets / layout (rebuilt in init()) ----
    private ButtonWidget startStopButton;
    private TextFieldWidget presetBox;
    private final List<Hint> hints = new ArrayList<>();
    private int contentX;
    private int contentW;
    private int rowsPerPage = 1;
    private int fsLabel1X;
    private int fsLabel2X;

    public FarmMacroScreen() {
        super(Text.literal("Farm Macro"));
        ClientPlayerEntity p = MinecraftClient.getInstance().player;
        if (p != null) {
            capturedYaw = p.getYaw();
            capturedPitch = MathHelper.clamp(p.getPitch(), -90f, 90f);
        }
    }

    /** Keep the world (and the macro's world-based behaviour) running while the GUI is open. */
    @Override
    public boolean shouldPause() {
        return false;
    }

    @Override
    public void removed() {
        MacroConfigManager.save(engine); // auto-save the active config on close
    }

    // =====================================================================================
    // Layout
    // =====================================================================================

    @Override
    protected void init() {
        hints.clear();
        contentW = Math.min(this.width - 16, 440);
        contentX = (this.width - contentW) / 2;
        int right = contentX + contentW;

        buildTopBar();
        buildPresetRow();
        buildFailSafeRow();
        buildEditorRows(right);
        buildStepList(right);
    }

    private void buildTopBar() {
        int barW = (contentW - 3 * GAP) / 4;
        int x = contentX;

        startStopButton = this.addDrawableChild(button(startStopLabel(), x, Y_BAR, barW, b -> toggleMacro()));
        x += barW + GAP;

        this.addDrawableChild(button(loopLabel(), x, Y_BAR, barW, b -> {
            engine.setLoopEnabled(!engine.isLoopEnabled());
            b.setMessage(Text.literal(loopLabel()));
        }));
        x += barW + GAP;

        this.addDrawableChild(button(fit("Save Config", "Save", barW), x, Y_BAR, barW, b -> saveNow()));
        x += barW + GAP;

        this.addDrawableChild(button(fit("Load Config", "Load", barW), x, Y_BAR, barW, b -> loadNow()));
    }

    private void buildPresetRow() {
        int right = contentX + contentW;
        int boxW = Math.max(60, contentW / 4);
        int pickW = 34;
        int btnW = (contentW - boxW - pickW - 4 * GAP) / 3;
        int x = contentX;

        presetBox = new TextFieldWidget(this.textRenderer, x, Y_PRESET, boxW, BTN_H, Text.literal("Preset name"));
        presetBox.setMaxLength(MacroEngine.MAX_PRESET_NAME);
        presetBox.setText(presetName);
        presetBox.setChangedListener(s -> presetName = s);
        this.addDrawableChild(presetBox);
        hints.add(new Hint(presetBox, "Preset name", x + 4, Y_PRESET + 5));
        x += boxW + GAP;

        this.addDrawableChild(button("Pick", x, Y_PRESET, pickW, b -> pickPreset()));
        x += pickW + GAP;

        this.addDrawableChild(button(fit("Save Preset", "Save", btnW), x, Y_PRESET, btnW, b -> savePreset()));
        x += btnW + GAP;

        this.addDrawableChild(button(fit("Load Preset", "Load", btnW), x, Y_PRESET, btnW, b -> loadPreset()));
        x += btnW + GAP;

        int lastW = right - x;
        this.addDrawableChild(button(fit("Delete Preset", "Del", lastW), x, Y_PRESET, lastW, b -> deletePreset()));
    }

    private void buildFailSafeRow() {
        MacroEngine.FailSafeSettings fs = engine.getFailSafe();
        int x = contentX;
        int toggleW = 112;

        this.addDrawableChild(button(failSafeLabel(), x, Y_FAILSAFE, toggleW, b -> {
            engine.getFailSafe().enabled = !engine.getFailSafe().enabled;
            b.setMessage(Text.literal(failSafeLabel()));
        }));
        x += toggleW + GAP + 2;

        String durLabel = "Min uses:";
        fsLabel1X = x;
        x += this.textRenderer.getWidth(durLabel) + 4;
        TextFieldWidget durBox = new TextFieldWidget(this.textRenderer, x, Y_FAILSAFE, 38, BTN_H, Text.literal("Min durability"));
        durBox.setMaxLength(5);
        durBox.setTextPredicate(s -> s.matches("[0-9]*"));
        durBox.setText(String.valueOf(fs.minDurability));
        durBox.setChangedListener(s -> {
            try {
                engine.getFailSafe().minDurability = s.isEmpty() ? 0 : Integer.parseInt(s);
            } catch (NumberFormatException ignored) {
                // keep the previous value until the text is a valid number again
            }
        });
        this.addDrawableChild(durBox);
        x += 38 + 10;

        String hpLabel = "Min HP:";
        fsLabel2X = x;
        x += this.textRenderer.getWidth(hpLabel) + 4;
        TextFieldWidget hpBox = new TextFieldWidget(this.textRenderer, x, Y_FAILSAFE, 38, BTN_H, Text.literal("Min health"));
        hpBox.setMaxLength(5);
        hpBox.setTextPredicate(s -> s.matches("[0-9]*\\.?[0-9]*"));
        hpBox.setText(trimFloat(fs.minHealth));
        hpBox.setChangedListener(s -> {
            try {
                engine.getFailSafe().minHealth = s.isEmpty() ? 0f : Float.parseFloat(s);
            } catch (NumberFormatException ignored) {
                // keep the previous value until the text is a valid number again
            }
        });
        this.addDrawableChild(hpBox);
    }

    private void buildEditorRows(int right) {
        boolean editing = editingIndex >= 0;

        // ---- row 1: [<] [Type >] [duration] [sec/min] ----
        int arrowW = 20;
        int fieldW = 56;
        int unitW = 38;
        int typeW = contentW - arrowW - fieldW - unitW - 4 * GAP;
        int x = contentX;

        this.addDrawableChild(button("<", x, Y_EDIT1, arrowW, b -> {
            selectedType = selectedType.previous();
            this.clearAndInit();
        }));
        x += arrowW + GAP;

        this.addDrawableChild(button(selectedType.label() + " >", x, Y_EDIT1, typeW, b -> {
            selectedType = selectedType.next();
            this.clearAndInit();
        }));
        x += typeW + GAP;

        TextFieldWidget durationField = new TextFieldWidget(this.textRenderer, x, Y_EDIT1, fieldW, BTN_H, Text.literal("Duration"));
        durationField.setMaxLength(12);
        durationField.setTextPredicate(s -> s.matches("[0-9]*[.,]?[0-9]*"));
        durationField.setText(durationText);
        durationField.setChangedListener(s -> durationText = s);
        this.addDrawableChild(durationField);
        x += fieldW + GAP;

        this.addDrawableChild(button(unitMinutes ? "min" : "sec", x, Y_EDIT1, unitW, b -> {
            unitMinutes = !unitMinutes;
            b.setMessage(Text.literal(unitMinutes ? "min" : "sec"));
        }));

        // ---- row 2: context-sensitive parameters (left) + Add/Update + Cancel (right) ----
        int commitW = 84;
        int cancelW = 56;
        int actionsW = commitW + (editing ? GAP + cancelW : 0);
        int paramRight = right - actionsW - GAP;

        String commitLabel = editing ? "Update Step" : "Add Step";
        this.addDrawableChild(button(fit(commitLabel, editing ? "Update" : "Add", commitW),
                right - commitW, Y_EDIT2, commitW, b -> commitStep()));
        if (editing) {
            this.addDrawableChild(button("Cancel", right - commitW - GAP - cancelW, Y_EDIT2, cancelW, b -> cancelEdit()));
        }

        int px = contentX;
        if (selectedType.usesLook()) {
            int w = Math.min(120, paramRight - px);
            this.addDrawableChild(button(fit("Capture Look", "Capture", w), px, Y_EDIT2, w, b -> captureLook()));
        } else if (selectedType == MacroStep.ActionType.CHEST_QUICK_MOVE_ALL) {
            int w = Math.min(120, paramRight - px);
            this.addDrawableChild(button(closeAfterLabel(w), px, Y_EDIT2, w, b -> toggleCloseAfter(b, w)));
        } else if (selectedType == MacroStep.ActionType.PUT_ONE_IN_CONTAINER) {
            int areaW = 96;
            int slotBoxW = 30;
            this.addDrawableChild(button(fit(putHotbar ? "Slot: Hotbar" : "Slot: Inventory", putHotbar ? "Hotbar" : "Inv", areaW),
                    px, Y_EDIT2, areaW, b -> {
                putHotbar = !putHotbar;
                this.clearAndInit();
            }));
            px += areaW + GAP;
            TextFieldWidget slotBox = new TextFieldWidget(this.textRenderer, px, Y_EDIT2, slotBoxW, BTN_H, Text.literal("Slot number"));
            slotBox.setMaxLength(2);
            slotBox.setTextPredicate(s -> s.matches("[0-9]*"));
            slotBox.setText(putSlotText);
            slotBox.setChangedListener(s -> putSlotText = s);
            this.addDrawableChild(slotBox);
            hints.add(new Hint(slotBox, putHotbar ? "1-9" : "1-27", px + 4, Y_EDIT2 + 5));
            px += slotBoxW + GAP;
            int closeW = Math.max(44, paramRight - px);
            this.addDrawableChild(button(closeAfterLabel(closeW), px, Y_EDIT2, closeW, b -> toggleCloseAfter(b, closeW)));
        } else if (selectedType == MacroStep.ActionType.TAKE_FROM_CONTAINER
                || selectedType == MacroStep.ActionType.PUT_ALL_IN_CONTAINER) {
            int w = Math.min(112, paramRight - px);
            this.addDrawableChild(button(closeAfterLabel(w), px, Y_EDIT2, w, b -> toggleCloseAfter(b, w)));
            px += w + GAP;
            addFilterBox(px, paramRight - px, "item id (blank = all)");
        } else if (selectedType == MacroStep.ActionType.HOTBAR_SLOT) {
            int w = Math.min(96, paramRight - px);
            this.addDrawableChild(button(slotLabel(), px, Y_EDIT2, w, b -> cycleSlot(b)));
        } else if (selectedType == MacroStep.ActionType.RESTOCK_HOTBAR) {
            int w = Math.min(96, paramRight - px);
            this.addDrawableChild(button(slotLabel(), px, Y_EDIT2, w, b -> cycleSlot(b)));
            px += w + GAP;
            addFilterBox(px, paramRight - px, "item id (blank = auto)");
        } else if (selectedType == MacroStep.ActionType.DROP_ITEM) {
            int w = Math.min(96, paramRight - px);
            this.addDrawableChild(button(slotLabel(), px, Y_EDIT2, w, b -> cycleSlot(b)));
            px += w + GAP;
            int w2 = Math.min(110, paramRight - px);
            this.addDrawableChild(button(dropModeLabel(), px, Y_EDIT2, w2, b -> {
                dropFullStack = !dropFullStack;
                b.setMessage(Text.literal(dropModeLabel()));
            }));
        } else if (selectedType.usesText()) {
            int w = Math.max(40, paramRight - px);
            TextFieldWidget box = new TextFieldWidget(this.textRenderer, px, Y_EDIT2, w, BTN_H, Text.literal("Command / chat"));
            box.setMaxLength(MacroStep.MAX_TEXT_LENGTH);
            box.setText(commandText);
            box.setChangedListener(s -> commandText = s);
            this.addDrawableChild(box);
            hints.add(new Hint(box, clip("/command or chat (blank = Enter key)", w - 8), px + 4, Y_EDIT2 + 5));
        }
    }

    private void addFilterBox(int x, int w, String hint) {
        int bw = Math.max(40, w);
        TextFieldWidget box = new TextFieldWidget(this.textRenderer, x, Y_EDIT2, bw, BTN_H, Text.literal("Item filter"));
        box.setMaxLength(64);
        box.setTextPredicate(s -> s.matches("[A-Za-z0-9_.:/\\-]*"));
        box.setText(filterText);
        box.setChangedListener(s -> filterText = s);
        this.addDrawableChild(box);
        hints.add(new Hint(box, clip(hint, bw - 8), x + 4, Y_EDIT2 + 5));
    }

    private void buildStepList(int right) {
        int navY = this.height - 22;
        rowsPerPage = Math.max(1, (navY - 14 - LIST_TOP) / ROW_H);

        List<MacroStep> steps = engine.getSteps();
        int total = steps.size();
        int pages = Math.max(1, (total + rowsPerPage - 1) / rowsPerPage);
        page = MathHelper.clamp(page, 0, pages - 1);
        int first = page * rowsPerPage;

        // Row buttons, left to right: Up, Dn, Edit, Copy, Del (total 24+24+34+36+30 + 4 gaps of 2 = 156 px).
        int upW = 24;
        int dnW = 24;
        int editW = 34;
        int copyW = 36;
        int delW = 30;
        int g = 2;
        int bx = right - (upW + dnW + editW + copyW + delW + 4 * g);

        for (int r = 0; r < rowsPerPage && first + r < total; r++) {
            final int idx = first + r;
            int ry = LIST_TOP + r * ROW_H;
            int x = bx;

            ButtonWidget up = this.addDrawableChild(button("Up", x, ry, upW, b -> {
                editingIndex = -1;
                engine.moveStep(idx, -1);
                this.clearAndInit();
            }));
            up.active = idx > 0;
            x += upW + g;

            ButtonWidget dn = this.addDrawableChild(button("Dn", x, ry, dnW, b -> {
                editingIndex = -1;
                engine.moveStep(idx, 1);
                this.clearAndInit();
            }));
            dn.active = idx < total - 1;
            x += dnW + g;

            this.addDrawableChild(button("Edit", x, ry, editW, b -> startEdit(idx)));
            x += editW + g;

            this.addDrawableChild(button("Copy", x, ry, copyW, b -> duplicateStep(idx)));
            x += copyW + g;

            this.addDrawableChild(button("Del", x, ry, delW, b -> {
                editingIndex = -1;
                engine.removeStep(idx);
                this.clearAndInit();
            }));
        }

        // ---- bottom navigation ----
        final int lastPage = pages - 1;
        ButtonWidget prev = this.addDrawableChild(button("< Prev", contentX, navY, 60, b -> {
            page = Math.max(0, page - 1);
            this.clearAndInit();
        }));
        prev.active = page > 0;

        this.addDrawableChild(button("Done", contentX + (contentW - 80) / 2, navY, 80, b -> this.client.setScreen(null)));

        ButtonWidget next = this.addDrawableChild(button("Next >", right - 60, navY, 60, b -> {
            page = Math.min(lastPage, page + 1);
            this.clearAndInit();
        }));
        next.active = page < lastPage;
    }

    // =====================================================================================
    // Widget helpers
    // =====================================================================================

    private ButtonWidget button(String label, int x, int y, int w, Consumer<ButtonWidget> action) {
        return ButtonWidget.builder(Text.literal(label), b -> action.accept(b)).dimensions(x, y, w, BTN_H).build();
    }

    /** Uses the long label when it fits inside the button, otherwise the short one (prevents clipping). */
    private String fit(String full, String shortLabel, int width) {
        return this.textRenderer.getWidth(full) + 8 <= width ? full : shortLabel;
    }

    private String clip(String s, int maxWidth) {
        if (this.textRenderer.getWidth(s) <= maxWidth) {
            return s;
        }
        String cut = this.textRenderer.trimToWidth(s, Math.max(0, maxWidth - this.textRenderer.getWidth("...")));
        return cut + "...";
    }

    // =====================================================================================
    // Labels
    // =====================================================================================

    private String startStopLabel() {
        return engine.isRunning() ? "Stop" : "Start";
    }

    private String loopLabel() {
        return "Loop: " + (engine.isLoopEnabled() ? "ON" : "OFF");
    }

    private String failSafeLabel() {
        return "Fail-Safes: " + (engine.getFailSafe().enabled ? "ON" : "OFF");
    }

    private String closeAfterLabel(int w) {
        return fit("Close After: " + (closeAfterTransfer ? "ON" : "OFF"), "Close: " + (closeAfterTransfer ? "ON" : "OFF"), w);
    }

    private void toggleCloseAfter(ButtonWidget b, int w) {
        closeAfterTransfer = !closeAfterTransfer;
        b.setMessage(Text.literal(closeAfterLabel(w)));
    }

    private String dropModeLabel() {
        return dropFullStack ? "Drop: Full Stack" : "Drop: 1 Item";
    }

    /** HOTBAR_SLOT needs a concrete slot; RESTOCK_HOTBAR / DROP_ITEM also allow 0 = "current slot". */
    private int effectiveSlot() {
        if (!selectedType.slotAllowsCurrent() && slotChoice < 1) {
            return 1;
        }
        return slotChoice;
    }

    private String slotLabel() {
        int s = effectiveSlot();
        return s == 0 ? "Slot: Current" : "Slot: " + s;
    }

    private void cycleSlot(ButtonWidget b) {
        int next = effectiveSlot() + 1;
        if (next > 9) {
            next = selectedType.slotAllowsCurrent() ? 0 : 1;
        }
        slotChoice = next;
        b.setMessage(Text.literal(slotLabel()));
    }

    private static String trimFloat(float v) {
        String s = String.format(Locale.ROOT, "%.2f", v);
        while (s.contains(".") && (s.endsWith("0") || s.endsWith("."))) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    // =====================================================================================
    // Actions: macro / config
    // =====================================================================================

    private void toggleMacro() {
        MinecraftClient mc = this.client;
        if (engine.isRunning()) {
            engine.stop(mc);
            return;
        }
        if (!engine.canStart(mc)) {
            setFeedback("Cannot start: add at least one step and be in a world.", COLOR_RED);
            return;
        }
        mc.setScreen(null); // close the GUI first so the macro runs with a normal in-game view
        engine.start(mc);
    }

    private void saveNow() {
        if (MacroConfigManager.save(engine)) {
            setFeedback("Saved to " + MacroConfigManager.getPath().getFileName(), COLOR_GREEN);
        } else {
            setFeedback("Save failed - see latest.log", COLOR_RED);
        }
    }

    /** Stops the engine, reloads the active config and all presets from disk, then refreshes every widget. */
    private void loadNow() {
        engine.stop(this.client, "Stopped (config reloaded)");
        String error = MacroConfigManager.loadFromDisk(engine);
        if (error != null) {
            setFeedback("Load failed: " + error, COLOR_RED);
            this.clearAndInit();
            return;
        }
        editingIndex = -1;
        page = 0;
        setFeedback("Loaded " + engine.getSteps().size() + " step(s) and " + engine.getPresetNames().size() + " preset(s)", COLOR_GREEN);
        this.clearAndInit();
    }

    // =====================================================================================
    // Actions: presets
    // =====================================================================================

    private void pickPreset() {
        List<String> names = engine.getPresetNames();
        if (names.isEmpty()) {
            setFeedback("No presets saved yet.", COLOR_GRAY);
            return;
        }
        int idx = names.indexOf(MacroEngine.cleanPresetName(presetName));
        presetName = names.get((idx + 1) % names.size());
        presetBox.setText(presetName);
    }

    private void savePreset() {
        String name = MacroEngine.cleanPresetName(presetName);
        if (name.isEmpty()) {
            setFeedback("Type a preset name first.", COLOR_RED);
            return;
        }
        boolean existed = engine.hasPreset(name);
        if (MacroConfigManager.savePreset(engine, name)) {
            setFeedback((existed ? "Updated" : "Saved") + " preset \"" + name + "\" (" + engine.getSteps().size() + " steps)", COLOR_GREEN);
        } else {
            setFeedback("Could not save preset - see latest.log", COLOR_RED);
        }
    }

    private void loadPreset() {
        String name = MacroEngine.cleanPresetName(presetName);
        if (name.isEmpty() || !engine.hasPreset(name)) {
            setFeedback("No preset named \"" + name + "\".", COLOR_RED);
            return;
        }
        engine.loadPreset(this.client, name); // stops the macro if it is running
        editingIndex = -1;
        page = 0;
        setFeedback("Loaded preset \"" + name + "\" (" + engine.getSteps().size() + " steps)", COLOR_GREEN);
        this.clearAndInit();
    }

    private void deletePreset() {
        String name = MacroEngine.cleanPresetName(presetName);
        if (name.isEmpty() || !MacroConfigManager.deletePreset(engine, name)) {
            setFeedback("No preset named \"" + name + "\".", COLOR_RED);
            return;
        }
        setFeedback("Deleted preset \"" + name + "\"", COLOR_GREEN);
    }

    // =====================================================================================
    // Actions: step editor
    // =====================================================================================

    private void captureLook() {
        ClientPlayerEntity player = this.client.player;
        if (player == null) {
            setFeedback("No player to read the look direction from.", COLOR_RED);
            return;
        }
        capturedYaw = player.getYaw();
        capturedPitch = MathHelper.clamp(player.getPitch(), -90f, 90f);
        setFeedback(String.format(Locale.ROOT, "Captured yaw %.1f, pitch %.1f", capturedYaw, capturedPitch), COLOR_GREEN);
    }

    /** Loads the step at idx into the editor and switches Add Step -> Update Step. */
    private void startEdit(int idx) {
        List<MacroStep> steps = engine.getSteps();
        if (idx < 0 || idx >= steps.size()) {
            return;
        }
        MacroStep s = steps.get(idx);
        selectedType = s.type;

        long ms = s.durationMs;
        if (ms >= 60_000L && ms % 60_000L == 0L) {
            unitMinutes = true;
            durationText = String.valueOf(ms / 60_000L);
        } else {
            unitMinutes = false;
            durationText = BigDecimal.valueOf(ms).movePointLeft(3).stripTrailingZeros().toPlainString();
        }

        capturedYaw = s.targetYaw;
        capturedPitch = s.targetPitch;
        closeAfterTransfer = s.closeAfterTransfer;
        slotChoice = s.hotbarSlot;
        putHotbar = s.sourceSlot >= 27;
        putSlotText = String.valueOf(putHotbar ? s.sourceSlot - 26 : s.sourceSlot + 1);
        filterText = s.itemFilter == null ? "" : s.itemFilter;
        dropFullStack = s.dropFullStack;
        commandText = s.text == null ? "" : s.text;

        editingIndex = idx;
        setFeedback("Editing step #" + (idx + 1), COLOR_CYAN);
        this.clearAndInit();
    }

    /** Leaves edit mode without touching the step list. */
    private void cancelEdit() {
        editingIndex = -1;
        setFeedback("Edit cancelled.", COLOR_GRAY);
        this.clearAndInit();
    }

    private void duplicateStep(int idx) {
        List<MacroStep> steps = engine.getSteps();
        if (idx < 0 || idx >= steps.size()) {
            return;
        }
        editingIndex = -1;
        engine.insertStep(idx + 1, steps.get(idx).copy());
        setFeedback("Duplicated step #" + (idx + 1), COLOR_GREEN);
        this.clearAndInit();
    }

    /** Add Step / Update Step. */
    private void commitStep() {
        double value;
        try {
            value = Double.parseDouble(durationText.trim().replace(',', '.'));
        } catch (NumberFormatException e) {
            setFeedback("Duration must be a number, e.g. 0.05 or 45.", COLOR_RED);
            return;
        }
        if (Double.isNaN(value) || Double.isInfinite(value) || value < 0) {
            setFeedback("Duration must be zero or positive.", COLOR_RED);
            return;
        }
        double ms = value * (unitMinutes ? 60_000.0 : 1000.0);
        if (ms > MacroStep.MAX_DURATION_MS) {
            setFeedback("Duration too long (max 7 days).", COLOR_RED);
            return;
        }

        MacroStep step = buildStep(Math.round(ms));
        if (step == null) {
            return; // buildStep already reported why
        }

        String note = step.durationMs < 100L ? " (runs at least " + MacroStep.msToTicks(step.durationMs) + " tick)" : "";
        if (editingIndex >= 0 && editingIndex < engine.getSteps().size()) {
            engine.replaceStep(editingIndex, step);
            setFeedback("Updated #" + (editingIndex + 1) + ": " + step.describe() + note, COLOR_GREEN);
        } else {
            engine.addStep(step);
            page = Integer.MAX_VALUE; // jump to the last page; buildStepList clamps it
            setFeedback("Added: " + step.describe() + note, COLOR_GREEN);
        }
        editingIndex = -1;
        this.clearAndInit();
    }

    private MacroStep buildStep(long durationMs) {
        MacroStep step = new MacroStep(selectedType, durationMs);

        if (selectedType.usesLook()) {
            step.targetYaw = capturedYaw;
            step.targetPitch = MathHelper.clamp(capturedPitch, -90f, 90f);
        }
        if (selectedType.usesClose()) {
            step.closeAfterTransfer = closeAfterTransfer;
        }
        if (selectedType.usesSlot()) {
            step.hotbarSlot = effectiveSlot();
        }
        if (selectedType.usesFilter()) {
            String filter = MacroStep.normalizeItemId(filterText);
            if (!filter.isEmpty() && !MacroStep.isValidItemId(filter)) {
                setFeedback("Invalid item id. Use e.g. wheat or minecraft:wheat_seeds.", COLOR_RED);
                return null;
            }
            step.itemFilter = filter;
        }
        if (selectedType.usesDropMode()) {
            step.dropFullStack = dropFullStack;
        }
        if (selectedType.usesSourceSlot()) {
            int n;
            try {
                n = Integer.parseInt(putSlotText.trim());
            } catch (NumberFormatException e) {
                setFeedback("Enter the slot number (hotbar 1-9, inventory 1-27).", COLOR_RED);
                return null;
            }
            int max = putHotbar ? 9 : 27;
            if (n < 1 || n > max) {
                setFeedback("Slot must be 1-" + max + " for the " + (putHotbar ? "hotbar." : "main inventory."), COLOR_RED);
                return null;
            }
            step.sourceSlot = putHotbar ? 27 + (n - 1) : (n - 1);
        }
        if (selectedType.usesText()) {
            String t = commandText == null ? "" : commandText.trim();
            if (t.length() > MacroStep.MAX_TEXT_LENGTH) {
                setFeedback("Text too long (max " + MacroStep.MAX_TEXT_LENGTH + " characters).", COLOR_RED);
                return null;
            }
            step.text = t;
        }
        return step;
    }

    private void setFeedback(String text, int color) {
        feedback = text;
        feedbackColor = color;
    }

    // =====================================================================================
    // Rendering
    // =====================================================================================

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        startStopButton.setMessage(Text.literal(startStopLabel()));

        // super.render draws the (blurred) background and all widgets; do not draw a second background.
        super.render(context, mouseX, mouseY, delta);

        List<MacroStep> steps = engine.getSteps();

        // ---- placeholder text inside empty text fields ----
        for (Hint h : hints) {
            if (h.box().getText().isEmpty() && !h.box().isFocused()) {
                context.drawTextWithShadow(this.textRenderer, h.text(), h.x(), h.y(), COLOR_DARK_GRAY);
            }
        }

        // ---- status line ----
        String status;
        int statusColor;
        MacroStep runningStep = engine.getCurrentStep();
        if (engine.isRunning() && runningStep != null) {
            status = String.format(Locale.ROOT, "RUNNING  |  Step %d/%d: %s  |  %s",
                    engine.getCurrentStepIndex() + 1, steps.size(), runningStep.type.name(),
                    MacroStep.formatCountdown(engine.getRemainingMs()));
            statusColor = COLOR_GREEN;
        } else {
            status = "STOPPED";
            statusColor = COLOR_RED;
        }
        context.drawTextWithShadow(this.textRenderer, clip("Farm Macro  -  " + status, contentW), contentX, Y_STATUS, statusColor);

        // ---- fail-safe row labels ----
        context.drawTextWithShadow(this.textRenderer, "Min uses:", fsLabel1X, Y_FAILSAFE + 5, COLOR_GRAY);
        context.drawTextWithShadow(this.textRenderer, "Min HP:", fsLabel2X, Y_FAILSAFE + 5, COLOR_GRAY);

        // ---- editor label ----
        if (editingIndex >= 0) {
            context.drawTextWithShadow(this.textRenderer,
                    clip("Editing step #" + (editingIndex + 1) + "  (Update Step to save, Cancel to discard)", contentW),
                    contentX, Y_EDIT_LABEL, COLOR_CYAN);
        } else {
            context.drawTextWithShadow(this.textRenderer, "New step  (type / duration / unit)", contentX, Y_EDIT_LABEL, COLOR_GRAY);
        }

        // ---- feedback (priority) or per-type hint ----
        if (!feedback.isEmpty()) {
            context.drawTextWithShadow(this.textRenderer, clip(feedback, contentW), contentX, Y_INFO, feedbackColor);
        } else {
            String hint = hintFor(selectedType);
            if (!hint.isEmpty()) {
                context.drawTextWithShadow(this.textRenderer, clip(hint, contentW), contentX, Y_INFO, COLOR_GRAY);
            }
        }

        // ---- step list ----
        context.drawTextWithShadow(this.textRenderer, "Steps (" + steps.size() + ")   Presets: " + engine.getPresetNames().size(),
                contentX, Y_HEADER, COLOR_WHITE);

        int first = page * rowsPerPage;
        int activeIdx = engine.isRunning() ? engine.getCurrentStepIndex() : -1;
        int labelW = contentW - 162;
        for (int r = 0; r < rowsPerPage && first + r < steps.size(); r++) {
            int idx = first + r;
            String label = "#" + (idx + 1) + " " + steps.get(idx).describe();
            int color = idx == editingIndex ? COLOR_CYAN : (idx == activeIdx ? COLOR_YELLOW : COLOR_WHITE);
            context.drawTextWithShadow(this.textRenderer, clip(label, labelW), contentX + 2, LIST_TOP + r * ROW_H + 5, color);
        }

        int pages = Math.max(1, (steps.size() + rowsPerPage - 1) / rowsPerPage);
        String pageText = "Page " + (page + 1) + "/" + pages;
        int pw = this.textRenderer.getWidth(pageText);
        context.drawTextWithShadow(this.textRenderer, pageText, (this.width - pw) / 2, this.height - 36, COLOR_GRAY);
    }

    private String hintFor(MacroStep.ActionType type) {
        return switch (type) {
            case LOOK_AT -> String.format(Locale.ROOT, "Look target: yaw %.1f, pitch %.1f  (Capture Look to update)", capturedYaw, capturedPitch);
            case CHEST_QUICK_MOVE_ALL -> "Duration = max wait for a container to open. 1 slot per 3 ticks.";
            case TAKE_FROM_CONTAINER -> "Takes matching items (blank = all). Duration = max wait for the container.";
            case RESTOCK_HOTBAR -> "Tops up the slot from your inventory. Blank filter = the item already in that slot.";
            case HOTBAR_SLOT -> "Selects hotbar slot 1-9 directly (independent of your hotbar keybinds).";
            case DROP_ITEM -> "Drops 1 item or the whole stack from the chosen slot.";
            case OPEN_INVENTORY -> "Opens the inventory, or closes an open inventory / container.";
            case PRESS_ENTER -> "Starts with / = command, otherwise chat. Blank = Enter key on the open screen.";
            case PUT_ONE_IN_CONTAINER -> "Shift-clicks the stack in that slot into the open container. Duration = max wait for it.";
            case PUT_ALL_IN_CONTAINER -> "Quick-moves your 27 inventory + 9 hotbar slots in (blank filter = everything).";
            case RIGHT_CLICK_WORLD, LEFT_CLICK_WORLD, CLOSE_SCREEN -> "Acts once, then waits out the remaining duration.";
            default -> "";
        };
    }
}
